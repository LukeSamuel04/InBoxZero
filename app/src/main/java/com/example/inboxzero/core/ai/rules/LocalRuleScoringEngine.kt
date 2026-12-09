package com.example.inboxzero.core.ai.rules

import com.example.inboxzero.core.notificationlistening.parser.PrivacyRedactionDetector
import com.example.inboxzero.core.notificationlistening.parser.RedactionKind
import com.example.inboxzero.core.notificationlistening.parser.implementations.DingTalkParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.EmailParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.model.AppCategory
import java.util.Locale

/**
 * 本地四维启发式与泊松突发到达率评分结果快照（纯 Kotlin，零 Android 运行时依赖，支持纯 JVM 单元测试）
 */
data class LocalRuleEvaluation(
    /** 本地四维规则基准分 (0..100) */
    val ruleScore: Int,
    /** 3 分钟滑动窗口突发到达率修正分（正值为私聊急呼/未接来电提分，负值为无 @我 水群刷屏降噪） */
    val poissonScore: Int,
    /** 是否命中未接语音/视频通话强实时呼叫特征 */
    val isMissedCall: Boolean,
    /** 是否包含精确指向个人的 @我（已剔除 @所有人 / @全体成员 群发广播） */
    val hasPersonalMention: Boolean,
    /** 若命中黑名单屏蔽词，在离线无大模型状态下是否被「四不拦」安全伞豁免 */
    val isMuteKeywordExemptedOffline: Boolean,
    /** 是否为系统锁屏/OTP隐私保护遮蔽通知（如“敏感数据已隐藏”），严禁误判为垃圾折叠 */
    val isPrivacyMasked: Boolean = false,
    /** 是否允许在无黑名单命中时仅凭 AI 极高垃圾置信度自动折叠（排除真实群聊、@我、未接来电、隐私脱敏、钉钉OA与确凿同事私聊） */
    val isEligibleForAiAutoFold: Boolean = true
)

/**
 * 本地确定性四维规则与突发频率评分引擎 (Universal Local 4D Heuristic & Burstiness Engine)
 *
 * 面向全人群设计：
 * 1. 覆盖全行业日常民生维度（薪资/资金入账、门店排班/职场协作、医疗检验、停水停电物业、家校沟通、车票快递履约、政务审批）；
 * 2. 区分「高关切安心确认型通知 (`HIGH_CLOSURE_AFFAIR_KEYWORDS`)」与「集体常规事务通知 (`COLLECTIVE_ROUTINE_AFFAIR_KEYWORDS`)」；
 * 3. 计算 3 分钟滑动窗口突发到达率修正分 [poissonScore]，并提供断网状态下的黑名单屏蔽词「四不拦」保护伞。
 */
object LocalRuleScoringEngine {

    /** 突发频率统计滑动窗口：3 分钟 (180,000 ms) */
    const val BURST_WINDOW_MILLIS: Long = 3L * 60L * 1_000L

    private val MASS_MENTION_MARKERS = listOf(
        "@所有人", "@全体成员", "[群公告]", "[有全体消息]", "[全员]", "[@全员]", "@all", "@everyone", "@here"
    )

    private val MISSED_CALL_KEYWORDS = listOf(
        "未接来电", "未接听", "对方已取消", "语音通话未接听", "视频通话未接听",
        "取消了语音通话", "取消了视频通话", "邀请你语音通话", "邀请你进行语音通话",
        "邀请你视频通话", "missed call", "missed voice call", "missed video call"
    )

    private val CRITICAL_CREDENTIAL_KEYWORDS = listOf(
        "验证码", "动态码", "校验码", "取件码", "提货码", "取餐码",
        "verification code", "security code", "authentication code", "two-factor", "pickup code"
    )

    private val EXPLICIT_BULK_PROMO_MARKERS = listOf(
        "退订", "拒收请回复", "回t", "回n", "满减", "限时疯抢", "百亿补贴", "领券",
        "优惠券", "优惠码", "福利码", "神券", "折扣特惠", "戳此", "折起",
        "爆款", "秒杀", "内购", "unsubscribe", "flash sale"
    )

