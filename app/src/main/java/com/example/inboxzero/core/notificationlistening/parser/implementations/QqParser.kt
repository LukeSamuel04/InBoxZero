package com.example.inboxzero.core.notificationlistening.parser.implementations

import android.app.Notification
import android.os.Bundle
import android.os.Parcelable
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
 * QQ / TIM 专属通知解析器 (`com.tencent.mobileqq` / `com.tencent.tim` / `com.tencent.qqlite`)
 *
 * 基于真机 QQ NT 架构抓包特征构建的确定性解析规则：
 * 1. **根治动态未读尾巴导致的群会话碎裂**：
 *    精准剥离 `android.title` 尾部的 `(2条新消息)`、`..`、`(100条新消息)`、`(100条以上新消息)`、`(99+条新消息)` 等动态计数后缀，
 *    同时 100% 保护 `"2026级计科(1)班"`、`"研发组(深圳)"` 等正常带括号群名，使同一群聊全天百余条消息稳定聚合成唯一卡片；
 * 2. **群聊 (`messageType = 2`) 与单聊 (`messageType = 1`) 精准归位**：
 *    拆解 QQ 群聊 `"标题=群名(N条新消息)"` + `"正文=群成员昵称: 消息体"` 结构，使活跃水群自动进入 `9s` 防抖合并与泊松刷屏 `-15` 降噪通道；
 * 3. **真 `@我` 防误报**：
 *    仅在携带 QQ 官方 `[有人@我]`、`[@我]`、`[特别关心]` 前缀时置 `isMentioned = true`，彻底消除群友之间互相 `@他人` 的误提权。
 */
class QqParser : NotificationParser {

