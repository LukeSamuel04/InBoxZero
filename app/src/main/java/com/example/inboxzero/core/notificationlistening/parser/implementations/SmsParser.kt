package com.example.inboxzero.core.notificationlistening.parser.implementations

import android.app.Notification
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.inboxzero.core.ai.rules.InstantNotificationDetector
import com.example.inboxzero.core.ai.rules.LocalRuleScoringEngine
import com.example.inboxzero.core.notificationlistening.parser.NotificationParser
import com.example.inboxzero.core.notificationlistening.parser.NotificationRawInspector
import com.example.inboxzero.core.notificationlistening.parser.ParsedNotification
import com.example.inboxzero.core.notificationlistening.parser.PrivacyRedactionDetector
import com.example.inboxzero.core.notificationlistening.parser.RedactionKind
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import java.util.Locale

/**
 * 全品牌系统短信 / 信息专属解析器 (`SmsParser`)
 *
 * 覆盖包名：
 * - 荣耀 (`com.hihonor.mms`)、华为 (`com.huawei.message`)、小米/vivo/OPPO/一加 (`com.android.mms` / `com.coloros.mms` / `com.oneplus.mms`)；
 * - Google Messages (`com.google.android.apps.messaging`)、三星 (`com.samsung.android.messaging`)。
 *
 * 核心设计契约：
 * 1. **穿透假 `RemoteInput` 信号区分真人单聊 (`1`) 与端口单向短信 (`3`)**：
 *    系统短信对所有通知一律挂载「快捷回复」动作；解析器改按网关号段 (`106/100/95/96/123/400`)、工信部 `【签名】`、
 *    黄页机构词尾与退订指令执行确定性分流，消除端口短信误触私聊泊松连发加分与无用回复框问题。
 * 2. **跨号同签名合一 + 异构机构防误合双护栏**：
 *    - 智能区分开头事由标签（如 `【话费充值提醒】`）与末尾实名机构签名（如 `【中国电信】`）；
 *    - 内置通用伪签名熔断表（如 `【温馨提示】`、`【VIP专享】`、`【口腔福利】`），伪签名及无签名短信严格按完整原号码独立隔离，
 *      既让同机构多 `1069` 号合一，又确保不同机构（哪怕共用第三方 `1069` 通道号）绝不误合串门。
 * 3. **同品牌「服务履约轨 vs `<品牌名>的推送短信`」双轨隔离**：
 *    同一品牌的验证码、取件码、账单消费留驻 `<品牌名>`（`SERVICE`），商业退订促销与批量开奖广播分流至 `<品牌名>的推送短信`（`FEED`）。
 */
class SmsParser : NotificationParser {

    override fun parse(sbn: StatusBarNotification): ParsedNotification {
        Log.d("InboxZero_Parser", "✉️ 流量进入 [SmsParser] 短信专属通道 (${sbn.packageName})")

        val notification = sbn.notification
        val extras = notification.extras
        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
            ?.ifEmpty { extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()?.trim() }
            ?: ""
        val primaryText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim() ?: ""
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim() ?: ""
        val effectiveText = if (bigText.isNotBlank() && bigText.length >= primaryText.length) {
            bigText
        } else {
            primaryText
        }
        val (styleSender, styleText) = extractLatestMessagingStylePair(extras)
        val hasOsSensitiveSignal = PrivacyRedactionDetector.detectFromSbn(
            sbn = sbn,
            rawTitle = rawTitle,
            rawBody = effectiveText
        ) != RedactionKind.NONE
        val rawLog = NotificationRawInspector.inspect(sbn)

        val message = parseFields(
            systemKey = sbn.key,
            packageName = sbn.packageName,
            postTime = sbn.postTime,
            channelId = notification.channelId,
            category = notification.category,
            rawTitle = rawTitle,
            rawBody = effectiveText,
            messagingStyleSender = styleSender,
            messagingStyleText = styleText,
            hasOsSensitiveSignal = hasOsSensitiveSignal
        )

        return ParsedNotification(
            message = message,
            rawDataLog = rawLog
        )
    }