    /**
     * 高切身利害 / 安心确认与民生预警词根（即使为单向系统短信且无需回复，断网保底也应落在高优区 >=70）
     */
    private val HIGH_CLOSURE_AFFAIR_KEYWORDS = listOf(
        // 个人资金入账、账务与社保医保
        "工资", "薪水", "薪资", "薪酬", "劳务费", "货款", "到账", "入账", "已发放", "发放至",
        "动账", "扣款", "还款", "欠费", "余额不足", "账单", "信用卡", "缴存", "成功充值", "医保", "社保", "公积金",
        // 医疗健康与家庭紧急事项
        "医院", "挂号", "门诊", "检验报告", "检查报告", "体检报告", "报告已出", "复诊", "住院", "医务室",
        // 生活基础设施预警与出行变更
        "停水", "停电", "停气", "燃气抢修", "暂停供水", "暂停供电",
        "航班", "登机口", "检票口", "改签", "延误", "停运", "已到达",
        // 政务、求职、账号顶号预警与关键申请正式结果
        "预约确认", "已确认", "审核通过", "审批通过", "办理结果", "录取", "录用", "offer", "成绩已出",
        "下线通知", "当前设备已下线", "密码可能已经泄露", "另一台设备登录", "账号异常", "帐号异常"
    )

    /**
     * 职场、门店排班、社区物业、家校与教务常规事务词根（防止微信群内的非 @我 集体正事在断网时掉入 <40 闲聊区）
     */
    private val COLLECTIVE_ROUTINE_AFFAIR_KEYWORDS = listOf(
        // 门店排班与通用职场
        "排班", "调班", "替班", "顶班", "值班", "早班", "晚班", "考勤", "打卡",
        "店长", "主管", "班组", "客户", "退单", "急件", "合同", "发票", "报销", "补贴", "补助", "津贴", "经费",
        "会议", "通知", "安排", "登记", "提交", "截止", "ddl",
        // 社区、租房、家校与学习
        "物业", "业主", "房东", "房租", "水电费", "班主任", "家长", "放学", "接送",
        "老师", "学校", "学院", "课程", "考试", "面试", "笔试", "使馆", "领事", "居留", "指纹", "健康证",
        // 物流派送
        "顺丰", "快递", "派送", "驿站", "快递柜"
    )

    private val PRIVACY_MASK_MARKERS = listOf(
        "敏感数据已隐藏",
        "已隐藏敏感通知内容",
        "内容已隐藏",
        "锁屏隐藏通知内容",
        "[锁屏已隐藏详情]",
        "的通知内容已隐藏"
    )

    private val ALL_LEGITIMATE_AFFAIR_KEYWORDS: List<String> =
        (HIGH_CLOSURE_AFFAIR_KEYWORDS + COLLECTIVE_ROUTINE_AFFAIR_KEYWORDS + CRITICAL_CREDENTIAL_KEYWORDS).distinct()

