package com.example.inboxzero.core.notificationlistening.parser.implementations

import android.app.Notification
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.inboxzero.core.notificationlistening.parser.NotificationParser
import com.example.inboxzero.core.notificationlistening.parser.NotificationRawInspector
import com.example.inboxzero.core.notificationlistening.parser.ParsedNotification
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import java.util.Locale

/**
 * 电子邮箱专属通知解析器 (`EmailParser`)
 *
 * 覆盖国际标准流派（Outlook、Gmail、ProtonMail、Thunderbird）与国内厂商推送流派（QQ邮箱、网易邮箱大师、139/189/阿里邮箱、系统自带邮件）：
 * 1. **后台废通知零开销拦截**：静默丢弃 Outlook `"正在优化数据库..."` (`v2.info` / `HxCore`) 与 QQ邮箱 `"邮件发送成功"` (`SEND_MAIL`) 等非来信状态；
 * 2. **长正文与引用链无损提取**：优先按 `EXTRA_BIG_TEXT` 首个换行符精准分离「主题」与「正文」，剥除校邮首次外部来信安全横幅与客户端签名尾巴；
 *    当新回复较短 (`<= 80` 字) 时，自适应清洗邮件头并保留紧随其后的 `120` 字 `---原始邮件---` 前文引用，补全自己发信侧的上下文；
 * 3. **多层中英瑞回复/转发前缀循环剥离**：兼容 `Re:`、`回复：`、`答复：`、`Re: 回复：`、`Fw:Re:`、`SV:` 等无限层嵌套；
 * 4. **严格四元回复链防串台编码**：生成 `包名 | 收件箱账号 | 发件人 | 归一化主题` 链标识，区分 `MAIL_ROOT|`（全新发起/转发，必建新卡）
 *    与 `MAIL_REPLY|`（相互回复，自动并入同收发方+同主题的活跃卡片），并强制 `isMentioned = false` 杜绝邮箱地址 `@` 误报。
 */
class EmailParser : NotificationParser {

    override fun parse(sbn: StatusBarNotification): ParsedNotification {
        Log.d("InboxZero_Parser", "📧 流量进入 [EmailParser] 电子邮箱专属通道 (${sbn.packageName})")

        val notification = sbn.notification
        val extras = notification.extras
        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
            ?.ifEmpty { extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()?.trim() }
            ?: ""
        val primaryText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim() ?: ""
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim() ?: ""
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim()
        val summaryText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString()?.trim()
        val tickerText = notification.tickerText?.toString()?.trim()
        val rawLog = NotificationRawInspector.inspect(sbn)

        val message = parseFields(
            systemKey = sbn.key,
            packageName = sbn.packageName,
            postTime = sbn.postTime,
            sbnTag = sbn.tag,
            channelId = notification.channelId.orEmpty(),
            flags = notification.flags,
            hasContentIntent = notification.contentIntent != null,
            rawTitle = rawTitle,
            primaryText = primaryText,
            bigText = bigText,
            subText = subText,
            summaryText = summaryText,
            tickerText = tickerText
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
        sbnTag: String? = null,
        channelId: String = "",
        flags: Int = 0,
        hasContentIntent: Boolean = true,
        rawTitle: String,
        primaryText: String,
        bigText: String,
        subText: String? = null,
        summaryText: String? = null,
        tickerText: String? = null
    ): InboxMessage {
        // 1. 过滤非来信的客户端后台维护与发信成功回执（返回空 content 由 Scheduler 直接丢弃，0 Token 不入库）
        if (shouldDropNonIncomingMailNoise(
                sbnTag = sbnTag,
                channelId = channelId,
                flags = flags,
                hasContentIntent = hasContentIntent,
                rawTitle = rawTitle,
                primaryText = primaryText,
                bigText = bigText,
                subText = subText
            )
        ) {
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.WORK.code,
                postTime = postTime,
                title = "",
                content = "",
                attachmentType = 0,
                messageType = 3,
                isMentioned = false,
                senderName = ""
            )
        }

        // 2. 如果是邮件发送失败告警，作为高优服务单向警报保留
        if (isMailSendFailureAlert(rawTitle, primaryText)) {
            val alertText = primaryText.ifEmpty { bigText }.ifEmpty { rawTitle }
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.WORK.code,
                postTime = postTime,
                title = rawTitle.ifEmpty { "邮件发送失败" },
                content = alertText,
                attachmentType = 0,
                messageType = 3,
                isMentioned = false,
                groupName = null,
                senderName = rawTitle.ifEmpty { "邮件系统" }
            )
        }

