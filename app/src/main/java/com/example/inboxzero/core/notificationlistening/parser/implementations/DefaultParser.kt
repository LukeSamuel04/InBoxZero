package com.example.inboxzero.core.notificationlistening.parser.implementations

import android.app.Notification
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.inboxzero.core.notificationlistening.parser.NotificationParser
import com.example.inboxzero.core.notificationlistening.parser.NotificationRawInspector
import com.example.inboxzero.core.notificationlistening.parser.ParsedNotification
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
        val text = primaryText.ifEmpty { bigText }
        val rawLog = NotificationRawInspector.inspect(sbn)

        val systemKey = sbn.key
        val packageCategory = AppCategory.fromPackageName(sbn.packageName)
        val hasReplyAction = hasInlineReplyAction(notification)

        // ==========================================
        // 1. 多媒体附件类型推断
        // ==========================================
        val attachmentType = TencentNotificationHelper.detectAttachmentType(text)

        // ==========================================
        // 2. 消息拓扑类型精准推断 (1=单聊, 2=群聊, 3=系统/服务单向通知)
        // ==========================================
        val isMentioned = containsChatMentionSignal(rawTitle) || containsChatMentionSignal(text)
        val isSystemCategory = notification.category in SYSTEM_SERVICE_CATEGORIES

        var messageType = 1
        var extractedGroupName: String? = null
        var extractedSenderName = rawTitle

        if (rawTitle.isEmpty() || sbn.packageName == "android" || sbn.packageName == "com.android.systemui") {
            // 纯系统底层通知
            messageType = 3
            extractedSenderName = rawTitle.ifEmpty { "系统推送" }
        } else if (isSystemCategory ||
            ((packageCategory == AppCategory.SERVICE || packageCategory == AppCategory.FEED) && !hasReplyAction)
        ) {
            // 银行、快递、电商、社媒动态、验证器等不带快捷回复入口的单向推送 -> 归为单向通知 (0ms 防抖且隐藏无用回复框)
            messageType = 3
            extractedSenderName = rawTitle
        } else {
            val isSystemGroup = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
            val conversationTitle = extras.getString(Notification.EXTRA_CONVERSATION_TITLE)?.trim()

            if (isSystemGroup || !conversationTitle.isNullOrEmpty()) {
                messageType = 2
                extractedGroupName = conversationTitle ?: rawTitle
            } else if ((packageCategory == AppCategory.CHAT || packageCategory == AppCategory.WORK || hasReplyAction) &&
                rawTitle.contains(": ")
            ) {
                val parts = rawTitle.split(": ", limit = 2)
                if (parts.size == 2) {
                    messageType = 2
                    extractedGroupName = parts[0].trim()
                    extractedSenderName = parts[1].trim()
                }
            }
        }

        if (extractedSenderName.isEmpty()) extractedSenderName = "未知发件人"

        val inferredCategoryCode = AppCategory.inferCategory(
            packageName = sbn.packageName,
            messageType = messageType,
            title = rawTitle.ifEmpty { extractedSenderName },
            senderName = extractedSenderName,
            groupName = extractedGroupName,
            content = text
        ).code

        val message = InboxMessage(
            systemKey = systemKey,
            packageName = sbn.packageName,
            appCategory = inferredCategoryCode,
            postTime = sbn.postTime,
            title = rawTitle.ifEmpty { extractedSenderName },
            content = text,
            attachmentType = attachmentType,
            messageType = messageType,
            isMentioned = isMentioned,
            groupName = extractedGroupName,
            senderName = extractedSenderName
        )

        return ParsedNotification(
            message = message,
            rawDataLog = rawLog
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