    /**
     * 综合计算本地 `ruleScore` 与 `poissonScore`
     */
    fun evaluate(
        chronologicalMessages: List<MessageEntity>,
        recentCountIn3m: Int,
        ruleMatch: SessionRuleMatchSummary
    ): LocalRuleEvaluation {
        require(chronologicalMessages.isNotEmpty()) { "chronologicalMessages must not be empty" }

        val latest = chronologicalMessages.last()
        val strictlyUnread = chronologicalMessages.filter { !it.interactionState.isRead }
        val unreadOrLatest = strictlyUnread.ifEmpty { listOf(latest) }
        val combinedLower = unreadOrLatest.joinToString("\n") {
            "${it.senderInfo.groupName.orEmpty()} ${it.title} ${it.content}"
        }.lowercase(Locale.ROOT)

        val (hasPersonalMention, hasMassMentionOnly) = resolveMentionSignals(strictlyUnread)
        val isMissedCall = hasMissedCallSignal(combinedLower)
        val senderMarker = latest.senderInfo.senderId.orEmpty()
        val isFeedOrPromoTrack = FeedAndServiceParser.isFeedPushTrack(senderMarker) ||
            senderMarker.startsWith("SMS_PROMO_PUSH_TRACK")
        val rawPrivacyMasked = isPrivacyMaskedNotification(latest.title, latest.content)
        // 第 1 类（已明确归入资讯/促销推送轨的隐藏通知）不享受隐私保护免折叠特权，防止被误伤广告混入主看板
        val isPrivacyMasked = rawPrivacyMasked && !isFeedOrPromoTrack
        val hasPromoTail = (!isPrivacyMasked && looksLikeObviousPromoNoise(combinedLower)) ||
            (rawPrivacyMasked && isFeedOrPromoTrack)
        val hasHighClosureAffair = !hasPromoTail && (
            HIGH_CLOSURE_AFFAIR_KEYWORDS.any { combinedLower.contains(it) } ||
                FeedAndServiceParser.isNonCollapsibleLedgerNotice(combinedLower)
            )
        val hasRoutineAffair = !hasPromoTail && COLLECTIVE_ROUTINE_AFFAIR_KEYWORDS.any { combinedLower.contains(it) }

        val effectiveCount3m = maxOf(recentCountIn3m, unreadOrLatest.count {
            latest.postTime - it.postTime <= BURST_WINDOW_MILLIS
        })
        val effectiveSessionMessageType = when {
            chronologicalMessages.any { it.senderInfo.messageType == 2 } -> 2
            chronologicalMessages.all { it.senderInfo.messageType == 3 } -> 3
            else -> latest.senderInfo.messageType
        }

        val poissonDelta = computePoissonBurstScore(
            messageType = effectiveSessionMessageType,
            hasPersonalMention = hasPersonalMention,
            recentCountIn3m = effectiveCount3m,
            isMissedCall = isMissedCall
        )

        val isExemptedOffline = if (ruleMatch.hasBlacklistKeywordHit) {
            isPrivacyMasked || isProtectedByFourDontBlockUmbrella(
                chronologicalMessages = chronologicalMessages,
                ruleMatch = ruleMatch,
                hasPersonalMention = hasPersonalMention,
                combinedLower = combinedLower
            )
        } else {
            false
        }

        // 1. 硬来源黑名单直通最低分（短效安全信号除外）
        val hasAuthSignal = InstantNotificationDetector.hasSuspectedAuthSignal(
            packageName = latest.packageName,
            title = latest.title,
            content = latest.content
        )
        val isEmailSession = EmailParser.isEmailPackage(latest.packageName) ||
            senderMarker.startsWith(EmailParser.MAIL_ROOT_MARKER_PREFIX) ||
            senderMarker.startsWith(EmailParser.MAIL_REPLY_MARKER_PREFIX)
        val isRealImGroupChat = (effectiveSessionMessageType == 2) && !isEmailSession
        val isDingTalkProtectedWorkOrPrivate =
            (!isRealImGroupChat && senderMarker == DingTalkParser.DINGTALK_CONFIRMED_PRIVATE_MARKER) ||
                senderMarker.startsWith(DingTalkParser.DINGTALK_OA_APPROVAL_MARKER) ||
                senderMarker == DingTalkParser.DINGTALK_APPROVAL_ASSISTANT_MARKER
        val isEligibleForAiAutoFold = !hasAuthSignal &&
            !isMissedCall &&
            !hasPersonalMention &&
            !isPrivacyMasked &&
            !isRealImGroupChat &&
            !isDingTalkProtectedWorkOrPrivate

        if (ruleMatch.shouldShortCircuitHardBlacklist && !hasAuthSignal) {
            return LocalRuleEvaluation(
                ruleScore = RuleEngineEvaluator.HARD_BLACKLIST_SCORE,
                poissonScore = poissonDelta,
                isMissedCall = isMissedCall,
                hasPersonalMention = hasPersonalMention,
                isMuteKeywordExemptedOffline = false,
                isPrivacyMasked = isPrivacyMasked,
                isEligibleForAiAutoFold = false
            )
        }

        // 2. 基础四维启发式分（应用类别 × 会话形态 × 提及信号 × 全人群民生/工作特征）
        val category = AppCategory.fromCode(latest.appCategory)
        val isExpiredAuthNotice = effectiveSessionMessageType == 3 &&
            InstantNotificationDetector.isExpiredOrClosedAuthNotice(latest.title, latest.content)
        var baseScore = when {
            isExpiredAuthNotice -> 22
            hasAuthSignal -> 92
            isMissedCall -> 80
            CRITICAL_CREDENTIAL_KEYWORDS.any { combinedLower.contains(it) } && !hasPromoTail -> 82
            hasPersonalMention -> 76
            hasHighClosureAffair -> 72
            isPrivacyMasked -> 48
            hasMassMentionOnly && (category == AppCategory.WORK || hasRoutineAffair) -> 62
            hasMassMentionOnly -> 50
            effectiveSessionMessageType == 1 && (category == AppCategory.WORK || hasRoutineAffair) -> 64
            effectiveSessionMessageType == 1 -> 56
            effectiveSessionMessageType == 2 && (category == AppCategory.WORK || hasRoutineAffair) -> 54
            effectiveSessionMessageType == 2 -> 30
            category == AppCategory.WORK || hasRoutineAffair -> 54
            else -> 26
        }

        if (hasPromoTail && !hasAuthSignal) {
            baseScore = minOf(baseScore, 14)
        }

        // 叠加 3 分钟突发修正量；非确凿促销且未命中屏蔽词拦截的常规会话保底 >= 22 分，绝不在离线态误折进杂音舱
        var computedScore = (baseScore + poissonDelta).coerceIn(5, 96)
        if (!hasPromoTail) {
            computedScore = maxOf(computedScore, RuleEngineEvaluator.NON_FOLDED_MIN_SCORE)
        }

        // 3. 叠加显式白名单（保底微梯度） / 关注话题字面命中 / 离线屏蔽词双重护栏
        when {
            ruleMatch.hasExplicitWhitelistHit -> {
                computedScore = RuleEngineEvaluator.computeWhitelistBoostScore(computedScore)
            }
            ruleMatch.hasLexicalFocusTopicHit && !hasPromoTail -> {
                computedScore = RuleEngineEvaluator.computeFocusTopicBoostScore(computedScore)
            }
            ruleMatch.hasBlacklistKeywordHit && !isExemptedOffline -> {
                computedScore = minOf(computedScore, 12)
            }
        }

        return LocalRuleEvaluation(
            ruleScore = computedScore.coerceIn(0, 100),
            poissonScore = poissonDelta,
            isMissedCall = isMissedCall,
            hasPersonalMention = hasPersonalMention,
            isMuteKeywordExemptedOffline = isExemptedOffline,
            isPrivacyMasked = isPrivacyMasked,
            isEligibleForAiAutoFold = isEligibleForAiAutoFold
        )
    }