        // 3. 提取收件邮箱账号（多账号防混淆第一维）
        val recipientMailbox = extractRecipientMailbox(
            subText = subText,
            summaryText = summaryText,
            channelId = channelId
        )

        // 4. 提取发件人名称（多账号防混淆第二维）
        val cleanSender = cleanSenderDisplayName(rawTitle).ifEmpty { "未知发件人" }

        // 5. 切分邮件原始主题与原始正文
        val (rawSubject, rawBodyPart) = splitSubjectAndBody(
            primaryText = primaryText,
            bigText = bigText,
            tickerText = tickerText
        )

        // 6. 循环剥离多层 Re:/回复：/Fw:/转发：前缀，识别是否为相互回复链
        val subjectInfo = parseSubjectPrefixes(rawSubject)
        val normalizedSubject = subjectInfo.cleanSubject.ifEmpty { "无主题邮件" }

        // 7. 清洗校邮安全提示横幅、客户端尾巴，并按短回复策略自适应保留前文引用
        val cleanedBody = cleanEmailBodyAndQuote(
            rawBody = rawBodyPart,
            normalizedSubject = normalizedSubject
        )

        val formattedContent = buildFormattedMailContent(
            normalizedSubject = normalizedSubject,
            cleanedBody = cleanedBody,
            isReply = subjectInfo.isReply,
            isForward = subjectInfo.isForward
        )

        // 8. 构造严格的四元回复链标记写入 senderId，交由 MessageRepository 执行精确聚合或分卡
        val chainKey = buildMailChainKey(
            packageName = packageName,
            recipientMailbox = recipientMailbox,
            senderName = cleanSender,
            normalizedSubject = normalizedSubject
        )
        val chainMarker = if (subjectInfo.isReply) {
            "$MAIL_REPLY_MARKER_PREFIX$chainKey"
        } else {
            "$MAIL_ROOT_MARKER_PREFIX$chainKey"
        }

        val displayCardTitle = "$cleanSender · $normalizedSubject"
        val inferredCategoryCode = inferEmailCategory(
            packageName = packageName,
            senderName = cleanSender,
            subject = normalizedSubject,
            content = formattedContent
        ).code

