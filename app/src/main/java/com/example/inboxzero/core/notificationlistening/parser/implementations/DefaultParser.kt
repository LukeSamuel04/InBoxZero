package com.example.inboxzero.core.notificationlistening.parser.implementations

import android.app.Notification
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.inboxzero.core.notificationlistening.parser.NotificationParser
import com.example.inboxzero.core.notificationlistening.parser.NotificationRawInspector
import com.example.inboxzero.core.notificationlistening.parser.ParsedNotification
import com.example.inboxzero.core.notificationlistening.parser.PrivacyRedactionDetector
import com.example.inboxzero.core.notificationlistening.parser.RedactionKind
import com.example.inboxzero.core.notificationlistening.scheduler.NotificationProcessScheduler
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage

class DefaultParser : NotificationParser {

    override fun parse(sbn: StatusBarNotification): ParsedNotification {
        Log.d("InboxZero_Parser", "🔀 流量进入 [DefaultParser] 默认通道 (${sbn.packageName})")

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
        val isSystemGroup = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim()
        val shortcutId = notification.shortcutId?.trim()?.takeIf { it.isNotEmpty() }
        val (styleSender, styleText) = extractLatestMessagingStylePair(extras)
        val tickerText = notification.tickerText?.toString()?.trim()
        val hasReplyAction = hasInlineReplyAction(notification)
        val hasOsSensitiveSignal = PrivacyRedactionDetector.detectFromSbn(
            sbn = sbn,
            rawTitle = rawTitle,
            rawBody = effectiveText
        ) != RedactionKind.NONE
        val appDisplayName = NotificationProcessScheduler.messageRepository
            ?.resolveAppDisplayName(sbn.packageName)
            ?: FeedAndServiceParser.resolveFallbackAppDisplayName(sbn.packageName)

        val message = parseFields(
            systemKey = sbn.key,
            packageName = sbn.packageName,
            appDisplayName = appDisplayName,
            postTime = sbn.postTime,
            channelId = notification.channelId,
            category = notification.category,
            rawTitle = rawTitle,
            rawBody = effectiveText,
            tickerText = tickerText,
            conversationTitle = conversationTitle,
            isSystemGroup = isSystemGroup,
            hasReplyAction = hasReplyAction,
            hasOsSensitiveSignal = hasOsSensitiveSignal,
            shortcutId = shortcutId,
            messagingStyleSender = styleSender,
            messagingStyleText = styleText
        )

        return ParsedNotification(
            message = message,
            rawDataLog = NotificationRawInspector.inspect(sbn)
        )
    }

