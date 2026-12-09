package com.example.inboxzero.core.notificationlistening.parser.implementations

import android.app.Notification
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
            hasOsSensitiveSignal = hasOsSensitiveSignal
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
        hasOsSensitiveSignal: Boolean = false
    ): InboxMessage {
        val cleanTitle = FeedAndServiceParser.stripInvisibleControls(rawTitle)
        val cleanText = FeedAndServiceParser.stripInvisibleControls(rawBody)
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
        val isMentioned = containsChatMentionSignal(cleanTitle) || containsChatMentionSignal(cleanText)
        val isSystemCategory = category in SYSTEM_SERVICE_CATEGORIES

        val isOneWaySystemOrFeed = cleanTitle.isEmpty() ||
            redactionKind != RedactionKind.NONE ||
            packageName == "android" ||
            packageName == "com.android.systemui" ||
            isSystemCategory ||
            ((packageCategory == AppCategory.SERVICE || packageCategory == AppCategory.FEED) && !hasReplyAction)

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

        if (isSystemGroup || !conversationTitle.isNullOrEmpty()) {
            messageType = 2
            extractedGroupName = conversationTitle ?: cleanTitle
        } else if ((packageCategory == AppCategory.CHAT || packageCategory == AppCategory.WORK || hasReplyAction) &&
            cleanTitle.contains(": ")
        ) {
            val parts = cleanTitle.split(": ", limit = 2)
            if (parts.size == 2) {
                messageType = 2
                extractedGroupName = parts[0].trim()
                extractedSenderName = parts[1].trim()
            }
        }

        if (extractedSenderName.isEmpty()) extractedSenderName = "未知发件人"

        val inferredCategoryCode = AppCategory.inferCategory(
            packageName = packageName,
            messageType = messageType,
            title = cleanTitle.ifEmpty { extractedSenderName },
            senderName = extractedSenderName,
            groupName = extractedGroupName,
            content = cleanText
        ).code

        return InboxMessage(
            systemKey = systemKey,
            packageName = packageName,
            appCategory = inferredCategoryCode,
            postTime = postTime,
            title = cleanTitle.ifEmpty { extractedSenderName },
            content = cleanText,
            attachmentType = attachmentType,
            messageType = messageType,
            isMentioned = isMentioned,
            groupName = extractedGroupName,
            senderName = extractedSenderName
        )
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
     * 探测聊天 @提及 信号，排除形如 `user@domain.com` 的普通电子邮箱地址
     */
    private fun containsChatMentionSignal(input: String): Boolean {
        if (!input.contains("@")) return false
        return NON_EMAIL_MENTION_REGEX.containsMatchIn(input)
    }

    companion object {
        private val NON_EMAIL_MENTION_REGEX = Regex("""(?<![A-Za-z0-9._%+-])@(?![\s@]|$)""")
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