        return InboxMessage(
            systemKey = systemKey,
            packageName = packageName,
            appCategory = inferredCategoryCode,
            postTime = postTime,
            title = displayCardTitle,
            content = formattedContent,
            attachmentType = 0,
            messageType = 3,          // 0ms 免防抖直通 + 隐藏无效内联聊天回复框
            isMentioned = false,      // 邮件绝不触发群聊 @我（彻底根除 a@b.com 邮箱地址误报）
            groupName = normalizedSubject,
            senderName = cleanSender,
            senderId = chainMarker
        )
    }

    private enum class PrefixKind {
        REPLY,
        FORWARD
    }

    internal data class SubjectPrefixResult(
        val cleanSubject: String,
        val isReply: Boolean,
        val isForward: Boolean
    )

    internal fun parseSubjectPrefixes(rawSubject: String): SubjectPrefixResult {
        var remaining = rawSubject.trim()
        var outermostKind: PrefixKind? = null
        var sawAnyReply = false
        var sawAnyForward = false

        while (remaining.isNotEmpty()) {
            val replyMatch = LEADING_REPLY_PREFIX_REGEX.find(remaining)
            if (replyMatch != null) {
                if (outermostKind == null) outermostKind = PrefixKind.REPLY
                sawAnyReply = true
                remaining = remaining.substring(replyMatch.range.last + 1).trimStart()
                continue
            }

            val forwardMatch = LEADING_FORWARD_PREFIX_REGEX.find(remaining)
            if (forwardMatch != null) {
                if (outermostKind == null) outermostKind = PrefixKind.FORWARD
                sawAnyForward = true
                remaining = remaining.substring(forwardMatch.range.last + 1).trimStart()
                continue
            }

            break
        }

        // 仅当最外层动作为回复（如 "Re: ..."、"回复：..."、"Re: 回复：..."、"Re: Fw: ..."）时，才归入相互回复链；
        // 若最外层为转发（如 #823 "Fw:Re: PR #14"），属于将外部邮件新转发给收件人，开启独立新卡片。
        val isReplyAction = (outermostKind == PrefixKind.REPLY)
        val isForwardAction = (outermostKind == PrefixKind.FORWARD) || (sawAnyForward && !sawAnyReply)

        return SubjectPrefixResult(
            cleanSubject = remaining.trim(),
            isReply = isReplyAction,
            isForward = isForwardAction
        )
    }

    private fun splitSubjectAndBody(
        primaryText: String,
        bigText: String,
        tickerText: String?
    ): Pair<String, String> {
        val normalizedBig = bigText.replace("\r\n", "\n").trim()
        val normalizedPrimary = primaryText.replace("\r\n", "\n").trim()

        // 1. Outlook / Gmail 标准 BigTextStyle：首行是完整主题，首个换行后是正文 + 引用
        if (normalizedBig.contains('\n')) {
            val firstNewline = normalizedBig.indexOf('\n')
            val subj = normalizedBig.substring(0, firstNewline).trim()
            val body = normalizedBig.substring(firstNewline + 1).trim()
            if (subj.isNotEmpty()) {
                return subj to body
            }
        }

        // 2. Gmail 另一常见形态：primaryText 是纯主题，而 bigText 是纯正文（不含主题首行）
        if (normalizedPrimary.isNotEmpty() &&
            normalizedBig.isNotEmpty() &&
            normalizedBig != normalizedPrimary &&
            !normalizedPrimary.contains(" • ")
        ) {
            val body = if (normalizedBig.startsWith(normalizedPrimary)) {
                normalizedBig.removePrefix(normalizedPrimary).trimStart('\n', ' ', '•', '-')
            } else {
                normalizedBig
            }
            return normalizedPrimary to body.trim()
        }

        // 3. Outlook 单行紧凑文本回退："主题 • 正文"
        if (normalizedPrimary.contains(" • ")) {
            val idx = normalizedPrimary.indexOf(" • ")
            val subj = normalizedPrimary.substring(0, idx).trim()
            val body = normalizedPrimary.substring(idx + 3).trim()
            if (subj.isNotEmpty()) {
                return subj to body
            }
        }

        // 4. 国内邮箱厂商推送（如 QQ邮箱 VPushChannel_1）：text 与 bigText 均仅包含邮件主题
        val fallbackSubject = normalizedPrimary.ifEmpty { normalizedBig }.ifEmpty { tickerText.orEmpty().trim() }
        return fallbackSubject to ""
    }

    internal fun cleanEmailBodyAndQuote(
        rawBody: String,
        normalizedSubject: String
    ): String {
        if (rawBody.isBlank()) return ""

        // 1. 剥除校邮/企业邮首次外部来信安全横幅（如 Microsoft 365 BTH 校邮 #823/#824/#825）与客户端尾巴
        var working = rawBody
            .replace("\r\n", "\n")
            .replace(SAFETY_BANNER_ZH_REGEX, " ")
            .replace(SAFETY_BANNER_EN_REGEX, " ")
            .replace(EXTERNAL_TAG_PREFIX_REGEX, "")
            .replace(CLIENT_SIGNATURE_TAIL_REGEX, "")
            .trim()

        if (working.isEmpty()) return ""

        // 2. 检测原始邮件引用或转发分隔线（如 #830 "---原始邮件---"、#823 "Original From:"）
        val quoteDividerMatch = QUOTE_DIVIDER_REGEX.find(working)
        if (quoteDividerMatch == null) {
            return collapseWhitespace(working).take(MAX_CLEAN_BODY_CHARS)
        }

        val freshPart = collapseWhitespace(working.substring(0, quoteDividerMatch.range.first))
        val rawQuotedSection = working.substring(quoteDividerMatch.range.first)
        val cleanQuotedBody = extractPureBodyFromQuotedSection(rawQuotedSection, normalizedSubject)

        return when {
            // 新回复本身已足够充实（>80字）：直接丢弃底部历史引用尾巴，节省大模型上下文 Token
            freshPart.length > SHORT_REPLY_QUOTE_THRESHOLD -> {
                freshPart.take(MAX_CLEAN_BODY_CHARS)
            }

            // 短回复（1..80字，如 #830 仅 19 字）：保留最多 120 字清洗后的前文引用，补齐“我自己发出的上一封信”语境
            freshPart.isNotEmpty() && cleanQuotedBody.isNotEmpty() -> {
                "$freshPart [前文: ${cleanQuotedBody.take(MAX_QUOTED_SNIPPET_CHARS)}]"
            }

            freshPart.isNotEmpty() -> freshPart

            // 无附言纯转发（如 #823）：提取被转发邮件的核心内容
            cleanQuotedBody.isNotEmpty() -> cleanQuotedBody.take(MAX_CLEAN_BODY_CHARS)

            else -> collapseWhitespace(working).take(MAX_CLEAN_BODY_CHARS)
        }
    }

    private fun extractPureBodyFromQuotedSection(rawQuote: String, normalizedSubject: String): String {
        var stripped = rawQuote
            .replace(QUOTE_DIVIDER_LEAD_REGEX, " ")
            .replace(CLIENT_SIGNATURE_TAIL_REGEX, " ")
            .replace(QUOTED_HEADER_FIELDS_REGEX, " ")

        // 剥除紧跟在 "主题: Re: xxx" 后与当前归一化主题重复的字面文本
        if (normalizedSubject.isNotEmpty()) {
            val escapedSubj = Regex.escape(normalizedSubject)
            stripped = stripped.replace(
                Regex("""(?:(?:re|fw|fwd|回复|答复|转发)\s*[:：]\s*)*$escapedSubj\s*""", RegexOption.IGNORE_CASE),
                " "
            )
        }

        // 若转发邮件开头残留纯发件人姓名+裸邮箱（如 #823 "Samuel Luke 3489130766@qq.com ..."），做温和去噪
        stripped = stripped.replace(LEADING_BARE_EMAIL_LINE_REGEX, "")
        return collapseWhitespace(stripped)
    }

    private fun buildFormattedMailContent(
        normalizedSubject: String,
        cleanedBody: String,
        isReply: Boolean,
        isForward: Boolean
    ): String {
        val actionTag = when {
            isReply -> "[回复] "
            isForward -> "[转发] "
            else -> ""
        }

        return if (cleanedBody.isNotEmpty()) {
            if (isReply || isForward) {
                "$actionTag$cleanedBody"
            } else {
                "【$normalizedSubject】$cleanedBody"
            }
        } else {
            // 仅含标题的厂商离线推送（如 #828 / #831 QQ邮箱 VPushChannel_1）
            when {
                isReply -> "[回复邮件] 主题：$normalizedSubject"
                isForward -> "[转发邮件] 主题：$normalizedSubject"
                else -> "邮件主题：$normalizedSubject"
            }
        }
    }

    private fun inferEmailCategory(
        packageName: String,
        senderName: String,
        subject: String,
        content: String
    ): AppCategory {
        val fullText = "$senderName $subject $content"
        val baseInferred = AppCategory.inferCategory(
            packageName = packageName,
            messageType = 3,
            title = subject,
            senderName = senderName,
            groupName = subject,
            content = content
        )
        // AppCategory.inferCategory 已支持验证码/账单/医院归 SERVICE、退订促销归 FEED、其余邮件默认归 WORK
        return if (fullText.contains("验证码") || fullText.contains("verification code", ignoreCase = true)) {
            AppCategory.SERVICE
        } else {
            baseInferred
        }
    }

    private fun extractRecipientMailbox(
        subText: String?,
        summaryText: String?,
        channelId: String
    ): String {
        val sub = subText?.trim().orEmpty()
        if (sub.contains("@")) {
            return sub.lowercase(Locale.ROOT)
        }
        val summary = summaryText?.trim().orEmpty()
        if (summary.contains("@")) {
            return summary.lowercase(Locale.ROOT)
        }
        val chMatch = CHANNEL_ACCOUNT_EMAIL_REGEX.find(channelId)
        if (chMatch != null) {
            return chMatch.groupValues[1].lowercase(Locale.ROOT)
        }
        if (sub.isNotEmpty() && !GENERIC_SUBTEXT_LABELS.contains(sub.lowercase(Locale.ROOT))) {
            return sub.lowercase(Locale.ROOT)
        }
        return DEFAULT_MAILBOX_KEY
    }

    private fun cleanSenderDisplayName(rawTitle: String): String {
        val stripped = TencentNotificationHelper.normalizeConversationTitle(rawTitle).cleanText
        // 若标题形如 `"Samuel Luke" <3489130766@qq.com>`，提取干净姓名
        val angleIdx = stripped.indexOf('<')
        val namePart = if (angleIdx > 0 && stripped.endsWith(">")) {
            stripped.substring(0, angleIdx).trim().trim('"', '\'')
        } else {
            stripped.trim().trim('"', '\'')
        }
        return namePart.ifEmpty { stripped }
    }

    private fun shouldDropNonIncomingMailNoise(
        sbnTag: String?,
        channelId: String,
        flags: Int,
        hasContentIntent: Boolean,
        rawTitle: String,
        primaryText: String,
        bigText: String,
        subText: String?
    ): Boolean {
        if (isMailSendFailureAlert(rawTitle, primaryText)) return false

        val chLower = channelId.lowercase(Locale.ROOT).trim()
        if (chLower == "v2.info" || chLower == "send_mail" || chLower == "mail_send" || chLower.contains("sync_status")) {
            return true
        }
        if (sbnTag.equals("HxCore", ignoreCase = true)) {
            return true
        }

        val combined = "$rawTitle $primaryText $bigText".trim()
        if (combined.isEmpty()) return true

        val combinedLower = combined.lowercase(Locale.ROOT)
        if (TRANSIENT_NON_MAIL_PHRASES.any { combinedLower.contains(it) }) {
            return true
        }

        // Outlook 等客户端无点击意图且标记 LOCAL_ONLY 的纯内部通知
        if (!hasContentIntent &&
            (flags and Notification.FLAG_LOCAL_ONLY) != 0 &&
            subText.isNullOrBlank()
        ) {
            return true
        }

        // 多封邮件折叠纯数字壳（无具体主题也无正文，如 "3 封新邮件"）
        if (MULTI_MAIL_COUNT_ONLY_REGEX.matches(rawTitle) && primaryText.isBlank() && bigText.isBlank()) {
            return true
        }

        return false
    }

    private fun isMailSendFailureAlert(rawTitle: String, primaryText: String): Boolean {
        val combined = "$rawTitle $primaryText".lowercase(Locale.ROOT)
        return combined.contains("发送失败") ||
            combined.contains("发信失败") ||
            combined.contains("未能发送") ||
            combined.contains("failed to send") ||
            combined.contains("delivery failed")
    }

    private fun collapseWhitespace(input: String): String {
        return input.replace(WHITESPACE_COLLAPSE_REGEX, " ").trim()
    }

    companion object {
        const val MAIL_ROOT_MARKER_PREFIX = "MAIL_ROOT|"
        const val MAIL_REPLY_MARKER_PREFIX = "MAIL_REPLY|"
        private const val DEFAULT_MAILBOX_KEY = "default_mailbox"

        private const val SHORT_REPLY_QUOTE_THRESHOLD = 80
        private const val MAX_QUOTED_SNIPPET_CHARS = 120
        private const val MAX_CLEAN_BODY_CHARS = 420

        val SUPPORTED_EMAIL_PACKAGES = setOf(
            "com.microsoft.office.outlook",
            "com.tencent.androidqqmail",
            "com.google.android.gm",
            "com.netease.mobimail",
            "com.netease.mail",
            "com.sina.mail",
            "cn.cj.pe",
            "com.corp21cn.mail189",
            "com.alibaba.cloudmail",
            "com.android.email",
            "com.vivo.email",
            "com.xiaomi.email",
            "com.huawei.email",
            "com.samsung.android.email.provider",
            "ch.protonmail.android",
            "com.fsck.k9"
        )

        private val GENERIC_SUBTEXT_LABELS = setOf(
            "新邮件", "邮件", "收件箱", "inbox", "mail", "email"
        )

        private val TRANSIENT_NON_MAIL_PHRASES = listOf(
            "正在优化数据库",
            "optimizing database",
            "正在同步邮件",
            "正在同步...",
            "syncing mail",
            "邮件发送成功",
            "邮件已发送",
            "正在发送邮件",
            "正在发送...",
            "mail sent"
        )

        // 支持中/英/瑞/德多语种回复前缀：Re:, 回复：, 答复：, 自动回复:, SV: (Swedish Svar), AW:
        private val LEADING_REPLY_PREFIX_REGEX = Regex(
            """^(?:re|回复|答复|自动回复|sv|aw)\s*[:：]\s*""",
            RegexOption.IGNORE_CASE
        )

        // 支持中/英/瑞多语种转发前缀：Fw:, Fwd:, 转发：, VB: (Swedish Vidarebefordrat)
        private val LEADING_FORWARD_PREFIX_REGEX = Regex(
            """^(?:fw|fwd|转发|vb)\s*[:：]\s*""",
            RegexOption.IGNORE_CASE
        )

        private val CHANNEL_ACCOUNT_EMAIL_REGEX = Regex(
            """account_([^\s|:;]+@[^\s|:;]+)""",
            RegexOption.IGNORE_CASE
        )

        private val SAFETY_BANNER_ZH_REGEX = Regex(
            """你通常不会收到来自\s*\S+\s*的电子邮件[。.]?\s*了解为什么这一点很重要[。.]?\s*"""
        )

        private val SAFETY_BANNER_EN_REGEX = Regex(
            """You don't often get email from\s*\S+[.]?\s*Learn why this is important[.]?\s*""",
            RegexOption.IGNORE_CASE
        )

        private val EXTERNAL_TAG_PREFIX_REGEX = Regex(
            """^(?:\[(?:External|EXTERNAL|外部邮件)\]\s*)+"""
        )

        private val CLIENT_SIGNATURE_TAIL_REGEX = Regex(
            """(?:\s*(?:获取\s*Outlook\s*for\s*(?:Android|iOS|Mac|Windows)|Get\s+Outlook\s+for\s+(?:Android|iOS|Mac|Windows)|发自我的\s*(?:iPhone|iPad|华为|小米|vivo|OPPO|手机|网易邮箱大师|QQ邮箱)|Sent\s+from\s+my\s+(?:iPhone|iPad|Galaxy|Android|Phone))[。.\s]*)+$""",
            RegexOption.IGNORE_CASE
        )

        private val QUOTE_DIVIDER_REGEX = Regex(
            """(?:---+\s*(?:原始邮件|Original Message|Forwarded [Mm]essage|转发的邮件)\s*---+|\bOriginal From\s*:|\bOn\s+.{6,80}?\bwrote\s*:|在\s*\d{4}年.{4,50}?写道\s*[:：])"""
        )

        private val QUOTE_DIVIDER_LEAD_REGEX = Regex(
            """^(?:---+\s*(?:原始邮件|Original Message|Forwarded [Mm]essage|转发的邮件)\s*---+|在\s*\d{4}年.{4,50}?写道\s*[:：]|\bOn\s+.{6,80}?\bwrote\s*:)"""
        )

        // 剥除引用区内的标准邮件信头字段（发件人/发送时间/收件人/抄送/主题 及英文对应项）
        private val QUOTED_HEADER_FIELDS_REGEX = Regex(
            """(?:(?:发件人|发送时间|日期|收件人|抄送|Original From|From|Sent Time|Sent|Date|To|Cc)\s*[:：]\s*[^;\n]+?[;\n]\s*|(?:发件人|Original From|From)\s*[:：]\s*(?:"[^"]*"\s*)?<[^>]+>\s*|(?:发送时间|Sent Time|Sent|Date)\s*[:：]\s*(?:\d{4}年\S+\s*\S+\s*\S+|[A-Za-z]{3,9}\s+\d{1,2},\s*\d{4}\s+\d{1,2}:\d{2}(?::\d{2})?)\s*|(?:收件人|抄送|To|Cc)\s*[:：]\s*(?:"[^"]*"\s*)?<[^>]+>;?\s*|(?:主题|Subject)\s*[:：]\s*)""",
            RegexOption.IGNORE_CASE
        )

        private val LEADING_BARE_EMAIL_LINE_REGEX = Regex(
            """^[^:：\n]{1,24}\s+[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\s+"""
        )

        private val MULTI_MAIL_COUNT_ONLY_REGEX = Regex(
            """^\d+\s*(?:封新邮件|封未读邮件|封邮件|new emails?|new messages?)$""",
            RegexOption.IGNORE_CASE
        )

        private val WHITESPACE_COLLAPSE_REGEX = Regex("""\s+""")

        fun isEmailPackage(packageName: String): Boolean {
            val lower = packageName.lowercase(Locale.ROOT).trim()
            return lower in SUPPORTED_EMAIL_PACKAGES || lower.endsWith(".mail") || lower.endsWith(".email")
        }

        fun buildMailChainKey(
            packageName: String,
            recipientMailbox: String,
            senderName: String,
            normalizedSubject: String
        ): String {
            val pkg = packageName.trim().lowercase(Locale.ROOT)
            val mailbox = recipientMailbox.trim().lowercase(Locale.ROOT).ifEmpty { DEFAULT_MAILBOX_KEY }
            val sender = senderName.trim().lowercase(Locale.ROOT)
            val subject = normalizedSubject.trim().lowercase(Locale.ROOT)
            return "$pkg|mail|$mailbox|$sender|$subject"
        }
    }
}