    internal fun parseFields(
        systemKey: String,
        packageName: String,
        appDisplayName: String = FeedAndServiceParser.resolveFallbackAppDisplayName(packageName),
        postTime: Long,
        channelId: String? = null,
        category: String? = null,
        rawTitle: String,
        rawBody: String,
        tickerText: String? = null,
        conversationTitle: String? = null,
        isSystemGroup: Boolean = false,
        hasReplyAction: Boolean = false,
        hasOsSensitiveSignal: Boolean = false,
        shortcutId: String? = null,
        messagingStyleSender: String? = null,
        messagingStyleText: String? = null
    ): InboxMessage {
        val rawCleanTitle = FeedAndServiceParser.stripInvisibleControls(rawTitle)
        val rawCleanText = FeedAndServiceParser.stripInvisibleControls(rawBody.ifBlank { messagingStyleText.orEmpty() })
        val isProtectedCommPkg = FeedAndServiceParser.isProtectedCommunicationPackage(packageName)
        val pkgLower = packageName.trim().lowercase()
        val isDialerOrCallLogPkg = pkgLower.contains("contacts") ||
            pkgLower.contains("dialer") ||
            pkgLower.contains("incallui") ||
            pkgLower.contains("telecom")
        val isProtectedImApp = isProtectedCommPkg && !isDialerOrCallLogPkg
        val hasOsConversationMetadata = !shortcutId.isNullOrEmpty() ||
            isSystemGroup ||
            !conversationTitle.isNullOrEmpty()
        val isBidirectionalChatCandidate = isProtectedImApp || hasOsConversationMetadata || hasReplyAction

        val titleStatus = if (isBidirectionalChatCandidate) {
            TencentNotificationHelper.normalizeConversationTitle(rawCleanTitle)
        } else {
            TencentNotificationHelper.StrippedStatusResult(rawCleanTitle, false, false, false)
        }
        val cleanTitle = titleStatus.cleanText
        val bodyStatus = if (isBidirectionalChatCandidate) {
            TencentNotificationHelper.extractAndStripLeadingStatusTags(rawCleanText)
        } else {
            TencentNotificationHelper.StrippedStatusResult(rawCleanText, false, false, false)
        }
        var cleanText = bodyStatus.cleanText

        val packageCategory = AppCategory.fromPackageName(packageName)
        val redactionKind = PrivacyRedactionDetector.detectFromText(
            rawTitle = cleanTitle,
            rawBody = cleanText,
            hasOsSensitiveSignal = hasOsSensitiveSignal
        )

        // ==========================================
        // 1. 多媒体附件类型推断
        // ==========================================
        val attachmentType = TencentNotificationHelper.detectAttachmentType(cleanText)

        // ==========================================
        // 2. 消息拓扑类型推断 (1=单聊, 2=群聊, 3=系统/服务/动态单向通知)
        // ==========================================
        val isSystemCategory = category in SYSTEM_SERVICE_CATEGORIES
        val isGenericAppShellTitle = cleanTitle.equals(appDisplayName.trim(), ignoreCase = true)
        val groupAtMeSpeaker = if (isProtectedImApp && cleanTitle.isNotEmpty() && !isGenericAppShellTitle) {
            TencentNotificationHelper.matchGroupAtMeSystemTemplate(cleanText)
        } else null
        val isMentioned = titleStatus.hasOfficialAtMe ||
            bodyStatus.hasOfficialAtMe ||
            groupAtMeSpeaker != null ||
            hasExplicitSecondPersonMentionCue(cleanTitle) ||
            hasExplicitSecondPersonMentionCue(cleanText)

        val isEnterpriseBuiltinOneWayChannel = isProtectedImApp &&
            !hasOsConversationMetadata &&
            (cleanTitle in ENTERPRISE_IM_ONE_WAY_APP_TITLES || cleanText.startsWith("[行业资讯]"))

        if (isEnterpriseBuiltinOneWayChannel) {
            val channelTitle = cleanTitle.ifEmpty { appDisplayName }
            val inferredCat = AppCategory.inferCategory(
                packageName = packageName,
                messageType = 3,
                title = channelTitle,
                senderName = channelTitle,
                content = cleanText
            ).code
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = inferredCat,
                postTime = postTime,
                title = channelTitle,
                content = cleanText,
                attachmentType = attachmentType,
                messageType = 3,
                isMentioned = false,
                groupName = null,
                senderName = channelTitle,
                senderId = FeedAndServiceParser.SERVICE_FULFILLMENT_MARKER
            )
        }

        val isOneWaySystemOrFeed = cleanTitle.isEmpty() ||
            redactionKind != RedactionKind.NONE ||
            packageName == "android" ||
            packageName == "com.android.systemui" ||
            isSystemCategory ||
            (isProtectedImApp && isGenericAppShellTitle && !hasOsConversationMetadata) ||
            ((packageCategory == AppCategory.SERVICE || packageCategory == AppCategory.FEED) &&
                !isBidirectionalChatCandidate)