    /**
     * 计算 3 分钟滑动窗口内的消息突发到达修正分 (`poissonScore`)：
     * - 未接语音/视频来电：`+16`
     * - 私聊 3 分钟内连发 >= 3 条（急事敲屏特征）：`+8 .. +14`
     * - 群聊 3 分钟内爆发 >= 6 条且全程无个人 `@我`（水群刷屏特征）：`-8 .. -15`
     */
    fun computePoissonBurstScore(
        messageType: Int,
        hasPersonalMention: Boolean,
        recentCountIn3m: Int,
        isMissedCall: Boolean
    ): Int {
        if (isMissedCall) return 16

        return when (messageType) {
            1 -> when {
                recentCountIn3m >= 6 -> 14
                recentCountIn3m >= 4 -> 11
                recentCountIn3m >= 3 -> 8
                else -> 0
            }
            2 -> if (!hasPersonalMention) {
                when {
                    recentCountIn3m >= 12 -> -15
                    recentCountIn3m >= 8 -> -12
                    recentCountIn3m >= 6 -> -8
                    else -> 0
                }
            } else {
                0
            }
            else -> 0
        }
    }

    /**
     * 离线无大模型状态下的黑名单屏蔽词「四不拦」保护伞：
     * 遵循“宁不误拦、绝不乱拦”原则，满足任一正事条件即自动豁免屏蔽词扣分。
     */
    fun isProtectedByFourDontBlockUmbrella(
        chronologicalMessages: List<MessageEntity>,
        ruleMatch: SessionRuleMatchSummary,
        hasPersonalMention: Boolean? = null,
        combinedLower: String? = null
    ): Boolean {
        val latest = chronologicalMessages.last()
        val strictlyUnread = chronologicalMessages.filter { !it.interactionState.isRead }
        val unreadOrLatest = strictlyUnread.ifEmpty { listOf(latest) }
        val textLower = combinedLower ?: unreadOrLatest
            .joinToString("\n") { "${it.senderInfo.groupName.orEmpty()} ${it.title} ${it.content}" }
            .lowercase(Locale.ROOT)
        val personalMention = hasPersonalMention ?: resolveMentionSignals(strictlyUnread).first

        // 1. 第一不拦：命中任何显式白名单
        if (ruleMatch.hasExplicitWhitelistHit) return true

        // 2. 第二不拦：来自办公/生产力类应用且不含退订广告尾缀
        val category = AppCategory.fromCode(latest.appCategory)
        val hasBulkPromoTail = EXPLICIT_BULK_PROMO_MARKERS.any { textLower.contains(it) }
        if (category == AppCategory.WORK && !hasBulkPromoTail) return true

        // 3. 第三不拦：不含退订/满减推销标记的真人单聊或精确 @我 群消息
        val isGroupSession = chronologicalMessages.any { it.senderInfo.messageType == 2 }
        if (((!isGroupSession && latest.senderInfo.messageType == 1) || personalMention) && !hasBulkPromoTail) {
            return true
        }

        // 4. 第四不拦：正文携带明确的资金账务/排班工作/医疗健康/物业停水停电/家校出行等民生正事语境词
        if (ALL_LEGITIMATE_AFFAIR_KEYWORDS.any { textLower.contains(it) } && !hasBulkPromoTail) {
            return true
        }

        return false
    }