    internal fun parseFields(
        systemKey: String,
        packageName: String,
        postTime: Long,
        channelId: String? = null,
        category: String? = null,
        rawTitle: String,
        rawBody: String,
        messagingStyleSender: String? = null,
        messagingStyleText: String? = null,
        hasOsSensitiveSignal: Boolean = false
    ): InboxMessage {
        val rawEffectiveTitle = rawTitle.ifBlank { messagingStyleSender.orEmpty() }
        val rawEffectiveBody = if (rawBody.isNotBlank()) rawBody else messagingStyleText.orEmpty()

        val strippedTitle = stripSmsUnreadSuffix(FeedAndServiceParser.stripInvisibleControls(rawEffectiveTitle))
        val cleanBody = FeedAndServiceParser.stripInvisibleControls(rawEffectiveBody)
        val redactionKind = PrivacyRedactionDetector.detectFromText(
            rawTitle = strippedTitle,
            rawBody = cleanBody,
            hasOsSensitiveSignal = hasOsSensitiveSignal
        )

        // =====================================================================
        // Step 1: 系统「验证码安全保护」或锁屏隐私遮蔽短信（如荣耀 #248/#978/#1286 title="信息", text="敏感数据已隐藏"）
        // =====================================================================
        if (redactionKind != RedactionKind.NONE || LocalRuleScoringEngine.isPrivacyMaskedNotification(strippedTitle, cleanBody)) {
            val isGenericAppShellTitle = strippedTitle.isEmpty() || strippedTitle in GENERIC_SMS_APP_TITLES
            val maskedSender = if (isGenericAppShellTitle) {
                "短信 · 隐私保护通知"
            } else {
                "$strippedTitle · 隐私保护通知"
            }
            val marker = if (redactionKind == RedactionKind.APP_PREVIEW_OR_LOCK_HIDDEN) {
                PrivacyRedactionDetector.PRIVACY_APP_LOCK_AGGREGATE_MARKER
            } else {
                PrivacyRedactionDetector.PRIVACY_BLIND_BOX_MARKER
            }
            val effectiveContent = cleanBody.ifBlank { PrivacyRedactionDetector.placeholderFor(redactionKind) }
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.SERVICE.code,
                postTime = postTime,
                title = strippedTitle.ifEmpty { "短信" },
                content = effectiveContent,
                attachmentType = 0,
                messageType = 3,
                isMentioned = false,
                groupName = null,
                senderName = maskedSender,
                senderId = marker
            )
        }

        // =====================================================================
        // Step 2: 提取首尾【签名】并判定「真人点对点短信 (1)」vs「端口/机构单向短信 (3)」
        // =====================================================================
        val sigExtraction = extractSmsSignatures(cleanBody)
        val hasUnsubscribeFooter = UNSUBSCRIBE_FOOTER_REGEX.containsMatchIn(cleanBody)
        val isPortNumber = isAutomatedPortNumber(strippedTitle)
        val isYellowPageInstitution = isRecognizedInstitutionName(strippedTitle)

        val isAutomatedOneWaySms = sigExtraction.hasAnyBracketTag ||
            hasUnsubscribeFooter ||
            isPortNumber ||
            isYellowPageInstitution ||
            category == Notification.CATEGORY_PROMO ||
            category == Notification.CATEGORY_SERVICE

        val attachmentType = TencentNotificationHelper.detectAttachmentType(cleanBody)