    override fun parse(sbn: StatusBarNotification): ParsedNotification {
        Log.d("InboxZero_Parser", "🐧 流量进入 [QqParser] QQ 专属通道 (${sbn.packageName})")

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
        val (styleSender, styleText) = extractLatestMessagingStylePair(extras)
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
            channelId = notification.channelId,
            category = notification.category,
            rawTitle = rawTitle,
            rawBody = rawBody,
            tickerText = tickerText,
            conversationTitle = conversationTitle,
            isSystemGroup = isSystemGroup,
            messagingStyleSender = styleSender,
            messagingStyleText = styleText,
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
        channelId: String? = null,
        category: String?,
        rawTitle: String,
        rawBody: String,
        tickerText: String?,
        conversationTitle: String? = null,
        isSystemGroup: Boolean = false,
        messagingStyleSender: String? = null,
        messagingStyleText: String? = null,
        hasOsSensitiveSignal: Boolean = false,
        shortcutId: String? = null
    ): InboxMessage {
        val titleStatus = TencentNotificationHelper.normalizeConversationTitle(rawTitle)
        val cleanTitle = titleStatus.cleanText

        val effectiveRawBody = rawBody.ifEmpty { messagingStyleText.orEmpty() }
        val bodyStatus = TencentNotificationHelper.extractAndStripLeadingStatusTags(effectiveRawBody)
        var cleanContent = bodyStatus.cleanText

        val tickerStatus = tickerText?.let { TencentNotificationHelper.extractAndStripLeadingStatusTags(it) }
        val hasOfficialAtMe = titleStatus.hasOfficialAtMe ||
            bodyStatus.hasOfficialAtMe ||
            (tickerStatus?.hasOfficialAtMe == true)
        val hasMassBroadcast = titleStatus.hasMassBroadcast ||
            bodyStatus.hasMassBroadcast ||
            (tickerStatus?.hasMassBroadcast == true)

        val redactionKind = PrivacyRedactionDetector.detectFromText(
            rawTitle = cleanTitle,
            rawBody = cleanContent,
            hasOsSensitiveSignal = hasOsSensitiveSignal
        )
        if (redactionKind != RedactionKind.NONE) {
            val genericQqTitles = setOf("qq", "tim", "轻聊版qq")
            val nonGenericTitle = cleanTitle.takeIf {
                it.isNotEmpty() && it.lowercase(Locale.ROOT) !in genericQqTitles &&
                    !PrivacyRedactionDetector.isRedactedMessageContent(it)
            }
            val recoveredFromTicker = tickerStatus?.cleanText
                ?.substringBefore(": ")
                ?.let { TencentNotificationHelper.normalizeConversationTitle(it).cleanText }
                ?.takeIf {
                    it.isNotEmpty() && it.lowercase(Locale.ROOT) !in genericQqTitles &&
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
                InboxMessage(
                    systemKey = systemKey,
                    packageName = packageName,
                    appCategory = AppCategory.CHAT.code,
                    postTime = postTime,
                    title = resolvedGroup ?: recoveredSource,
                    content = placeholder,
                    attachmentType = 0,
                    messageType = if (resolvedGroup != null) 2 else 1,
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
                    title = "QQ",
                    content = placeholder,
                    attachmentType = 0,
                    messageType = 3,
                    isMentioned = false,
                    groupName = null,
                    senderName = "QQ · 隐私保护通知",
                    senderId = marker
                )
            }
        }

        val messageType: Int
        var extractedGroupName: String? = null
        var extractedSenderName: String
        var extractedSenderId: String? = null
        var resolvedIsMentioned = hasOfficialAtMe
        val groupAtMeSpeaker = if (cleanTitle.isNotEmpty() && cleanTitle !in QQ_BUILTIN_SYSTEM_TITLES) {
            TencentNotificationHelper.matchGroupAtMeSystemTemplate(cleanContent)
        } else null
        val voipCallerFromGenericTitle = if (cleanTitle in QQ_GENERIC_VOIP_SHELL_TITLES) {
            TencentNotificationHelper.matchGenericVoipCallCaller(cleanContent)
        } else null
        val hasGroupTitleCue = QQ_GROUP_SUFFIXES.any { cleanTitle.endsWith(it, ignoreCase = true) }

        when {
            voipCallerFromGenericTitle != null -> {
                messageType = 1
                extractedSenderName = voipCallerFromGenericTitle
                resolvedIsMentioned = true
            }

            groupAtMeSpeaker != null -> {
                messageType = 2
                extractedGroupName = cleanTitle
                extractedSenderName = groupAtMeSpeaker.ifEmpty { cleanTitle }
                resolvedIsMentioned = true
            }

            // 1. QQ 内置系统/下线顶号/邮箱/动态/安全通知 -> 单向通知 (messageType = 3)
            isQqSystemOrServicePush(
                cleanTitle = cleanTitle,
                cleanBody = cleanContent,
                cleanTicker = tickerStatus?.cleanText,
                channelId = channelId,
                category = category,
                hasOfficialAtMe = resolvedIsMentioned,
                hasMassBroadcast = hasMassBroadcast
            ) -> {
                messageType = 3
                val redundantPrefix = "$cleanTitle: "
                if (cleanTitle.isNotEmpty() && cleanContent.startsWith(redundantPrefix)) {
                    cleanContent = cleanContent.removePrefix(redundantPrefix).trim()
                }
                if (isQqFeedRecommendationPush(cleanTitle, channelId)) {
                    extractedSenderName = "QQ的推送通知"
                    extractedSenderId = FeedAndServiceParser.FEED_PUSH_TRACK_MARKER
                    cleanContent = FeedAndServiceParser.mergeOneWayTitleAndBody(
                        cleanTitle = cleanTitle,
                        rawBody = cleanContent,
                        includeTitlePrefix = cleanTitle.isNotEmpty() && cleanTitle != "QQ"
                    )
                } else {
                    extractedSenderName = cleanTitle.ifEmpty { "QQ" }
                }
            }

            // 2. 标准 MessagingStyle / 系统群组字段显式命中（兼容 TIM 或未来版本）
            isSystemGroup || !conversationTitle.isNullOrEmpty() -> {
                messageType = 2
                val resolvedGroup = TencentNotificationHelper
                    .normalizeConversationTitle(conversationTitle ?: cleanTitle)
                    .cleanText
                    .ifEmpty { cleanTitle }
                extractedGroupName = resolvedGroup

                val cleanStyleSender = messagingStyleSender?.trim()?.takeIf { it.isNotEmpty() && it != resolvedGroup }
                if (cleanStyleSender != null) {
                    extractedSenderName = cleanStyleSender
                    if (cleanContent.startsWith("$cleanStyleSender: ")) {
                        cleanContent = cleanContent.removePrefix("$cleanStyleSender: ").trim()
                    }
                } else {
                    val split = TencentNotificationHelper.splitGroupSpeakerAndContent(cleanContent, resolvedGroup)
                    if (split != null) {
                        extractedSenderName = split.first
                        cleanContent = split.second
                    } else {
                        extractedSenderName = resolvedGroup.ifEmpty { "QQ群成员" }
                    }
                }
            }

            // 3. 单聊重复好友名前缀剥除（如 title="张三(2条新消息)", text="张三: 在吗"）
            cleanTitle.isNotEmpty() && cleanContent.startsWith("$cleanTitle: ") -> {
                messageType = 1
                extractedSenderName = cleanTitle
                cleanContent = cleanContent.removePrefix("$cleanTitle: ").trim()
            }

            // 4. QQ NT 真机群聊 vs 单聊精准分流
            else -> {
                val split = TencentNotificationHelper.splitGroupSpeakerAndContent(
                    body = cleanContent,
                    cleanTitle = cleanTitle,
                    allowNumericSpeaker = hasGroupTitleCue || bodyStatus.hadUnreadCountPrefix
                )
                if (split != null) {
                    // 群聊命中：如 title="塔科夫和平军团交流会所(100条以上新消息)", text="今日成: 还能当尼基塔爹爹"
                    messageType = 2
                    extractedGroupName = cleanTitle.ifEmpty { "QQ群聊" }
                    extractedSenderName = split.first
                    cleanContent = split.second
                } else if (hasMassBroadcast) {
                    messageType = 2
                    extractedGroupName = cleanTitle.ifEmpty { "QQ群聊" }
                    extractedSenderName = cleanTitle.ifEmpty { "QQ群成员" }
                } else {
                    // 单聊命中（含 [特别关心] 私聊好友）
                    messageType = 1
                    extractedSenderName = cleanTitle.ifEmpty { "QQ联系人" }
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
            extractedSenderName = "QQ联系人"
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
            senderId = extractedSenderId,
            shortcutId = shortcutId
        )
    }

    private fun isQqSystemOrServicePush(
        cleanTitle: String,
        cleanBody: String,
        cleanTicker: String?,
        channelId: String?,
        category: String?,
        hasOfficialAtMe: Boolean,
        hasMassBroadcast: Boolean
    ): Boolean {
        if (hasOfficialAtMe || hasMassBroadcast) return false
        if (cleanTitle.isEmpty()) return true
        if (channelId?.equals("CHANNEL_ID_OTHER", ignoreCase = true) == true) {
            return true
        }
        if (category == Notification.CATEGORY_SYSTEM ||
            category == Notification.CATEGORY_SERVICE ||
            category == Notification.CATEGORY_PROMO
        ) {
            return true
        }
        if (cleanTitle in QQ_BUILTIN_SYSTEM_TITLES) {
            return true
        }
        // QQ 真机结构铁律：真人单聊 tickerText 恒为 "$title: $body"，群聊恒为 "$group: $speaker: $body"；
        // 当系统安全弹窗（如异地登录下线警报）弹出时，tickerText 直接等于正文且不带 "$title: " 前缀。
        if (cleanBody.isNotEmpty() &&
            !cleanTicker.isNullOrEmpty() &&
            cleanTicker == cleanBody &&
            TencentNotificationHelper.splitGroupSpeakerAndContent(cleanBody, cleanTitle) == null
        ) {
            return true
        }
        return false
    }

    private fun isQqFeedRecommendationPush(cleanTitle: String, channelId: String?): Boolean {
        if (channelId?.equals("CHANNEL_ID_OTHER", ignoreCase = true) == true) return true
        return cleanTitle in QQ_FEED_RECOMMENDATION_TITLES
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
        private val QQ_GENERIC_VOIP_SHELL_TITLES = setOf(
            "QQ",
            "TIM",
            "语音通话",
            "视频通话"
        )

        private val QQ_GROUP_SUFFIXES = listOf(
            "群", "组", "班", "队", "会", "社", "处", "部", "室", "院"
        )

        private val QQ_BUILTIN_SYSTEM_TITLES = setOf(
            "QQ",
            "下线通知",
            "登录通知",
            "安全通知",
            "安全提醒",
            "系统通知",
            "帐号安全",
            "账号安全",
            "设备锁",
            "QQ邮箱提醒",
            "QQ安全中心",
            "QQ钱包",
            "腾讯新闻",
            "好友动态",
            "QQ空间",
            "QQ运动",
            "群通知",
            "新朋友",
            "关联QQ号消息",
            "我的电脑",
            "我的Android手机",
            "QQ空间动态",
            "空友爱看推荐"
        )

        private val QQ_FEED_RECOMMENDATION_TITLES = setOf(
            "腾讯新闻",
            "好友动态",
            "QQ空间",
            "QQ空间动态",
            "空友爱看推荐",
            "QQ运动"
        )
    }
}
