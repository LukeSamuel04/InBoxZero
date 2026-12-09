package com.example.inboxzero.core.notificationlistening.parser.implementations

import android.app.Notification
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.inboxzero.core.notificationlistening.parser.NotificationParser
import com.example.inboxzero.core.notificationlistening.parser.NotificationRawInspector
import com.example.inboxzero.core.notificationlistening.parser.ParsedNotification
import com.example.inboxzero.core.notificationlistening.parser.PrivacyRedactionDetector
import com.example.inboxzero.core.notificationlistening.parser.RedactionKind
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import java.util.Locale

/**
 * 微信专属通知解析器 (`com.tencent.mm` / `com.tencent.wechat`)
 *
 * 基于真机 SBN 抓包特征构建的确定性解析规则：
 * 1. **系统与服务号精准分流 (`messageType = 3`)**：
 *    识别 `reminder_channel_id`（如 Windows/Mac 登录确认与二维码失效提醒）、`微信支付`、`微信团队` 及医院/银行/快递/政务/公众号推送；
 * 2. **单聊 vs 群聊零误差判定（`tickerText` 不变量 + `[N条]` 前缀还原）**：
 *    - 微信单聊第 1 条 `text = "正文"`、第 2+ 条 `text = "[3条]好友名: 正文"`，且 `tickerText` 恒以 `"$title: "` 开头；
 *      自动剥除 `[N条]` 与重复的 `"好友名: "`，保证单聊即使发送带冒号句子（如 `"注意: 今晚8点交"`）也绝不误拆为群聊；
 *    - 微信群聊 `title = "群名"`，`text = "([N条])([有人@我])群成员: 正文"`，且 `tickerText` 以 `"群成员: "` 开头（不等于 `"$title: "`）；
 *      精准提取 `groupName`、`senderName` 与干净正文，确保群会话 100% 聚合且触发正确的群防抖与泊松降噪；
 * 3. **真 `@我` 防误报**：
 *    仅认微信官方注入的 `[有人@我]` / `[@我]` 标签，彻底过滤群友之间互相 `@他人` 引发的虚假高分破窗。
 */
class WeChatParser : NotificationParser {