        if (!isAutomatedOneWaySms) {
            // 真人点对点单聊短信（亲友、同学、快递骑手普通手机号等）-> 保持 messageType = 1 与快捷回复能力
            val humanSender = strippedTitle.ifEmpty { "未知号码" }
            val humanCategory = AppCategory.inferCategory(
                packageName = packageName,
                messageType = 1,
                title = humanSender,
                senderName = humanSender,
                content = cleanBody
            )
            val resolvedHumanCategory = if (humanCategory == AppCategory.WORK) {
                AppCategory.WORK
            } else {
                AppCategory.CHAT
            }
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = resolvedHumanCategory.code,
                postTime = postTime,
                title = humanSender,
                content = cleanBody,
                attachmentType = attachmentType,
                messageType = 1,
                isMentioned = false,
                groupName = null,
                senderName = humanSender,
                senderId = SMS_HUMAN_PRIVATE_MARKER
            )
        }

        // =====================================================================
        // Step 3: 单向短信实名机构归一（含伪签名熔断防误合护栏）
        // =====================================================================
        val isNumericTitle = isRawNumericOrShortCodeTitle(strippedTitle)
        val baseEntityName = when {
            isNumericTitle && sigExtraction.verifiedBrand != null -> sigExtraction.verifiedBrand
            strippedTitle.isNotEmpty() && strippedTitle !in GENERIC_SMS_APP_TITLES -> strippedTitle
            sigExtraction.verifiedBrand != null -> sigExtraction.verifiedBrand
            else -> strippedTitle.ifEmpty { "短信通知" }
        }

        // 若正文开头的【签名】与最终归属主体名一致（如 sender="浙江体彩" 且正文以"【浙江体彩】"开头），剥除重复前缀
        val deduplicatedBody = stripRedundantLeadingSignature(
            body = cleanBody,
            leadingTag = sigExtraction.leadingRawTag,
            baseEntityName = baseEntityName
        )

        // =====================================================================
        // Step 4: 同品牌双轨分流 ——「服务履约轨 (<品牌名>)」vs「推送短信轨 (<品牌名>的推送短信)」
        // =====================================================================
        val shouldRouteToPromoSmsTrack = isPromoOrBroadcastSms(
            packageName = packageName,
            title = strippedTitle,
            body = deduplicatedBody,
            hasUnsubscribeFooter = hasUnsubscribeFooter
        )

        val finalSenderName: String
        val finalSenderId: String
        val finalCategory: AppCategory

        if (shouldRouteToPromoSmsTrack) {
            finalSenderName = "${baseEntityName}$SMS_PROMO_SUFFIX_ZH"
            finalSenderId = SMS_PROMO_PUSH_MARKER
            finalCategory = AppCategory.FEED
        } else {
            finalSenderName = baseEntityName
            finalSenderId = SMS_SERVICE_TRACK_MARKER
            finalCategory = AppCategory.inferCategory(
                packageName = packageName,
                messageType = 3,
                title = baseEntityName,
                senderName = baseEntityName,
                content = deduplicatedBody
            ).let { inferred ->
                if (inferred == AppCategory.CHAT) AppCategory.SERVICE else inferred
            }
        }

        return InboxMessage(
            systemKey = systemKey,
            packageName = packageName,
            appCategory = finalCategory.code,
            postTime = postTime,
            title = strippedTitle.ifEmpty { finalSenderName },
            content = deduplicatedBody,
            attachmentType = attachmentType,
            messageType = 3,
            isMentioned = false,
            groupName = null,
            senderName = finalSenderName,
            senderId = finalSenderId
        )
    }

    private data class SignatureExtraction(
        val leadingRawTag: String?,
        val trailingRawTag: String?,
        val verifiedBrand: String?,
        val hasAnyBracketTag: Boolean
    )

    private fun extractSmsSignatures(body: String): SignatureExtraction {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) {
            return SignatureExtraction(null, null, null, false)
        }

        val leadingCn = LEADING_CN_BRACKET_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.trim()
        val leadingAscii = if (leadingCn == null) {
            LEADING_ASCII_BRACKET_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.trim()
                ?.takeIf { it !in MEDIA_PLACEHOLDER_WORDS }
        } else null
        val leading = leadingCn ?: leadingAscii

        val trailing = TRAILING_CN_BRACKET_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.trim()
            ?.takeIf { it != leading }

        val validLeading = leading?.takeIf { !isGenericPseudoSignature(it) }
        val validTrailing = trailing?.takeIf { !isGenericPseudoSignature(it) }

        // 若开头是事由词（如【话费充值提醒】）而结尾是实名机构（如【中国电信】），优先取结尾实名机构；
        // 若首尾皆为合法机构名，优先取开头工信部标准签名位。
        val verifiedBrand = validLeading ?: validTrailing
        val hasAnyBracket = (leading != null || trailing != null)

        return SignatureExtraction(
            leadingRawTag = leading,
            trailingRawTag = trailing,
            verifiedBrand = verifiedBrand,
            hasAnyBracketTag = hasAnyBracket
        )
    }

    /**
     * 护栏一：识别不可跨号码合并的「通用事由词 / 营销噱头伪签名」（如 `【温馨提示】`、`【VIP专享】`、`【口腔福利】`、`【话费充值提醒】`）
     */
    internal fun isGenericPseudoSignature(candidate: String): Boolean {
        val clean = candidate.trim()
        if (clean.length < 2 || clean.length > 16) return true
        if (clean.all { it.isDigit() || it.isWhitespace() }) return true

        val lower = clean.lowercase(Locale.ROOT)
        if (lower in EXACT_PSEUDO_SIGNATURE_WORDS) return true

        // 若包含明确实名机构词根（如“省建设厅短信服务”、“招商银行信用卡”），视为合法专有机构签名
        if (REAL_ENTITY_ANCHOR_KEYWORDS.any { clean.contains(it) }) {
            // 但排除诸如“银行卡提醒”、“信用卡福利”这类无品牌名的泛词
            if (!clean.startsWith("银行卡") && !clean.startsWith("信用卡")) {
                return false
            }
        }

        return PSEUDO_SIGNATURE_SUFFIXES.any { clean.endsWith(it) }
    }

    private fun isPromoOrBroadcastSms(
        packageName: String,
        title: String,
        body: String,
        hasUnsubscribeFooter: Boolean
    ): Boolean {
        val hasAuthSignal = InstantNotificationDetector.hasSuspectedAuthSignal(
            packageName = packageName,
            title = title,
            content = body
        )
        if (hasAuthSignal) return false

        val hasPickupCode = InstantNotificationDetector.extractParcelPickupCode("$title $body") != null
        if (hasPickupCode) return false

        val isDisguisedLoanOrPromo = DISGUISED_SMS_LOAN_OR_PROMO_KEYWORDS.any { body.contains(it) }

        // 个人真实月度账单送达通知（部分银行法定附带“拒收请回复R”尾缀，需前置豁免防误归营销推送轨）
        if (!isDisguisedLoanOrPromo && MONTHLY_STATEMENT_DELIVERY_REGEX.containsMatchIn(body)) {
            return false
        }

        // 法定商业营销退订尾缀（如“拒收请回复R”、“回T退订”）直接归入品牌推送短信轨（前序已豁免验证码、取件码与月度账单）
        if (hasUnsubscribeFooter) return true

        val lower = body.lowercase(Locale.ROOT)

        // 个人真实账务流水、充值缴存、票务物流与医疗政务履约 -> 严留服务轨
        if (!isDisguisedLoanOrPromo && PERSONAL_FULFILLMENT_SMS_REGEX.containsMatchIn(body)) {
            return false
        }

        if (LocalRuleScoringEngine.looksLikeObviousPromoNoise(lower)) return true
        if (isDisguisedLoanOrPromo) return true
        if (LOTTERY_BROADCAST_SMS_REGEX.containsMatchIn(body)) return true

        return false
    }

    private fun stripRedundantLeadingSignature(
        body: String,
        leadingTag: String?,
        baseEntityName: String
    ): String {
        if (leadingTag.isNullOrEmpty()) return body
        if (!leadingTag.equals(baseEntityName, ignoreCase = true)) return body

        return body
            .removePrefix("【$leadingTag】")
            .removePrefix("[$leadingTag]")
            .trim()
            .ifEmpty { body }
    }

    private fun stripSmsUnreadSuffix(rawTitle: String): String {
        if (rawTitle.isEmpty()) return ""
        return rawTitle.replace(SMS_UNREAD_COUNT_SUFFIX_REGEX, "").trim()
    }

    private fun isAutomatedPortNumber(title: String): Boolean {
        val digits = normalizePhoneDigits(title) ?: return false
        if (digits.isEmpty()) return false
        if (digits.startsWith("106") ||
            digits.startsWith("100") ||
            digits.startsWith("95") ||
            digits.startsWith("96") ||
            digits.startsWith("123") ||
            digits.startsWith("400") ||
            digits.startsWith("800")
        ) {
            return true
        }
        // 纯短号（如 5~8 位行业特服短号），排除 11 位大陆手机号及 >=9 位常规固话/国际号
        return digits.length in 3..8 && !title.trim().startsWith("+")
    }

    private fun isRawNumericOrShortCodeTitle(title: String): Boolean {
        return normalizePhoneDigits(title) != null
    }

    private fun normalizePhoneDigits(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        // 若包含中文或英文字母则不是纯号码标题
        if (trimmed.any { it.isLetter() || Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }) {
            return null
        }
        val compact = trimmed
            .replace(" ", "")
            .replace("-", "")
            .replace("(", "")
            .replace(")", "")
            .removePrefix("+86")
            .removePrefix("0086")
            .removePrefix("+")
        return compact.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
    }

    private fun isRecognizedInstitutionName(title: String): Boolean {
        if (title.isEmpty()) return false
        return INSTITUTION_NAME_KEYWORDS.any { title.contains(it) }
    }

    private fun extractLatestMessagingStylePair(extras: Bundle): Pair<String?, String?> {
        return runCatching {
            @Suppress("DEPRECATION")
            val rawMessages = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return null to null
            val lastBundle = rawMessages.lastOrNull() as? Bundle ?: return null to null
            val sender = lastBundle.getCharSequence("sender")?.toString()?.trim()
            val text = lastBundle.getCharSequence("text")?.toString()?.trim()
            sender to text
        }.getOrDefault(null to null)
    }

    companion object {
        const val SMS_SERVICE_TRACK_MARKER = "SMS_SERVICE_TRACK"
        const val SMS_PROMO_PUSH_MARKER = "SMS_PROMO_PUSH_TRACK"
        const val SMS_HUMAN_PRIVATE_MARKER = "SMS_HUMAN_PRIVATE"
        const val SMS_PROMO_SUFFIX_ZH = "的推送短信"

        fun isSmsPackage(packageName: String): Boolean {
            val pkg = packageName.trim().lowercase(Locale.ROOT)
            return pkg.endsWith(".mms") ||
                pkg.contains("android.mms") ||
                pkg.contains("apps.messaging") ||
                pkg.contains("android.messaging") ||
                pkg == "com.huawei.message"
        }

        fun isSmsPromoPushTrack(senderId: String?): Boolean {
            return senderId?.startsWith(SMS_PROMO_PUSH_MARKER) == true
        }

        private val GENERIC_SMS_APP_TITLES = setOf(
            "信息", "短信", "消息", "彩信", "Messages", "Messaging", "SMS"
        )

        private val MEDIA_PLACEHOLDER_WORDS = setOf(
            "图片", "语音", "视频", "表情", "动画表情", "彩信", "位置", "名片", "文件"
        )

        private val SMS_UNREAD_COUNT_SUFFIX_REGEX = Regex(
            """\s*[(（]\d+\s*(?:条新?(?:信息|短信|消息)|unread)?[)）]$""",
            RegexOption.IGNORE_CASE
        )

        private val LEADING_CN_BRACKET_REGEX = Regex("""^【([^】]{2,18})】""")
        private val LEADING_ASCII_BRACKET_REGEX = Regex("""^\[([^\]]{2,18})]""")
        private val TRAILING_CN_BRACKET_REGEX = Regex("""【([^】]{2,16})】[。！!.\s]*$""")

        private val UNSUBSCRIBE_FOOTER_REGEX = Regex(
            """拒收请回复|退订请?回|回\s*[A-Za-z0-9]{1,3}\s*退订|回复\s*(?:TD|R|N|T)\b|退订回\s*[A-Za-z0-9]|unsubscribe|stop\s+to\s+opt\s+out""",
            RegexOption.IGNORE_CASE
        )

        private val EXACT_PSEUDO_SIGNATURE_WORDS = setOf(
            "温馨提示", "重要通知", "系统通知", "服务通知", "紧急通知", "通知", "公告", "提醒",
            "账单提醒", "话费充值提醒", "充值提醒", "流量提醒", "消费提醒", "动账提醒", "交易提醒",
            "还款提醒", "取件通知", "派件通知", "安全提醒", "登录提醒", "验证码",
            "限时特惠", "优惠活动", "特惠通知", "福利派送", "会员福利", "vip专享", "专属福利",
            "健康提醒", "中奖通知", "积分提醒", "活动通知", "新品上市", "感恩回馈"
        )

        private val PSEUDO_SIGNATURE_SUFFIXES = listOf(
            "提醒", "通知", "提示", "公告", "预警", "福利", "特惠", "专享", "活动", "大促", "攻略", "指南", "礼包"
        )

        private val REAL_ENTITY_ANCHOR_KEYWORDS = listOf(
            "银行", "移动", "联通", "电信", "广电", "体彩", "福彩", "邮政", "顺丰", "京东", "淘宝", "天猫",
            "菜鸟", "美团", "支付宝", "微信", "铁路", "航空", "政府", "建设厅", "公积金", "医保", "社保",
            "税务", "交警", "公安", "法院", "医院", "大学", "学院"
        )

        private val INSTITUTION_NAME_KEYWORDS = listOf(
            "银行", "热线", "公积金", "政务", "社保", "医保", "税务", "交警", "交管", "车管",
            "铁路", "12306", "航空", "速运", "快递", "驿站", "中国移动", "中国联通", "中国电信",
            "营业厅", "客服中心", "体彩", "福彩"
        )

        private val PERSONAL_FULFILLMENT_SMS_REGEX = Regex(
            """尾号\d{3,4}|(?:消费|支出|扣款|入账|到账|转入|转出|缴存|成功充值|还款)\s*\d|(?:账户)?余额[为:]?\s*\d|车次|检票口|航班|登机口|派送|签收|挂号|门诊|预约确认"""
        )

        private val DISGUISED_SMS_LOAN_OR_PROMO_KEYWORDS = listOf(
            "备用金", "最高可借", "可借额度", "额度已批", "以审核为准", "闪电贷", "利率券", "免息券",
            "立减金", "限时疯抢", "百亿补贴", "折起", "满减", "领券", "神券", "免费领", "点击领取"
        )

        private val MONTHLY_STATEMENT_DELIVERY_REGEX = Regex(
            """(?:\d{1,2}月|月度|本期|信用卡)账单已(?:送达|生成|出)"""
        )

        private val LOTTERY_BROADCAST_SMS_REGEX = Regex(
            """开奖号码[：:].*(?:销售额|奖池)|第\d+期[：:].*销售点\d+注.*奖"""
        )
    }
}