        if (isOneWaySystemOrFeed) {
            val dualTrack = FeedAndServiceParser.parseOneWayNotification(
                packageName = packageName,
                appDisplayName = appDisplayName,
                channelId = channelId,
                category = category,
                rawTitle = cleanTitle,
                rawBody = cleanText,
                tickerText = tickerText,
                hasOsSensitiveSignal = hasOsSensitiveSignal
            )
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = dualTrack.resolvedCategory.code,
                postTime = postTime,
                title = dualTrack.cleanTitle,
                content = dualTrack.cleanContent,
                attachmentType = attachmentType,
                messageType = 3,
                isMentioned = false,
                groupName = null,
                senderName = dualTrack.senderName,
                senderId = dualTrack.senderId
            )
        }

        var messageType = 1
        var extractedGroupName: String? = null
        var extractedSenderName = cleanTitle

        if (groupAtMeSpeaker != null) {
            messageType = 2
            extractedGroupName = cleanTitle
            extractedSenderName = groupAtMeSpeaker.ifEmpty { cleanTitle }
        } else if (isSystemGroup || !conversationTitle.isNullOrEmpty()) {
            messageType = 2
            val resolvedGroup = TencentNotificationHelper
                .normalizeConversationTitle(conversationTitle ?: cleanTitle)
                .cleanText
                .ifEmpty { cleanTitle }
            extractedGroupName = resolvedGroup
            val cleanStyleSender = messagingStyleSender?.trim()?.takeIf { it.isNotEmpty() && it != resolvedGroup }
            if (cleanStyleSender != null) {
                extractedSenderName = cleanStyleSender
                if (cleanText.startsWith("$cleanStyleSender: ")) {
                    cleanText = cleanText.removePrefix("$cleanStyleSender: ").trim()
                }
            } else {
                val split = TencentNotificationHelper.splitGroupSpeakerAndContent(cleanText, resolvedGroup, allowNumericSpeaker = true)
                if (split != null) {
                    extractedSenderName = split.first
                    cleanText = split.second
                } else {
                    extractedSenderName = resolvedGroup
                }
            }
        } else if ((packageCategory == AppCategory.CHAT || packageCategory == AppCategory.WORK || isBidirectionalChatCandidate) &&
            cleanTitle.contains(": ")
        ) {
            val parts = cleanTitle.split(": ", limit = 2)
            if (parts.size == 2) {
                val cleanGroupPart = TencentNotificationHelper.normalizeConversationTitle(parts[0]).cleanText.ifEmpty { parts[0].trim() }
                messageType = 2
                extractedGroupName = cleanGroupPart
                extractedSenderName = parts[1].trim()
            }
        } else if (isProtectedImApp) {
            val split = TencentNotificationHelper.splitGroupSpeakerAndContent(cleanText, cleanTitle)
            if (split != null) {
                messageType = 2
                extractedGroupName = cleanTitle
                extractedSenderName = split.first
                cleanText = split.second
            }
        }

        if (extractedSenderName.isEmpty()) extractedSenderName = "未知发件人"
        val effectiveTitle = extractedGroupName ?: cleanTitle.ifEmpty { extractedSenderName }

        val inferredCategoryCode = AppCategory.inferCategory(
            packageName = packageName,
            messageType = messageType,
            title = effectiveTitle,
            senderName = extractedSenderName,
            groupName = extractedGroupName,
            content = cleanText
        ).code

        return InboxMessage(
            systemKey = systemKey,
            packageName = packageName,
            appCategory = inferredCategoryCode,
            postTime = postTime,
            title = effectiveTitle,
            content = cleanText,
            attachmentType = attachmentType,
            messageType = messageType,
            isMentioned = isMentioned,
            groupName = extractedGroupName,
            senderName = extractedSenderName,
            shortcutId = shortcutId
        )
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

    /**
     * 探测系统通知是否携带真实的 RemoteInput 双向聊天回复动作
     */
    private fun hasInlineReplyAction(notification: Notification): Boolean {
        val actions = notification.actions ?: return false
        return actions.any { action ->
            val inputs = action.remoteInputs
            inputs != null && inputs.isNotEmpty()
        }
    }

    /**
     * 仅匹配系统/客户端明确指向机主本人的二/一人称点名提示（如企微/飞书/Telegram/Teams 的 `@了你`、`提及了你`、`mentioned you`），
     * 严禁对普通聊天正文里的裸 `@他人` 置位 `isMentioned`，彻底杜绝群友互相 `@别人` 引发虚假 78 分提权。
     */
    private fun hasExplicitSecondPersonMentionCue(input: String): Boolean {
        if (input.isBlank()) return false
        return EXPLICIT_PERSONAL_MENTION_CUE_REGEX.containsMatchIn(input)
    }

    companion object {
        private val EXPLICIT_PERSONAL_MENTION_CUE_REGEX = Regex(
            """@了你|提及了你|提到了你|有人@你|有人@我|\bmentioned\s+you\b|\bnämnde\s+dig\b""",
            RegexOption.IGNORE_CASE
        )
        private val ENTERPRISE_IM_ONE_WAY_APP_TITLES = setOf(
            "通勤提醒",
            "新闻公告",
            "企业公告",
            "考勤打卡",
            "打卡提醒",
            "日程提醒",
            "审批提醒",
            "行业资讯"
        )
        private val SYSTEM_SERVICE_CATEGORIES = setOf(
            Notification.CATEGORY_SYSTEM,
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_STATUS,
            Notification.CATEGORY_PROMO,
            Notification.CATEGORY_RECOMMENDATION,
            Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_REMINDER,
            Notification.CATEGORY_EVENT,
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_ERROR
        )
    }
}