    override fun parse(sbn: StatusBarNotification): ParsedNotification {
        Log.d("InboxZero_Parser", "💬 流量进入 [WeChatParser] 微信专属通道")

        val notification = sbn.notification
        val extras = notification.extras
        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
            ?.ifEmpty { extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()?.trim() }
            ?: ""
        val primaryText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim() ?: ""
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim() ?: ""
        val rawBody = primaryText.ifEmpty { bigText }
        val tickerText = notification.tickerText?.toString()?.trim()
        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim()
        val isSystemGroup = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        val shortcutId = notification.shortcutId?.trim()?.takeIf { it.isNotEmpty() }
        val hasOsSensitiveSignal = PrivacyRedactionDetector.detectFromSbn(
            sbn = sbn,
            rawTitle = rawTitle,
            rawBody = rawBody
        ) != RedactionKind.NONE
        val rawLog = NotificationRawInspector.inspect(sbn)

        val message = parseFields(
            systemKey = sbn.key,
            packageName = sbn.packageName,
            postTime = sbn.postTime,
            channelId = notification.channelId.orEmpty(),
            category = notification.category,
            rawTitle = rawTitle,
            rawBody = rawBody,
            tickerText = tickerText,
            conversationTitle = conversationTitle,
            isSystemGroup = isSystemGroup,
            hasOsSensitiveSignal = hasOsSensitiveSignal,
            shortcutId = shortcutId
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
        channelId: String,
        category: String?,
        rawTitle: String,
        rawBody: String,
        tickerText: String?,
        conversationTitle: String? = null,
        isSystemGroup: Boolean = false,
        hasOsSensitiveSignal: Boolean = false,
        shortcutId: String? = null
    ): InboxMessage {
        val titleStatus = TencentNotificationHelper.normalizeConversationTitle(rawTitle)
        val cleanTitle = titleStatus.cleanText
        val bodyStatus = TencentNotificationHelper.extractAndStripLeadingStatusTags(rawBody)
        var cleanContent = bodyStatus.cleanText

        val hasOfficialAtMe = titleStatus.hasOfficialAtMe || bodyStatus.hasOfficialAtMe
        val hasMassBroadcast = titleStatus.hasMassBroadcast || bodyStatus.hasMassBroadcast

        val cleanTicker = tickerText?.let {
            TencentNotificationHelper.extractAndStripLeadingStatusTags(it).cleanText
        }

        val redactionKind = PrivacyRedactionDetector.detectFromText(
            rawTitle = cleanTitle,
            rawBody = cleanContent,
            hasOsSensitiveSignal = hasOsSensitiveSignal
        )
        if (redactionKind != RedactionKind.NONE) {
            val genericWeChatTitles = setOf("微信", "wechat", "weixin")
            val nonGenericTitle = cleanTitle.takeIf {
                it.isNotEmpty() && it.lowercase(Locale.ROOT) !in genericWeChatTitles &&
                    !PrivacyRedactionDetector.isRedactedMessageContent(it)
            }
            val recoveredFromTicker = cleanTicker
                ?.substringBefore(": ")
                ?.trim()
                ?.takeIf {
                    it.isNotEmpty() && it.lowercase(Locale.ROOT) !in genericWeChatTitles &&
                        !PrivacyRedactionDetector.isRedactedMessageContent(it)
                }
            val recoveredSource = nonGenericTitle ?: recoveredFromTicker
            val placeholder = PrivacyRedactionDetector.placeholderFor(redactionKind)

            return if (recoveredSource != null) {
                val resolvedGroup = if (isSystemGroup || !conversationTitle.isNullOrEmpty()) {
                    TencentNotificationHelper.normalizeConversationTitle(conversationTitle ?: recoveredSource)
                        .cleanText
                        .ifEmpty { recoveredSource }
                } else null
                val resolvedType = if (resolvedGroup != null) 2 else 1
                InboxMessage(
                    systemKey = systemKey,
                    packageName = packageName,
                    appCategory = AppCategory.CHAT.code,
                    postTime = postTime,
                    title = resolvedGroup ?: recoveredSource,
                    content = placeholder,
                    attachmentType = 0,
                    messageType = resolvedType,
                    isMentioned = hasOfficialAtMe,
                    groupName = resolvedGroup,
                    senderName = recoveredSource
                )
            } else {
                val marker = if (redactionKind == RedactionKind.APP_PREVIEW_OR_LOCK_HIDDEN) {
                    PrivacyRedactionDetector.PRIVACY_APP_LOCK_AGGREGATE_MARKER
                } else {
                    PrivacyRedactionDetector.PRIVACY_BLIND_BOX_MARKER
                }
                InboxMessage(
                    systemKey = systemKey,
                    packageName = packageName,
                    appCategory = AppCategory.CHAT.code,
                    postTime = postTime,
                    title = "微信",
                    content = placeholder,
                    attachmentType = 0,
                    messageType = 3,
                    isMentioned = false,
                    groupName = null,
                    senderName = "微信 · 隐私保护通知",
                    senderId = marker
                )
            }
        }

        val messageType: Int
        var extractedGroupName: String? = null
        var extractedSenderName: String
        var resolvedIsMentioned = hasOfficialAtMe
        val groupAtMeSpeaker = if (cleanTitle.isNotEmpty() && cleanTitle !in WECHAT_BUILTIN_SYSTEM_TITLES) {
            TencentNotificationHelper.matchGroupAtMeSystemTemplate(cleanContent)
        } else null
        val voipCallerFromGenericTitle = if (cleanTitle in GENERIC_VOIP_SHELL_TITLES) {
            TencentNotificationHelper.matchGenericVoipCallCaller(cleanContent)
        } else null
        val hasGroupTitleCue = GROUP_CONTAINER_SUFFIXES.any { cleanTitle.endsWith(it, ignoreCase = true) }

        when {
            // 0a. 泛化标题下的音视频呼叫还原（如 title="微信", text="张三邀请你进行语音通话" -> 归入张三会话）
            voipCallerFromGenericTitle != null -> {
                messageType = 1
                extractedSenderName = voipCallerFromGenericTitle
                resolvedIsMentioned = true
            }

            // 0b. 微信固定无冒号群 @ 模板（如 #741 title="Family", text="LukeSamuel在群聊中@了你"）
            groupAtMeSpeaker != null -> {
                messageType = 2
                extractedGroupName = cleanTitle
                extractedSenderName = groupAtMeSpeaker.ifEmpty { cleanTitle }
                resolvedIsMentioned = true
            }

            // 1. 微信底层系统安全提醒 / 微信支付 / 官方内置服务号 -> 单向通知 (messageType = 3)
            isWeChatSystemOrOfficialPush(
                cleanTitle = cleanTitle,
                cleanBody = cleanContent,
                channelId = channelId,
                category = category,
                hasOfficialAtMe = resolvedIsMentioned,
                hasMassBroadcast = hasMassBroadcast
            ) -> {
                messageType = 3
                extractedSenderName = cleanTitle.ifEmpty { "微信" }
                val redundantPrefix = "$extractedSenderName: "
                if (cleanContent.startsWith(redundantPrefix)) {
                    cleanContent = cleanContent.removePrefix(redundantPrefix).trim()
                }
            }

            // 2. 系统标准群组元数据明确声明为群聊
            isSystemGroup || !conversationTitle.isNullOrEmpty() -> {
                messageType = 2
                val resolvedGroup = TencentNotificationHelper
                    .normalizeConversationTitle(conversationTitle ?: cleanTitle)
                    .cleanText
                    .ifEmpty { cleanTitle }
                extractedGroupName = resolvedGroup
                val split = TencentNotificationHelper.splitGroupSpeakerAndContent(
                    body = cleanContent,
                    cleanTitle = resolvedGroup,
                    allowNumericSpeaker = true
                )
                if (split != null) {
                    extractedSenderName = split.first
                    cleanContent = split.second
                } else {
                    extractedSenderName = resolvedGroup.ifEmpty { "微信群成员" }
                }
            }

            // 3. 单聊多条未读确定性命中：剥除 [N条] 后以 "$cleanTitle: " 开头（如 "[3条]董修瑜: 有个会议..."）
            cleanTitle.isNotEmpty() && cleanContent.startsWith("$cleanTitle: ") -> {
                messageType = 1
                extractedSenderName = cleanTitle
                cleanContent = cleanContent.removePrefix("$cleanTitle: ").trim()
            }

            // 4. tickerText 不变量精确分流单聊 vs 群聊
            else -> {
                val tickerProvesPrivateChat = cleanTitle.isNotEmpty() &&
                    !cleanTicker.isNullOrEmpty() &&
                    cleanTicker.startsWith("$cleanTitle: ") &&
                    !resolvedIsMentioned &&
                    !hasMassBroadcast

                if (tickerProvesPrivateChat) {
                    messageType = 1
                    extractedSenderName = cleanTitle
                } else {
                    val tickerProvesNonSelfSpeaker = cleanTitle.isNotEmpty() &&
                        !cleanTicker.isNullOrEmpty() &&
                        !cleanTicker.startsWith("$cleanTitle: ")
                    val split = TencentNotificationHelper.splitGroupSpeakerAndContent(
                        body = cleanContent,
                        cleanTitle = cleanTitle,
                        allowNumericSpeaker = hasGroupTitleCue || tickerProvesNonSelfSpeaker || bodyStatus.hadUnreadCountPrefix
                    )
                    if (split != null) {
                        // 群聊命中（含 #1223 亿城嘉园业主群 "[2条]16: 有一个双车位出租，价格优惠"）
                        messageType = 2
                        extractedGroupName = cleanTitle.ifEmpty { "微信群聊" }
                        extractedSenderName = split.first
                        cleanContent = split.second
                    } else if (resolvedIsMentioned || hasMassBroadcast) {
                        messageType = 2
                        extractedGroupName = cleanTitle.ifEmpty { "微信群聊" }
                        extractedSenderName = cleanTitle.ifEmpty { "微信群成员" }
                    } else {
                        messageType = 1
                        extractedSenderName = cleanTitle.ifEmpty { "微信联系人" }
                    }
                }
            }
        }

        if (hasMassBroadcast &&
            !cleanContent.contains("@所有人") &&
            !cleanContent.contains("@全体成员") &&
            !cleanContent.startsWith("[群公告]")
        ) {
            cleanContent = "[群公告] $cleanContent"
        }

        if (extractedSenderName.isEmpty()) {
            extractedSenderName = "微信联系人"
        }

        val attachmentType = TencentNotificationHelper.detectAttachmentType(cleanContent)
        val effectiveTitle = when {
            voipCallerFromGenericTitle != null -> voipCallerFromGenericTitle
            messageType == 2 -> extractedGroupName ?: cleanTitle.ifEmpty { extractedSenderName }
            else -> cleanTitle.ifEmpty { extractedSenderName }
        }

        val inferredCategoryCode = AppCategory.inferCategory(
            packageName = packageName,
            messageType = messageType,
            title = effectiveTitle,
            senderName = extractedSenderName,
            groupName = extractedGroupName,
            content = cleanContent
        ).code

        return InboxMessage(
            systemKey = systemKey,
            packageName = packageName,
            appCategory = inferredCategoryCode,
            postTime = postTime,
            title = effectiveTitle,
            content = cleanContent,
            attachmentType = attachmentType,
            messageType = messageType,
            isMentioned = resolvedIsMentioned,
            groupName = extractedGroupName,
            senderName = extractedSenderName,
            shortcutId = shortcutId
        )
    }

    private fun isWeChatSystemOrOfficialPush(
        cleanTitle: String,
        cleanBody: String,
        channelId: String,
        category: String?,
        hasOfficialAtMe: Boolean,
        hasMassBroadcast: Boolean
    ): Boolean {
        if (hasOfficialAtMe || hasMassBroadcast) return false
        if (cleanTitle.isEmpty()) return true

        val chLower = channelId.lowercase(Locale.ROOT)
        if (chLower == "reminder_channel_id" || chLower.contains("remind")) {
            return true
        }
        if (category == Notification.CATEGORY_SYSTEM ||
            category == Notification.CATEGORY_SERVICE ||
            category == Notification.CATEGORY_PROMO
        ) {
            return true
        }

        if (cleanTitle in WECHAT_BUILTIN_SYSTEM_TITLES || cleanBody.contains("请在企业微信中查看")) {
            return true
        }

        // 若标题呈现明确群聊命名后缀（群/组/班/队/社/会/中心内部讨论等）或正文带聊天发言人结构，绝不归为公众号
        if (GROUP_CONTAINER_SUFFIXES.any { cleanTitle.endsWith(it) }) {
            return false
        }
        if (TencentNotificationHelper.splitGroupSpeakerAndContent(cleanBody, cleanTitle) != null) {
            return false
        }

        val titleLower = cleanTitle.lowercase(Locale.ROOT)
        return OFFICIAL_ACCOUNT_TITLE_MARKERS.any { titleLower.contains(it) }
    }

    companion object {
        private val GENERIC_VOIP_SHELL_TITLES = setOf(
            "微信",
            "WeChat",
            "Weixin",
            "语音通话",
            "视频通话"
        )

        private val WECHAT_BUILTIN_SYSTEM_TITLES = setOf(
            "微信",
            "下线通知",
            "登录通知",
            "安全通知",
            "安全提醒",
            "系统通知",
            "帐号安全",
            "账号安全",
            "微信团队",
            "微信支付",
            "微信安全中心",
            "服务通知",
            "订阅号消息",
            "公众号",
            "腾讯新闻",
            "新闻公告",
            "微信运动",
            "文件传输助手"
        )

        private val GROUP_CONTAINER_SUFFIXES = listOf(
            "群", "组", "班", "队", "会", "社", "处", "部", "室", "院", "家", "family"
        )

        private val OFFICIAL_ACCOUNT_TITLE_MARKERS = listOf(
            "公众号", "服务号", "订阅号", "官方", "旗舰店", "专卖店", "福利官",
            "银行", "信用卡", "医院", "门诊", "政务", "社保", "医保", "公积金",
            "铁路", "12306", "航空", "顺丰", "菜鸟", "快递", "速运", "丰巢",
            "供电", "水务", "燃气", "交管"
        )
    }
}