    fun isPrivacyMaskedNotification(title: String, content: String): Boolean {
        if (PrivacyRedactionDetector.detectFromText(rawTitle = title, rawBody = content) != RedactionKind.NONE) {
            return true
        }
        val trimmedContent = content.trim()
        val combined = "$title $trimmedContent"
        return PRIVACY_MASK_MARKERS.any { marker ->
            trimmedContent == marker || combined.contains(marker)
        }
    }

    fun looksLikeObviousPromoNoise(textLower: String): Boolean {
        return EXPLICIT_BULK_PROMO_MARKERS.any { textLower.contains(it) }
    }

    fun hasMissedCallSignal(textLower: String): Boolean {
        if (looksLikeObviousPromoNoise(textLower)) return false
        return MISSED_CALL_KEYWORDS.any { textLower.contains(it) }
    }

    /**
     * 区分【精确个人 @我】与【群发 @所有人 / @全体成员】
     * @return Pair(hasPersonalMention, hasMassMentionOnly)
     */
    internal fun resolveMentionSignals(messages: List<MessageEntity>): Pair<Boolean, Boolean> {
        var personal = false
        var massOnly = false

        for (msg in messages) {
            val lower = "${msg.title} ${msg.content}".lowercase(Locale.ROOT)
            val containsMassMarker = MASS_MENTION_MARKERS.any { lower.contains(it) }
            if (msg.senderInfo.isMentioned) {
                if (containsMassMarker) {
                    massOnly = true
                } else {
                    personal = true
                }
            } else if (containsMassMarker) {
                massOnly = true
            }
        }
        return Pair(personal, !personal && massOnly)
    }
}
