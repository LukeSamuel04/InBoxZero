package com.example.inboxzero.core.ai

import com.example.inboxzero.core.ai.adapter.ApiModelResponseSanitizer
import com.example.inboxzero.core.ai.client.OpenAiCompatibleClient
import com.example.inboxzero.core.ai.config.DegradedRecoveryBatchLimit
import com.example.inboxzero.core.ai.config.DegradedRecoveryWindow
import com.example.inboxzero.core.ai.rules.InstantNotificationDetector
import com.example.inboxzero.core.ai.rules.LocalRuleScoringEngine
import com.example.inboxzero.core.ai.rules.RuleEngineEvaluator
import com.example.inboxzero.core.notificationlistening.parser.PrivacyRedactionDetector
import com.example.inboxzero.core.notificationlistening.parser.implementations.DefaultParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.DingTalkParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.QqParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.WeChatParser
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.local.messages.AiMetadata
import com.example.inboxzero.data.local.messages.InteractionState
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.messages.SenderInfo
import com.example.inboxzero.data.local.messages.UserFeedbackRecord
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InterceptRule
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.model.RuleTargetType
import com.example.inboxzero.ui.theme.AppLanguage
import com.example.inboxzero.ui.theme.EnStrings
import com.example.inboxzero.ui.theme.SvStrings
import com.example.inboxzero.ui.theme.ZhStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class RuleBasedScoringEngineTest {

    private val sanitizer = ApiModelResponseSanitizer()
    private val client = OpenAiCompatibleClient(responseSanitizer = sanitizer)

    private fun buildEntity(
        id: Long = 1L,
        sessionId: String = "com.tencent.mm|direct|sender",
        packageName: String = "com.tencent.mm",
        appCategory: Int = AppCategory.CHAT.code,
        postTime: Long = 1_000_000L,
        title: String = "测试会话",
        content: String = "测试内容",
        attachmentType: Int = 0,
        messageType: Int = 1,
        isMentioned: Boolean = false,
        groupName: String? = null,
        senderName: String = "张三",
        aiProcessStatus: Int = 0,
        urgencyScore: Int? = null,
        aiScore: Int? = null,
        spamConfidence: Float? = null,
        senderId: String? = null,
        userFeedbackState: Int = 0,
        isRead: Boolean = false
    ): MessageEntity {
        return MessageEntity(
            id = id,
            dedupKey = "dedup_${id}_$postTime",
            sessionId = sessionId,
            systemKey = "sys_$id",
            packageName = packageName,
            appCategory = appCategory,
            postTime = postTime,
            title = title,
            content = content,
            attachmentType = attachmentType,
            senderInfo = SenderInfo(
                messageType = messageType,
                isMentioned = isMentioned,
                groupName = groupName,
                senderName = senderName,
                senderId = senderId
            ),
            aiMetadata = AiMetadata(
                aiProcessStatus = aiProcessStatus,
                urgencyScore = urgencyScore,
                aiScore = aiScore,
                spamConfidence = spamConfidence
            ),
            interactionState = InteractionState(isRead = isRead),
            feedbackRecord = UserFeedbackRecord(userFeedbackState = userFeedbackState)
        )
    }

    private fun buildRule(
        id: Long = 1L,
        action: RuleActionType,
        target: RuleTargetType,
        value: String,
        enabled: Boolean = true
    ): InterceptRule {
        return InterceptRule(
            id = id,
            actionType = action,
            targetType = target,
            matchValue = value,
            displayLabel = value,
            isEnabled = enabled,
            createdAt = 1_000L
        )
    }

    @Test
    fun muteKeyword_crushesPinduoduoAd_butExemptsLegitimateSubsidyAndHighClosureNotices() {
        val muteSubsidyRule = listOf(
            buildRule(action = RuleActionType.BLACKLIST, target = RuleTargetType.KEYWORD, value = "补贴")
        )

        // 1. 拼多多百亿补贴促销 -> 本地命中“补贴” + LLM isPromoOrSpam = true -> 压死至 10 分
        val adMsg = listOf(
            buildEntity(
                packageName = "com.xunmeng.pinduoduo",
                appCategory = AppCategory.FEED.code,
                messageType = 3,
                senderName = "拼多多",
                title = "百亿补贴限时疯抢",
                content = "iPhone 16 百亿补贴直降 800 元，点击领券抢购，退订回T"
            )
        )
        val adMatch = RuleEngineEvaluator.matchSessionRules(adMsg, muteSubsidyRule)
        assertTrue(adMatch.hasBlacklistKeywordHit)
        assertFalse(adMatch.shouldShortCircuitHardBlacklist)

        val adLocalEval = LocalRuleScoringEngine.evaluate(adMsg, recentCountIn3m = 1, ruleMatch = adMatch)
        assertFalse(adLocalEval.isMuteKeywordExemptedOffline)
        assertTrue(adLocalEval.ruleScore <= 12)

        val adOnlineDecision = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 15,
            isGoldenAuth = false,
            isPromoOrSpam = true,
            matchesFocusTopic = false,
            ruleMatch = adMatch,
            localEval = adLocalEval
        )
        assertEquals(10, adOnlineDecision.finalScore)
        assertEquals("P3_PROMO_MUTE_KEYWORD", adOnlineDecision.appliedPolicyTag)

        // 2. 财务/社保补贴发放通知（安心确认型高价值通知） -> 在线正事豁免保留高分，离线同样享 >=70 高优基准分！
        val stipendMsg = listOf(
            buildEntity(
                packageName = "com.google.android.apps.messaging",
                appCategory = AppCategory.SERVICE.code,
                messageType = 3,
                senderName = "政务人社服务",
                title = "待遇入账通知",
                content = "您申请的本季度企业职工高温与稳岗补贴 600.00 元已发放至社保金融卡，请注意查收。"
            )
        )
        val stipendMatch = RuleEngineEvaluator.matchSessionRules(stipendMsg, muteSubsidyRule)
        val stipendLocalEval = LocalRuleScoringEngine.evaluate(stipendMsg, recentCountIn3m = 1, ruleMatch = stipendMatch)
        assertTrue(stipendLocalEval.isMuteKeywordExemptedOffline)
        assertTrue(stipendLocalEval.ruleScore >= 70)

        val stipendOnlineDecision = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 76,
            isGoldenAuth = false,
            isPromoOrSpam = false,
            matchesFocusTopic = false,
            ruleMatch = stipendMatch,
            localEval = stipendLocalEval
        )
        assertEquals(76, stipendOnlineDecision.finalScore)
        assertEquals("P3_EXEMPT_LEGIT_KEYWORD", stipendOnlineDecision.appliedPolicyTag)
    }

    @Test
    fun universalCivicLocalEngine_scoresSalaryMedicalOutageAndStoreShiftNoticesAppropriately() {
        val emptyMatch = RuleEngineEvaluator.matchSessionRules(listOf(buildEntity()), emptyList())

        // 商超店员代发工资入账 -> 离线高优安心确认 (>=70)
        val salarySms = listOf(
            buildEntity(
                packageName = "com.cmbchina.ccd.pluto.cmbActivity",
                appCategory = AppCategory.SERVICE.code,
                messageType = 3,
                content = "您尾号3092账户入账人民币6480.00元（11月门店实发工资）。"
            )
        )
        assertTrue(LocalRuleScoringEngine.evaluate(salarySms, 1, emptyMatch).ruleScore >= 70)

        // 医院检验报告已出 + 物业停水通知 -> 离线高优安心确认/预警 (>=70)
        val hospitalMsg = listOf(
            buildEntity(messageType = 3, appCategory = AppCategory.SERVICE.code, content = "您的血常规检验报告已出，请前往小程序查看。")
        )
        val outageMsg = listOf(
            buildEntity(messageType = 3, appCategory = AppCategory.SERVICE.code, content = "紧急停水通知：今日14:00至18:00全小区暂停供水。")
        )
        assertTrue(LocalRuleScoringEngine.evaluate(hospitalMsg, 1, emptyMatch).ruleScore >= 70)
        assertTrue(LocalRuleScoringEngine.evaluate(outageMsg, 1, emptyMatch).ruleScore >= 70)

        // 微信群内的超市门店排班通知（无 @我） -> 识别为集体正事 (>=52)，绝不落入 <40 闲聊折叠区
        val shiftGroupMsg = listOf(
            buildEntity(
                packageName = "com.tencent.mm",
                appCategory = AppCategory.CHAT.code,
                messageType = 2,
                groupName = "生鲜超市门店群",
                content = "下周一至周日的早晚班排班表已上传，有调休需求周四前登记。"
            )
        )
        assertTrue(LocalRuleScoringEngine.evaluate(shiftGroupMsg, 1, emptyMatch).ruleScore >= 52)
    }

    @Test
    fun gradientPreservingBoost_isolatesContactWhitelistFromGroupsWhileAllowingGroupWhitelist() {
        val rules = listOf(
            buildRule(id = 1, action = RuleActionType.WHITELIST, target = RuleTargetType.SESSION_SOURCE, value = "课题组陈老师"),
            buildRule(id = 2, action = RuleActionType.WHITELIST, target = RuleTargetType.KEYWORD, value = "报销单"),
            buildRule(id = 3, action = RuleActionType.BLACKLIST, target = RuleTargetType.SESSION_SOURCE, value = "微商甲"),
            buildRule(id = 4, action = RuleActionType.WHITELIST, target = RuleTargetType.SESSION_SOURCE, value = "核心项目攻坚群")
        )

        // 1a. 陈老师一对一私聊 (ai=72) vs 命中关键词报销单 (ai=40)：同属 P1 白名单，微梯度保留陈老师分数更高
        val urgentVipPrivate = listOf(
            buildEntity(
                messageType = 1,
                title = "课题组陈老师",
                senderName = "课题组陈老师",
                content = "下午三点半谁在工位？帮代收顺丰加急材料"
            )
        )
        val routineKeywordGroup = listOf(
            buildEntity(
                messageType = 2,
                groupName = "项目日常报账群",
                senderName = "林姐",
                content = "本周报销单周五下午交"
            )
        )
        val vipPrivateMatch = RuleEngineEvaluator.matchSessionRules(urgentVipPrivate, rules)
        val kwMatch = RuleEngineEvaluator.matchSessionRules(routineKeywordGroup, rules)

        val vipPrivateDecision = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 72,
            isGoldenAuth = false,
            isPromoOrSpam = false,
            matchesFocusTopic = false,
            ruleMatch = vipPrivateMatch,
            localEval = LocalRuleScoringEngine.evaluate(urgentVipPrivate, 1, vipPrivateMatch)
        )
        val kwDecision = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 40,
            isGoldenAuth = false,
            isPromoOrSpam = false,
            matchesFocusTopic = false,
            ruleMatch = kwMatch,
            localEval = LocalRuleScoringEngine.evaluate(routineKeywordGroup, 1, kwMatch)
        )
        assertEquals(93, vipPrivateDecision.finalScore)
        assertEquals(90, kwDecision.finalScore)
        assertTrue(vipPrivateDecision.finalScore > kwDecision.finalScore)

        // 1b. 个人白名单联系人（陈老师）在未加白的普通大群里发言 -> 绝不跨群穿透，照常按群聊 AI 评分走 (58 -> 58)！
        val vipInNormalGroup = listOf(
            buildEntity(
                messageType = 2,
                groupName = "2026级学院综合通知大群",
                title = "2026级学院综合通知大群",
                senderName = "课题组陈老师",
                content = "今天天气真冷"
            )
        )
        val normalGroupMatch = RuleEngineEvaluator.matchSessionRules(vipInNormalGroup, rules)
        assertFalse(normalGroupMatch.hasExplicitWhitelistHit)
        val normalGroupDecision = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 58,
            isGoldenAuth = false,
            isPromoOrSpam = false,
            matchesFocusTopic = false,
            ruleMatch = normalGroupMatch,
            localEval = LocalRuleScoringEngine.evaluate(vipInNormalGroup, 1, normalGroupMatch)
        )
        assertEquals(58, normalGroupDecision.finalScore)

        // 1c. 群聊本身被显式加入白名单（核心项目攻坚群）-> 整群正常享受 P1 白名单提权
        val whitelistedGroup = listOf(
            buildEntity(
                messageType = 2,
                groupName = "核心项目攻坚群",
                title = "核心项目攻坚群",
                senderName = "普通组员",
                content = "进度同步"
            )
        )
        val whitelistedGroupMatch = RuleEngineEvaluator.matchSessionRules(whitelistedGroup, rules)
        assertTrue(whitelistedGroupMatch.hasExplicitWhitelistHit)

        // 2. 被拉黑个人在正常群发言绝不误杀整群，私聊则 0ms 短路
        val mutedInGroup = listOf(
            buildEntity(messageType = 2, groupName = "正常业主群", title = "正常业主群", senderName = "微商甲", content = "收到")
        )
        assertFalse(RuleEngineEvaluator.matchSessionRules(mutedInGroup, rules).shouldShortCircuitHardBlacklist)

        val mutedPrivate = listOf(
            buildEntity(messageType = 1, title = "微商甲", senderName = "微商甲", content = "看看产品")
        )
        assertTrue(RuleEngineEvaluator.matchSessionRules(mutedPrivate, rules).shouldShortCircuitHardBlacklist)
    }

    @Test
    fun unreadPersonalMention_enforces78FloorOnlineAndRestoresAiScoreOnceRead() {
        val unreadAtMe = buildEntity(
            messageType = 2,
            groupName = "Family",
            title = "Family",
            senderName = "LukeSamuel",
            content = "LukeSamuel在群聊中@了你",
            isMentioned = true,
            isRead = false,
            aiProcessStatus = 1,
            aiScore = 55,
            spamConfidence = 0.0f,
            urgencyScore = 78
        )
        val subsequentChatter = buildEntity(
            messageType = 2,
            groupName = "Family",
            title = "Family",
            senderName = "缘圆",
            content = "今天杭州入冬了",
            isMentioned = false,
            isRead = false,
            aiProcessStatus = 1,
            aiScore = 55,
            spamConfidence = 0.0f,
            urgencyScore = 78
        )

        // 1. 存在未读个人 @我 时（即便后续有普通群聊发言），在线分数保底 78 分进高优红卡区
        val unreadHistory = listOf(unreadAtMe, subsequentChatter)
        val emptyMatch = RuleEngineEvaluator.matchSessionRules(unreadHistory, emptyList())
        val unreadLocalEval = LocalRuleScoringEngine.evaluate(unreadHistory, 2, emptyMatch)
        assertTrue(unreadLocalEval.hasPersonalMention)
        val onlineUnreadDecision = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 55,
            isGoldenAuth = false,
            matchesFocusTopic = false,
            ruleMatch = emptyMatch,
            localEval = unreadLocalEval,
            spamConfidence = 0.0f
        )
        assertEquals(78, onlineUnreadDecision.finalScore)
        assertEquals("P5_PERSONAL_MENTION_FLOOR", onlineUnreadDecision.appliedPolicyTag)

        // 2. 用户在看板标为已读 (isRead = true) 后，0-Token 重算立即恢复回原始 aiScore (55 分)
        val readHistory = unreadHistory.map {
            it.copy(interactionState = it.interactionState.copy(isRead = true))
        }
        val readRescore = RuleEngineEvaluator.recomputeExistingSessionScore(
            chronologicalMessages = readHistory,
            recentCountIn3m = 1,
            enabledRules = emptyList()
        )
        assertNotNull(readRescore)
        assertEquals(55, readRescore!!.updatedUrgencyScore)

        // 3. 群发 @所有人 不触发个人 @我 78 分保底
        val massAtAll = listOf(
            buildEntity(
                messageType = 2,
                groupName = "技术部",
                title = "技术部",
                senderName = "洪欢腾",
                content = "[@所有人] 请今天下班前提交统计表",
                isMentioned = false,
                isRead = false
            )
        )
        val massEval = LocalRuleScoringEngine.evaluate(
            massAtAll,
            1,
            RuleEngineEvaluator.matchSessionRules(massAtAll, emptyList())
        )
        assertFalse(massEval.hasPersonalMention)

        // 4. 跨全平台聊天解析器核验（微信 / QQ / 钉钉 / 企业微信 / 飞书 / Telegram）：
        //    群友互相 @他人 绝不误标 isMentioned，官方 @我 / @了你 / mentioned you 100% 精准识别
        val wechatParser = WeChatParser()
        val qqParser = QqParser()
        val dingParser = DingTalkParser()
        val defaultParser = DefaultParser()

        val wecomAtOther = defaultParser.parseFields(
            systemKey = "k_wecom_other",
            packageName = "com.tencent.wework",
            appDisplayName = "企业微信",
            postTime = 10_000L,
            rawTitle = "研发协作群",
            rawBody = "张三: @李四 麻烦同步一下接口文档"
        )
        assertEquals(2, wecomAtOther.messageType)
        assertEquals("研发协作群", wecomAtOther.groupName)
        assertFalse(wecomAtOther.isMentioned)

        val wecomAtMe = defaultParser.parseFields(
            systemKey = "k_wecom_me",
            packageName = "com.tencent.wework",
            appDisplayName = "企业微信",
            postTime = 11_000L,
            rawTitle = "研发协作群",
            rawBody = "张三在群聊中@了你"
        )
        assertEquals(2, wecomAtMe.messageType)
        assertEquals("研发协作群", wecomAtMe.groupName)
        assertEquals("张三", wecomAtMe.senderName)
        assertTrue(wecomAtMe.isMentioned)

        val feishuAtMe = defaultParser.parseFields(
            systemKey = "k_feishu_me",
            packageName = "com.ss.android.lark",
            appDisplayName = "飞书",
            postTime = 12_000L,
            rawTitle = "产品评审群",
            rawBody = "[有人@你] 王五: 请确认一下排期"
        )
        assertEquals(2, feishuAtMe.messageType)
        assertEquals("产品评审群", feishuAtMe.groupName)
        assertTrue(feishuAtMe.isMentioned)

        val telegramAtOther = defaultParser.parseFields(
            systemKey = "k_tg_other",
            packageName = "org.telegram.messenger",
            appDisplayName = "Telegram",
            postTime = 13_000L,
            rawTitle = "BTH Research Group",
            rawBody = "Bob: @Charlie see you at 2pm",
            conversationTitle = "BTH Research Group",
            isSystemGroup = true
        )
        assertEquals(2, telegramAtOther.messageType)
        assertFalse(telegramAtOther.isMentioned)

        val telegramAtMe = defaultParser.parseFields(
            systemKey = "k_tg_me",
            packageName = "org.telegram.messenger",
            appDisplayName = "Telegram",
            postTime = 14_000L,
            rawTitle = "BTH Research Group",
            rawBody = "Alice mentioned you: Could you review slide 4?",
            conversationTitle = "BTH Research Group",
            isSystemGroup = true
        )
        assertEquals(2, telegramAtMe.messageType)
        assertTrue(telegramAtMe.isMentioned)

        val qqAtOther = qqParser.parseFields(
            systemKey = "k_qq_other",
            packageName = "com.tencent.mobileqq",
            postTime = 15_000L,
            category = "msg",
            rawTitle = "2026级课题组(3条新消息)",
            rawBody = "同学甲: @同学乙 晚上一起去图书馆吗",
            tickerText = "同学甲: @同学乙 晚上一起去图书馆吗"
        )
        assertEquals(2, qqAtOther.messageType)
        assertFalse(qqAtOther.isMentioned)

        val dingAtOther = dingParser.parseFields(
            systemKey = "k_dt_other",
            packageName = "com.alibaba.android.rimet",
            postTime = 16_000L,
            channelId = "dingtalk_msg",
            rawTitle = "技术部",
            rawBody = "胡聃: @马武铭 这个权限已经下放了",
            tickerText = "胡聃: @马武铭 这个权限已经下放了"
        )
        assertEquals(2, dingAtOther.messageType)
        assertFalse(dingAtOther.isMentioned)

        val wechatAtMe = wechatParser.parseFields(
            systemKey = "k_wx_me",
            packageName = "com.tencent.mm",
            postTime = 17_000L,
            channelId = "message_channel_new_id",
            category = "msg",
            rawTitle = "Family",
            rawBody = "[2条][有人@我]LukeSamuel: 今晚视频吗",
            tickerText = "LukeSamuel: 今晚视频吗"
        )
        assertEquals(2, wechatAtMe.messageType)
        assertTrue(wechatAtMe.isMentioned)
    }

    @Test
    fun goldenAuthVerificationCode_alwaysExemptsHardAppBlacklist() {
        val appBlacklist = listOf(
            buildRule(action = RuleActionType.BLACKLIST, target = RuleTargetType.APP_PACKAGE, value = "com.taobao.taobao")
        )
        val otpMsg = buildEntity(
            packageName = "com.taobao.taobao",
            messageType = 3,
            senderName = "淘宝",
            title = "安全验证",
            content = "【淘宝】您的登录验证码 839201，10分钟内有效，切勿泄露。"
        )
        assertTrue(InstantNotificationDetector.hasSuspectedAuthSignal(otpMsg.packageName, otpMsg.title, otpMsg.content))
        val match = RuleEngineEvaluator.matchSessionRules(listOf(otpMsg), appBlacklist)
        val localEval = LocalRuleScoringEngine.evaluate(listOf(otpMsg), 1, match)
        assertTrue(localEval.ruleScore >= 90)

        val online = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 95,
            isGoldenAuth = true,
            isPromoOrSpam = false,
            matchesFocusTopic = false,
            ruleMatch = match,
            localEval = localEval
        )
        assertEquals(100, online.finalScore)
    }

    @Test
    fun focusTopic_preservesInternalGradientAndBlocksCommercialHijacking() {
        val topicRules = listOf(
            buildRule(action = RuleActionType.WHITELIST, target = RuleTargetType.FOCUS_TOPIC, value = "驾照考试")
        )
        val examNotice = listOf(
            buildEntity(
                packageName = "com.google.android.apps.messaging",
                messageType = 3,
                senderName = "交管12123",
                content = "您的科目三道路驾驶技能预约已审核通过，下周三上午参考。"
            )
        )
        val match = RuleEngineEvaluator.matchSessionRules(examNotice, topicRules)
        val localEval = LocalRuleScoringEngine.evaluate(examNotice, 1, match)

        val highTopic = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 76,
            isGoldenAuth = false,
            isPromoOrSpam = false,
            matchesFocusTopic = true,
            ruleMatch = match,
            localEval = localEval
        )
        val lightTopic = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 48,
            isGoldenAuth = false,
            isPromoOrSpam = false,
            matchesFocusTopic = true,
            ruleMatch = match,
            localEval = localEval
        )
        assertEquals(85, highTopic.finalScore)
        assertEquals(82, lightTopic.finalScore)
        assertTrue(highTopic.finalScore > lightTopic.finalScore)

        // 卖车险/驾校广告碰瓷 (isPromoOrSpam = true) -> 严禁提权！
        val adHijack = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 12,
            isGoldenAuth = false,
            isPromoOrSpam = true,
            matchesFocusTopic = true,
            ruleMatch = match,
            localEval = localEval
        )
        assertEquals(12, adHijack.finalScore)
    }

    @Test
    fun liveSessionRescore_appliesMuteRestoresOriginalAiScoreAndRespectsManualUserSlider() {
        val evaluatedMsg = buildEntity(
            sessionId = "com.tencent.mm|direct|邻居张姐",
            senderName = "邻居张姐",
            title = "邻居张姐",
            content = "周末团购的鸡蛋好吃吗",
            aiProcessStatus = 1,
            urgencyScore = 54,
            aiScore = 54
        )

        val muteRule = listOf(
            buildRule(action = RuleActionType.BLACKLIST, target = RuleTargetType.SESSION_SOURCE, value = "邻居张姐")
        )
        val mutedOutcome = RuleEngineEvaluator.recomputeExistingSessionScore(
            chronologicalMessages = listOf(evaluatedMsg),
            recentCountIn3m = 1,
            enabledRules = muteRule
        )
        assertNotNull(mutedOutcome)
        assertEquals(10, mutedOutcome!!.updatedUrgencyScore)

        val afterMutedEntity = evaluatedMsg.copy(
            aiMetadata = evaluatedMsg.aiMetadata.copy(urgencyScore = 10, ruleScore = 10)
        )
        val restoredOutcome = RuleEngineEvaluator.recomputeExistingSessionScore(
            chronologicalMessages = listOf(afterMutedEntity),
            recentCountIn3m = 1,
            enabledRules = emptyList()
        )
        assertNotNull(restoredOutcome)
        assertEquals(54, restoredOutcome!!.updatedUrgencyScore)

        val manualCorrectedEntity = evaluatedMsg.copy(
            feedbackRecord = UserFeedbackRecord(userFeedbackState = 2, userTargetTier = 3)
        )
        assertNull(
            RuleEngineEvaluator.recomputeExistingSessionScore(
                chronologicalMessages = listOf(manualCorrectedEntity),
                recentCountIn3m = 1,
                enabledRules = muteRule
            )
        )
    }

    @Test
    fun universalPrompt_hasZeroTestSetLeakageAndDistinguishesMassMentionFromPersonalMention() {
        val sysWithTopic = client.buildSystemPrompt(AppLanguage.ZH, isReplyableChat = true, hasFocusTopics = true)

        // 严格防测试集泄题断言：System Prompt 绝不包含任何校园/特定受试者职业专有词汇（如开奖、体彩、钉钉运动等）
        assertFalse(sysWithTopic.contains("研究生"))
        assertFalse(sysWithTopic.contains("秋招面试"))
        assertFalse(sysWithTopic.contains("lab emergencies"))
        assertFalse(sysWithTopic.contains("mentor"))
        assertFalse(sysWithTopic.contains("lottery", ignoreCase = true))
        assertFalse(sysWithTopic.contains("开奖"))
        assertFalse(sysWithTopic.contains("体彩"))
        assertFalse(sysWithTopic.contains("钉钉运动"))
        assertFalse(sysWithTopic.contains("午餐"))
        assertFalse(sysWithTopic.contains("307"))
        assertFalse(sysWithTopic.contains("包厢"))
        assertFalse(sysWithTopic.startsWith(" "))
        assertTrue(sysWithTopic.contains("peace-of-mind"))
        assertTrue(sysWithTopic.contains("concise location/room/venue coordinates"))
        assertTrue(sysWithTopic.contains("spamConfidence"))
        assertTrue(sysWithTopic.contains("matchesFocusTopic"))

        // 验证 @所有人 广播与精确个人 @me 在 User Prompt 中的三态区分
        val massBroadcastMsg = listOf(
            buildEntity(
                messageType = 2,
                groupName = "社区通知群",
                isMentioned = true,
                content = "@所有人 今晚广场露天电影放映"
            )
        )
        val massPrompt = client.buildUserPrompt("WeChat", massBroadcastMsg)
        assertTrue(massPrompt.contains("Mention Status: Group-wide @all broadcast (not personal)"))

        val directMentionMsg = listOf(
            buildEntity(
                messageType = 2,
                groupName = "三年级家校群",
                isMentioned = true,
                content = "@乐乐家长 麻烦回个电话"
            )
        )
        val directPrompt = client.buildUserPrompt(
            appDisplayName = "WeChat",
            contextMessages = directMentionMsg,
            focusTopics = listOf("体检复查"),
            recentBurstCount3m = 3
        )
        assertTrue(directPrompt.contains("Mention Status: Direct @me (personal mention)"))
        assertTrue(directPrompt.contains("User Focus Topics: [体检复查]"))
        assertTrue(directPrompt.contains("Recent 3m Activity: 3 messages"))

        val rawCompletion = """
            {
              "model": "models/gemini-flash-latest",
              "choices": [{
                "message": {
                  "content": "{\"urgencyScore\": 76, \"spamConfidence\": 0.0, \"category\": \"SERVICE\", \"isAuthCodeOrPrompt\": false, \"matchesFocusTopic\": true, \"summary\": \"消化内科检测报告已出，可在线查看\", \"smartReplies\": []}"
                }
              }]
            }
        """.trimIndent()
        val parsed = sanitizer.sanitizeCompletionResponse(
            rawHttpBody = rawCompletion,
            fallbackModelName = "gemini-flash-latest",
            isReplyableChat = false
        )
        assertEquals(76, parsed.aiScore)
        assertEquals(0.0f, parsed.spamConfidence, 0.001f)
        assertEquals(AppCategory.SERVICE, parsed.suggestedCategory)
        assertFalse(parsed.isPromoOrSpam)
        assertTrue(parsed.matchesFocusTopic)
    }

    @Test
    fun fourFoldingStrengthTiers_094_090_085_075_gateAutoFoldingMigrateSmoothlyAndProtectBills() {
        // 1. 四档单调递增降噪力度映射与旧版三档平滑迁移验证
        assertEquals(1, UserPreferenceSettings.DEFAULT_THRESHOLD_INDEX)
        assertEquals(3, UserPreferenceSettings.MAX_THRESHOLD_INDEX)
        assertEquals(0.90f, RuleEngineEvaluator.DEFAULT_AI_SPAM_FOLD_THRESHOLD, 0.0001f)

        assertEquals(0.94f, UserPreferenceSettings.spamFoldThresholdForIndex(0), 0.0001f)
        assertEquals(0.90f, UserPreferenceSettings.spamFoldThresholdForIndex(1), 0.0001f)
        assertEquals(0.85f, UserPreferenceSettings.spamFoldThresholdForIndex(2), 0.0001f)
        assertEquals(0.75f, UserPreferenceSettings.spamFoldThresholdForIndex(3), 0.0001f)

        assertEquals("LIGHT", UserPreferenceSettings.foldIntensityKeyForIndex(0))
        assertEquals("STANDARD", UserPreferenceSettings.foldIntensityKeyForIndex(1))
        assertEquals("ENHANCED", UserPreferenceSettings.foldIntensityKeyForIndex(2))
        assertEquals("STRONG", UserPreferenceSettings.foldIntensityKeyForIndex(3))

        assertEquals(0, UserPreferenceSettings.migrateLegacyThreeTierIndex(0))
        assertEquals(1, UserPreferenceSettings.migrateLegacyThreeTierIndex(1))
        assertEquals(1, UserPreferenceSettings.migrateLegacyThreeTierIndex(2))

        // 多语言文案四档长度与白话动态说明对齐校验
        assertEquals(listOf("轻度", "标准", "增强", "强力"), ZhStrings.thresholdOptions)
        assertEquals(listOf("Light", "Standard", "Enhanced", "Strong"), EnStrings.thresholdOptions)
        assertEquals(listOf("Lätt", "Standard", "Utökad", "Stark"), SvStrings.thresholdOptions)
        assertEquals(4, ZhStrings.thresholdDescriptions.size)
        assertEquals(4, EnStrings.thresholdDescriptions.size)
        assertEquals(4, SvStrings.thresholdDescriptions.size)

        val pushEntity = listOf(
            buildEntity(
                packageName = "com.xingin.xhs",
                appCategory = AppCategory.FEED.code,
                messageType = 3,
                senderName = "穿搭好物号",
                title = "穿搭好物号",
                content = "早秋风衣合集来啦，戳进来看看今天穿什么"
            )
        )
        val noRules = RuleEngineEvaluator.matchSessionRules(pushEntity, emptyList())
        val localEval = LocalRuleScoringEngine.evaluate(pushEntity, 1, noRules)

        // 2. 营销号/标题党置信度 0.92：在轻度 (0.94) 下放行 (>=22)，在默认标准 (0.90) 下自动折叠 (<20)
        val atLight094 = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 16,
            isGoldenAuth = false,
            matchesFocusTopic = false,
            ruleMatch = noRules,
            localEval = localEval,
            spamConfidence = 0.92f,
            spamFoldThreshold = 0.94f
        )
        val atStandard090 = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 16,
            isGoldenAuth = false,
            matchesFocusTopic = false,
            ruleMatch = noRules,
            localEval = localEval,
            spamConfidence = 0.92f
        )
        assertEquals(22, atLight094.finalScore)
        assertEquals(16, atStandard090.finalScore)
        assertEquals("P4_HIGH_CONF_SPAM_FOLD", atStandard090.appliedPolicyTag)

        // 3. 软广导流专栏置信度 0.88：标准 (0.90) 放行，增强 (0.85) 与强力 (0.75) 自动折叠
        val softColAt090 = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 12,
            isGoldenAuth = false,
            matchesFocusTopic = false,
            ruleMatch = noRules,
            localEval = localEval,
            spamConfidence = 0.88f,
            spamFoldThreshold = 0.90f
        )
        val softColAt085 = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 12,
            isGoldenAuth = false,
            matchesFocusTopic = false,
            ruleMatch = noRules,
            localEval = localEval,
            spamConfidence = 0.88f,
            spamFoldThreshold = 0.85f
        )
        assertEquals(22, softColAt090.finalScore)
        assertEquals(12, softColAt085.finalScore)

        // 4. 擦边推广 0.78 在强力档 (0.75) 折叠，但带退订尾缀的真实月度银行账单 (0.55) 与财经新闻 (0.30) 在强力档 (0.75) 下仍 100% 免误折！
        val borderlinePromoAt075 = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 14,
            isGoldenAuth = false,
            matchesFocusTopic = false,
            ruleMatch = noRules,
            localEval = localEval,
            spamConfidence = 0.78f,
            spamFoldThreshold = 0.75f
        )
        val monthlyBillAt075 = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 30,
            isGoldenAuth = false,
            matchesFocusTopic = false,
            ruleMatch = noRules,
            localEval = localEval,
            spamConfidence = 0.55f,
            spamFoldThreshold = 0.75f
        )
        assertEquals(14, borderlinePromoAt075.finalScore)
        assertEquals(30, monthlyBillAt075.finalScore)

        // 5. 直球硬广 0.96：即便在最温和的轻度档 (0.94) 也自动折叠；即便模型给 aiScore=28 也会压入 <=18 折叠舱
        val blatantAdAtLight = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 28,
            isGoldenAuth = false,
            matchesFocusTopic = false,
            ruleMatch = noRules,
            localEval = localEval,
            spamConfidence = 0.96f,
            spamFoldThreshold = 0.94f
        )
        assertEquals(18, blatantAdAtLight.finalScore)

        // 6. 存量会话 0-Token 实时切换折叠力度重算验证
        val savedMarketingMsg = pushEntity.first().copy(
            aiMetadata = AiMetadata(
                aiProcessStatus = 1,
                urgencyScore = 22,
                aiScore = 16,
                spamConfidence = 0.92f
            )
        )
        val rescoredToStandard = RuleEngineEvaluator.recomputeExistingSessionScore(
            chronologicalMessages = listOf(savedMarketingMsg),
            recentCountIn3m = 1,
            enabledRules = emptyList(),
            spamFoldThreshold = 0.90f
        )
        val rescoredBackToLight = RuleEngineEvaluator.recomputeExistingSessionScore(
            chronologicalMessages = listOf(savedMarketingMsg.copy(aiMetadata = savedMarketingMsg.aiMetadata.copy(urgencyScore = 16))),
            recentCountIn3m = 1,
            enabledRules = emptyList(),
            spamFoldThreshold = 0.94f
        )
        assertEquals(16, rescoredToStandard!!.updatedUrgencyScore)
        assertEquals(22, rescoredBackToLight!!.updatedUrgencyScore)
    }

    @Test
    fun hardGuardrails_protectImGroupChatDingTalkOaAndPrivacyMaskFromFalseAutoFold() {
        // 1. 荣耀短信锁屏/免打扰隐私遮蔽 ("敏感数据已隐藏") -> 即使小模型误给 spamConfidence=0.99, aiScore=15，也强制保护 >= 48 不折叠！
        val maskedSms = listOf(
            buildEntity(
                packageName = "com.hihonor.mms",
                appCategory = AppCategory.SERVICE.code,
                messageType = 3,
                senderName = "10698000",
                title = "短信",
                content = "敏感数据已隐藏"
            )
        )
        val maskMatch = RuleEngineEvaluator.matchSessionRules(maskedSms, emptyList())
        val maskLocal = LocalRuleScoringEngine.evaluate(maskedSms, 1, maskMatch)
        assertTrue(maskLocal.isPrivacyMasked)
        assertFalse(maskLocal.isEligibleForAiAutoFold)
        assertTrue(maskLocal.ruleScore >= 48)

        val maskOnline = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 15,
            isGoldenAuth = false,
            matchesFocusTopic = false,
            ruleMatch = maskMatch,
            localEval = maskLocal,
            spamConfidence = 0.99f,
            spamFoldThreshold = 0.90f
        )
        assertTrue(maskOnline.finalScore >= 48)

        // 2. 真实微信/钉钉群聊 (messageType = 2) -> 未被用户拉黑时绝不因 AI 单方置信度折叠
        val realGroup = listOf(
            buildEntity(
                packageName = "com.tencent.mm",
                appCategory = AppCategory.CHAT.code,
                messageType = 2,
                groupName = "小区业主群",
                senderName = "邻居老王",
                content = "转发：超市鸡蛋打折"
            )
        )
        val groupMatch = RuleEngineEvaluator.matchSessionRules(realGroup, emptyList())
        val groupLocal = LocalRuleScoringEngine.evaluate(realGroup, 1, groupMatch)
        assertFalse(groupLocal.isEligibleForAiAutoFold)
        val groupOnline = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 14,
            isGoldenAuth = false,
            matchesFocusTopic = false,
            ruleMatch = groupMatch,
            localEval = groupLocal,
            spamConfidence = 0.99f,
            spamFoldThreshold = 0.90f
        )
        assertEquals(22, groupOnline.finalScore)

        // 3. 钉钉 OA 审批通知 -> 受确定性办公护栏保护，绝不自动折叠
        val dingOa = listOf(
            buildEntity(
                packageName = DingTalkParser.DINGTALK_PACKAGE,
                appCategory = AppCategory.WORK.code,
                messageType = 3,
                senderName = "工作通知 · 某研发中心",
                senderId = "${DingTalkParser.DINGTALK_OA_APPROVAL_MARKER}|工作通知 · 某研发中心",
                content = "[审批]报销申请单"
            )
        )
        val oaMatch = RuleEngineEvaluator.matchSessionRules(dingOa, emptyList())
        val oaLocal = LocalRuleScoringEngine.evaluate(dingOa, 1, oaMatch)
        assertFalse(oaLocal.isEligibleForAiAutoFold)
    }

    @Test
    fun userPromptFormatting_hasZeroDanglingIndentInjectsLocalTimeDedupesSourceAndNormalizesMultiline() {
        val shanghaiZone = ZoneId.of("Asia/Shanghai")

        // 1. 单聊实用告知：携带本地 [HH:mm]，头部声明 1-on-1 对象，消息行不再重复人名前缀，且绝无前导缩进空格
        val lunchMsg = listOf(
            buildEntity(
                packageName = DingTalkParser.DINGTALK_PACKAGE,
                appCategory = AppCategory.WORK.code,
                postTime = 1796184708537L, // 2026-12-02 12:11:48 Asia/Shanghai
                messageType = 1,
                senderName = "沈希杭",
                title = "沈希杭",
                content = "午餐  3楼 307房"
            )
        )
        val privatePrompt = client.buildUserPrompt(
            appDisplayName = "DingTalk",
            contextMessages = lunchMsg,
            zoneId = shanghaiZone
        )
        assertFalse(privatePrompt.startsWith(" "))
        assertTrue(privatePrompt.contains("Type: Private Chat (1-on-1 with 沈希杭)"))
        assertTrue(privatePrompt.contains("[NEW 12:11] 午餐  3楼 307房"))
        assertFalse(privatePrompt.contains("[NEW 12:11] 沈希杭:"))

        // 2. 多条系统频道消息夹杂 [锁屏已隐藏详情]：自动滤除混合态下的脱敏占位行，不重复拼接频道长前缀，无缩进错位
        val channelMsgs = listOf(
            buildEntity(
                id = 1L,
                postTime = 1796194773434L, // 14:59
                messageType = 3,
                senderName = "业务数据播报",
                title = "业务数据播报",
                content = "第1期统计结果已出"
            ),
            buildEntity(
                id = 2L,
                postTime = 1796210973054L,
                messageType = 3,
                senderName = "业务数据播报",
                title = "业务数据播报",
                content = "[锁屏已隐藏详情]"
            ),
            buildEntity(
                id = 3L,
                postTime = 1796219735949L, // 21:55
                messageType = 3,
                senderName = "业务数据播报",
                title = "业务数据播报",
                content = "第2期统计结果已出"
            )
        )
        val sysPrompt = client.buildUserPrompt(
            appDisplayName = "DingTalk",
            contextMessages = channelMsgs,
            focusTopics = listOf("项目验收"),
            recentBurstCount3m = 4,
            zoneId = shanghaiZone
        )
        assertTrue(sysPrompt.lines().first() == "App: DingTalk")
        assertTrue(sysPrompt.contains("Type: System/Service Notification (Source: 业务数据播报)"))
        assertFalse(sysPrompt.contains("[锁屏已隐藏详情]"))
        assertTrue(sysPrompt.contains("[NEW 14:59] 第1期统计结果已出\n[NEW 21:55] 第2期统计结果已出"))

        // 3. 多行群通知：连续 [图片] 折叠为 [图片×2]，内部续行统一缩进两格，群聊保留各发言人前缀
        val groupMsgs = listOf(
            buildEntity(
                id = 10L,
                postTime = 1796286084652L, // 16:21
                messageType = 2,
                groupName = "风险防控工作群",
                senderName = "许立新",
                content = "@所有人 请近期完成：\n1.开展自查。\n[图片]\n[图片]\n\n2.提交报告。"
            ),
            buildEntity(
                id = 11L,
                postTime = 1796286096790L, // 16:21
                messageType = 2,
                groupName = "风险防控工作群",
                senderName = "许立新",
                attachmentType = 3,
                content = "[文件] 在群组里发了一个文件"
            )
        )
        val groupPrompt = client.buildUserPrompt(
            appDisplayName = "DingTalk",
            contextMessages = groupMsgs,
            zoneId = shanghaiZone
        )
        assertTrue(groupPrompt.contains("Mention Status: Group-wide @all broadcast (not personal)"))
        assertTrue(groupPrompt.contains("[NEW 16:21] 许立新: @所有人 请近期完成：\n  1.开展自查。\n  [图片×2]\n  2.提交报告。\n[NEW 16:21] 许立新: [文件] 在群组里发了一个文件"))
    }

    @Test
    fun semanticCategoryClassifier_mapsTabsToChatWorkServiceFeedAndPenetratesWeChatSuperApp() {
        // 校验顶栏顺序：1=聊天, 2=办公, 3=服务, 4=动态
        assertEquals(1, AppCategory.CHAT.tabIndex)
        assertEquals(2, AppCategory.WORK.tabIndex)
        assertEquals(3, AppCategory.SERVICE.tabIndex)
        assertEquals(4, AppCategory.FEED.tabIndex)

        // 1. 微信公众号“市第一人民医院”检验报告 -> 穿透微信外壳归入「服务」(SERVICE)，绝不混入「聊天」！
        assertEquals(
            AppCategory.SERVICE,
            AppCategory.inferCategory(
                packageName = "com.tencent.mm",
                messageType = 3,
                senderName = "市第一人民医院",
                content = "【检验报告提醒】您昨日提交的血常规及肝功能全套检查报告已出。"
            )
        )

        // 2. 微信内的工作报账群、学院群、超市排班群 -> 穿透微信外壳归入「办公」(WORK)
        assertEquals(
            AppCategory.WORK,
            AppCategory.inferCategory(
                packageName = "com.tencent.mm",
                messageType = 2,
                groupName = "项目日常报账群",
                senderName = "行政助理林姐",
                content = "大家这周采购耗材的报销单周五送财务处。"
            )
        )

        // 3. 微信内的私域领券导购号与外卖红包号 -> 归入「动态」(FEED)
        assertEquals(
            AppCategory.FEED,
            AppCategory.inferCategory(
                packageName = "com.tencent.mm",
                messageType = 1,
                senderName = "瑞幸福利官小鹿",
                content = "点下方小程序免费领券立享 9.9 元一杯！"
            )
        )

        // 4. 微信内的同学朋友私聊与宠物闲聊群 -> 保持纯净「聊天」(CHAT)
        assertEquals(
            AppCategory.CHAT,
            AppCategory.inferCategory(
                packageName = "com.tencent.mm",
                messageType = 1,
                senderName = "同学周凯",
                content = "明天上午去不去东区自习室？顺便还你折叠伞。"
            )
        )

        // 5. 短信通道：银行入账归「服务」，运营商流量推销归「动态」
        assertEquals(
            AppCategory.SERVICE,
            AppCategory.inferCategory(
                packageName = "com.google.android.apps.messaging",
                messageType = 3,
                senderName = "工商银行",
                content = "您尾号8819账户入账人民币5860.00元（实发工资）。"
            )
        )
        assertEquals(
            AppCategory.FEED,
            AppCategory.inferCategory(
                packageName = "com.google.android.apps.messaging",
                messageType = 3,
                senderName = "中国移动10086",
                content = "本月20GB流量包5折补贴权益，回复Y办理，退订回T"
            )
        )
    }

    @Test
    fun topologicalCategoryLock_locksWorkImAndRealGroupsWhilePreservingWeChatPromoPenetration() {
        // 1. 真实生活/业主微信群 (messageType = 2)：无论群内发物业通知、团购领券还是讨论验证码，Stage 1 与 Stage 4 均严锁在 CHAT
        assertEquals(
            AppCategory.CHAT,
            AppCategory.inferCategory(
                packageName = "com.tencent.mm",
                messageType = 2,
                groupName = "亿城嘉园业主群",
                senderName = "物业管家",
                content = "明天上午9点工程部保养3号楼电梯，暂停供电半小时。"
            )
        )
        assertEquals(
            AppCategory.CHAT,
            AppCategory.inferCategory(
                packageName = "com.tencent.mm",
                messageType = 2,
                groupName = "亿城嘉园业主群",
                senderName = "果蔬团长",
                content = "新鲜蜜橘子限时特卖 0.99元/斤，戳此领券接龙！"
            )
        )
        assertEquals(
            AppCategory.CHAT,
            AppCategory.inferCategory(
                packageName = "com.tencent.mm",
                messageType = 2,
                groupName = "家庭相亲相爱群",
                senderName = "老妈",
                content = "刚收到的电视登录验证码是多少发群里一下"
            )
        )
        assertEquals(
            AppCategory.CHAT,
            AppCategory.clampSessionCategoryByTopology(
                packageName = "com.tencent.mm",
                sessionMessageType = 2,
                candidateCategory = AppCategory.FEED,
                title = "亿城嘉园业主群",
                senderName = "果蔬团长",
                groupName = "亿城嘉园业主群"
            )
        )
        assertEquals(
            AppCategory.CHAT,
            AppCategory.clampSessionCategoryByTopology(
                packageName = "com.tencent.mm",
                sessionMessageType = 2,
                candidateCategory = AppCategory.SERVICE,
                title = "亿城嘉园业主群",
                senderName = "物业管家",
                groupName = "亿城嘉园业主群"
            )
        )

        // 2. 微信内的工作/班级群 (messageType = 2)：即使群内有人发优惠券触发高 spamConfidence 判为 FEED，也会收敛回 WORK
        assertEquals(
            AppCategory.WORK,
            AppCategory.inferCategory(
                packageName = "com.tencent.mm",
                messageType = 2,
                groupName = "项目日常报账群",
                senderName = "同事小李",
                content = "下午茶瑞幸领券拼单啦，顺便提醒大家交发票"
            )
        )
        assertEquals(
            AppCategory.WORK,
            AppCategory.clampSessionCategoryByTopology(
                packageName = "com.tencent.mm",
                sessionMessageType = 2,
                candidateCategory = AppCategory.FEED,
                title = "23级软工2班通知群",
                senderName = "班长",
                groupName = "23级软工2班通知群"
            )
        )

        // 3. 专职办公 IM（企业微信、钉钉、飞书）：messageType = 1 与 2 均 100% 锁死 WORK；messageType = 3 单向播报允许进 FEED
        assertTrue(AppCategory.isDedicatedWorkImPackage("com.tencent.wework"))
        assertTrue(AppCategory.isDedicatedWorkImPackage("com.alibaba.android.rimet"))
        assertTrue(AppCategory.isDedicatedWorkImPackage("com.ss.android.lark"))
        assertFalse(AppCategory.isDedicatedWorkImPackage("com.tencent.androidqqmail"))
        assertFalse(AppCategory.isDedicatedWorkImPackage("com.microsoft.office.outlook"))

        assertEquals(
            AppCategory.WORK,
            AppCategory.inferCategory(
                packageName = "com.tencent.wework",
                messageType = 1,
                senderName = "张工",
                content = "测试服登录验证码是 482910，另外楼下咖啡领券打折"
            )
        )
        assertEquals(
            AppCategory.WORK,
            AppCategory.clampSessionCategoryByTopology(
                packageName = "com.tencent.wework",
                sessionMessageType = 1,
                candidateCategory = AppCategory.FEED,
                title = "张工",
                senderName = "张工"
            )
        )
        assertEquals(
            AppCategory.FEED,
            AppCategory.clampSessionCategoryByTopology(
                packageName = "com.alibaba.android.rimet",
                sessionMessageType = 3,
                candidateCategory = AppCategory.FEED,
                title = "钉钉运动",
                senderName = "钉钉运动"
            )
        )

        // 4. 真人普通手机号点对点短信 (messageType = 1) 严锁在 {CHAT, WORK}，不因提到快递/优惠券误入 SERVICE / FEED
        assertEquals(
            AppCategory.CHAT,
            AppCategory.inferCategory(
                packageName = "com.hihonor.mms",
                messageType = 1,
                senderName = "+8613800138000",
                content = "我帮你把顺丰快递放丰巢驿站了，记得领券"
            )
        )
        assertEquals(
            AppCategory.CHAT,
            AppCategory.clampSessionCategoryByTopology(
                packageName = "com.huawei.message",
                sessionMessageType = 1,
                candidateCategory = AppCategory.SERVICE,
                title = "+8613800138000",
                senderName = "+8613800138000"
            )
        )

        // 5. 个人微信伪装单聊的私域营销号 (messageType = 1) 保持穿透至 FEED；专职短视频/内容社区应用绝不反向误入 CHAT
        assertEquals(
            AppCategory.FEED,
            AppCategory.clampSessionCategoryByTopology(
                packageName = "com.tencent.mm",
                sessionMessageType = 1,
                candidateCategory = AppCategory.FEED,
                title = "肯悦K店长",
                senderName = "肯悦K店长"
            )
        )
        assertEquals(
            AppCategory.FEED,
            AppCategory.inferCategory(
                packageName = "com.xingin.xhs",
                messageType = 2,
                groupName = "小红书穿搭群",
                senderName = "薯队长",
                content = "欢迎进群交流穿搭"
            )
        )
        assertEquals(
            AppCategory.FEED,
            AppCategory.clampSessionCategoryByTopology(
                packageName = "com.xingin.xhs",
                sessionMessageType = 2,
                candidateCategory = AppCategory.FEED,
                title = "小红书穿搭群",
                senderName = "薯队长",
                groupName = "小红书穿搭群"
            )
        )
    }

    @Test
    fun degradedRecoveryConfigAndPrivacyIsolation_alignThreeTiersAndPreventRedactedLoop() {
        // 1. 校验补评时间窗口 (6h / 12h / 24h [默认]) 与单次会话上限 (15 / 25 [默认] / 50) 及三语文案长度对齐
        assertEquals(listOf(6, 12, 24), DegradedRecoveryWindow.entries.map { it.hours })
        assertEquals(DegradedRecoveryWindow.HOURS_24, DegradedRecoveryWindow.DEFAULT)
        assertEquals(24L * 60L * 60L * 1_000L, DegradedRecoveryWindow.HOURS_24.durationMillis)
        assertEquals(DegradedRecoveryWindow.HOURS_6, DegradedRecoveryWindow.fromIndex(0))
        assertEquals(DegradedRecoveryWindow.HOURS_12, DegradedRecoveryWindow.fromIndex(1))
        assertEquals(DegradedRecoveryWindow.HOURS_24, DegradedRecoveryWindow.fromIndex(2))

        assertEquals(listOf(15, 25, 50), DegradedRecoveryBatchLimit.entries.map { it.limit })
        assertEquals(DegradedRecoveryBatchLimit.SESSIONS_25, DegradedRecoveryBatchLimit.DEFAULT)
        assertEquals(DegradedRecoveryBatchLimit.SESSIONS_15, DegradedRecoveryBatchLimit.fromIndex(0))
        assertEquals(DegradedRecoveryBatchLimit.SESSIONS_25, DegradedRecoveryBatchLimit.fromIndex(1))
        assertEquals(DegradedRecoveryBatchLimit.SESSIONS_50, DegradedRecoveryBatchLimit.fromIndex(2))

        assertEquals(3, ZhStrings.aiRecoveryWindowOptions.size)
        assertEquals(3, EnStrings.aiRecoveryWindowOptions.size)
        assertEquals(3, SvStrings.aiRecoveryWindowOptions.size)
        assertEquals(3, ZhStrings.aiRecoveryBatchLimitOptions.size)
        assertEquals(3, EnStrings.aiRecoveryBatchLimitOptions.size)
        assertEquals(3, SvStrings.aiRecoveryBatchLimitOptions.size)

        // 2. 隐私隐藏空壳通知 (status = 2, aiScore = null) 重算时绝不翻转为 status = 3 或请求无效 AI 补评
        val now = 10_000_000L
        val redactedBlindBox = buildEntity(
            id = 101L,
            sessionId = "com.hihonor.mms|privacy_blind|短信 · 隐私保护通知",
            packageName = "com.hihonor.mms",
            appCategory = AppCategory.SERVICE.code,
            postTime = now - 60_000L,
            title = "短信",
            content = "敏感数据已隐藏",
            messageType = 3,
            senderName = "短信 · 隐私保护通知",
            senderId = PrivacyRedactionDetector.PRIVACY_BLIND_BOX_MARKER,
            aiProcessStatus = 2,
            urgencyScore = 78,
            aiScore = null
        )
        val untouchedRedacted = RuleEngineEvaluator.recomputeExistingSessionScore(
            chronologicalMessages = listOf(redactedBlindBox),
            recentCountIn3m = 1,
            enabledRules = emptyList(),
            nowMillis = now
        )
        assertNull(untouchedRedacted)

        // 若历史脏数据曾将隐私空壳卡标为 status = 3，重算会原地自愈回 status = 2 且 needsFreshAiEvaluation = false
        val misclassifiedRedacted = redactedBlindBox.copy(
            aiMetadata = redactedBlindBox.aiMetadata.copy(aiProcessStatus = 3)
        )
        val healedRedacted = RuleEngineEvaluator.recomputeExistingSessionScore(
            chronologicalMessages = listOf(misclassifiedRedacted),
            recentCountIn3m = 1,
            enabledRules = emptyList(),
            nowMillis = now
        )
        assertNotNull(healedRedacted)
        assertEquals(2, healedRedacted!!.updatedStatus)
        assertFalse(healedRedacted.needsFreshAiEvaluation)

        // 3. 真实明文卡（如曾被硬黑名单短路后取消静默的招行漫游短信 status = 2, aiScore = null）正常转为 status = 3 并请求联网补评
        val unmutedCleartext = buildEntity(
            id = 102L,
            sessionId = "com.hihonor.mms|conv|招商银行",
            packageName = "com.hihonor.mms",
            appCategory = AppCategory.SERVICE.code,
            postTime = now - 3 * 3_600_000L,
            title = "招商银行",
            content = "您尾号0465的招行信用卡12月09日05:09消费262.00瑞典克朗。",
            messageType = 3,
            senderName = "招商银行",
            aiProcessStatus = 2,
            urgencyScore = 10,
            aiScore = null
        )
        val unmutedOutcome = RuleEngineEvaluator.recomputeExistingSessionScore(
            chronologicalMessages = listOf(unmutedCleartext),
            recentCountIn3m = 1,
            enabledRules = emptyList(),
            nowMillis = now
        )
        assertNotNull(unmutedOutcome)
        assertEquals(3, unmutedOutcome!!.updatedStatus)
        assertTrue(unmutedOutcome.needsFreshAiEvaluation)
    }
}
