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
 * 钉钉专属通知解析器 (`com.alibaba.android.rimet`)
 *
 * 基于荣耀 MagicOS / 国产 ROM 系统级离线推送 (`pushagent`) 与本地通道 (`dt_msg1`) 真机抓包构建的五层确定性解析引擎：
 * 1. **锁屏/应用锁隐私遮罩还原（议题 5.1）**：
 *    检测 `"敏感数据已隐藏"` 等系统遮罩词，当 `title` 泛化为 `"钉钉"` 而 `tickerText` 仍保留真实来源（如 `"开奖公告"`）时精准还原归属会话；
 * 2. **前导状态标签栈剥离（议题 4.1，“剥状态、留业务”）**：
 *    循环剥离 `[5条]` 未读计数与 `[@所有人]`、`[有人@你]`、`[DING]`、`[紧急]`、`[特关]` 等外层状态壳并映射 `isMentioned`，
 *    严格保留 `[审批]`、`[文件]`、`[图片]`、`[群接龙]` 等业务内容标签；
 * 3. **工作通知 / 审批助手 / 机器人与插件前置分流（议题 3.1 方案 A）**：
 *    - `工作通知:单位名` 按组织聚为 `工作通知 · 单位名` 单卡，标记 `[审批]` 流转合并锚点；
 *    - `OA审批助手`、`企业审批统计已生成` 及泛化标题审批周报统一收口为 `钉钉 · 审批助手`；
 *    - `钉钉运动` 等运营插件直归 `FEED(3)`，拦截其内部 `💔TA说：` 冒号防止误拆为群聊；
 *    - `开奖公告` 等播报号自动剥除 `"开奖公告讯息: "` 冗余复读前缀；
 * 4. **单聊 vs 群聊四层协议语法判定 + 数据库会话拓扑状态机协同（议题 1 & 4.2 & 4.3）**：
 *    识别群文件/群事件无冒号句式、单聊媒体/占位句式、无冒号单聊反证法、首行首冒号跨行安全切分，并输出拓扑标记供入库状态机交叉校验；
 * 5. **全链路办公域锚定（议题 5.2）**：
 *    工作群、同事私聊与 OA 审批统一锚定 `WORK(2)`，杜绝部门群漂移至私人【聊天】Tab。
 */
class DingTalkParser : NotificationParser {

    override fun parse(sbn: StatusBarNotification): ParsedNotification {
        Log.d("InboxZero_Parser", "💼 流量进入 [DingTalkParser] 钉钉专属办公通道")

        val notification = sbn.notification
        val extras = notification.extras
        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
            ?.ifEmpty { extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()?.trim() }
            ?: ""
        val primaryText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: ""
        val rawBody = if (bigText.trim().length > primaryText.trim().length) bigText else primaryText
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
        rawTitle: String,
        rawBody: String,
        tickerText: String?,
        conversationTitle: String? = null,
        isSystemGroup: Boolean = false,
        hasOsSensitiveSignal: Boolean = false,
        shortcutId: String? = null
    ): InboxMessage {
        val normalizedChannel = channelId.trim()
        val isLocalForegroundChannel = normalizedChannel.startsWith("dt_msg", ignoreCase = true)

        val sanitizedRawTitle = stripInvisibleControls(rawTitle).trim()
        val sanitizedRawBody = stripInvisibleControls(rawBody).trim()
        val sanitizedTicker = tickerText?.let { stripInvisibleControls(it).trim() }?.takeIf { it.isNotEmpty() }
        val redactionKind = PrivacyRedactionDetector.detectFromText(
            rawTitle = sanitizedRawTitle,
            rawBody = sanitizedRawBody,
            hasOsSensitiveSignal = hasOsSensitiveSignal
        )

        // =====================================================================
        // Step 1 (议题 5.1): 锁屏 / 应用锁 / Android 15 敏感隐私遮罩检测与 tickerText 真实会话还原
        // =====================================================================
        if (isPrivacyMaskedContent(sanitizedRawBody) || redactionKind != RedactionKind.NONE) {
            val nonGenericTitle = sanitizedRawTitle.takeIf {
                it.isNotEmpty() && !isGenericDingTalkAppTitle(it) &&
                    !isPrivacyMaskedContent(it) && !PrivacyRedactionDetector.isRedactedMessageContent(it)
            }
            val recoveredFromTicker = sanitizedTicker?.takeIf {
                !isGenericDingTalkAppTitle(it) &&
                    !isPrivacyMaskedContent(it) && !PrivacyRedactionDetector.isRedactedMessageContent(it)
            }
            val recoveredSource = nonGenericTitle ?: recoveredFromTicker
            if (recoveredSource != null) {
                val cleanRecovered = stripLeadingStatusAndUnread(recoveredSource).cleanText
                    .replace(TRAILING_GROUP_COUNT_REGEX, "")
                    .trim()
                    .ifEmpty { recoveredSource }
                val isMarketingOrFeed = isMarketingPluginTitle(cleanRecovered)
                val recoveredCategory = if (isMarketingOrFeed || isBroadcastChannelTitle(cleanRecovered)) {
                    AppCategory.FEED.code
                } else {
                    AppCategory.WORK.code
                }
                val marker = if (isMarketingOrFeed) {
                    PrivacyRedactionDetector.PRIVACY_FEED_PUSH_MARKER
                } else {
                    DINGTALK_PRIVACY_MASKED_MARKER
                }
                return InboxMessage(
                    systemKey = systemKey,
                    packageName = packageName,
                    appCategory = recoveredCategory,
                    postTime = postTime,
                    title = cleanRecovered,
                    content = "[锁屏已隐藏详情]",
                    attachmentType = 0,
                    messageType = 3,
                    isMentioned = false,
                    groupName = null,
                    senderName = cleanRecovered,
                    senderId = marker,
                    isLocalResync = isLocalForegroundChannel
                )
            } else {
                val marker = if (redactionKind == RedactionKind.APP_PREVIEW_OR_LOCK_HIDDEN) {
                    PrivacyRedactionDetector.PRIVACY_APP_LOCK_AGGREGATE_MARKER
                } else {
                    PrivacyRedactionDetector.PRIVACY_BLIND_BOX_MARKER
                }
                return InboxMessage(
                    systemKey = systemKey,
                    packageName = packageName,
                    appCategory = AppCategory.WORK.code,
                    postTime = postTime,
                    title = "钉钉 · 隐私通知",
                    content = "[锁屏已隐藏详情]",
                    attachmentType = 0,
                    messageType = 3,
                    isMentioned = false,
                    groupName = null,
                    senderName = "钉钉 · 隐私通知",
                    senderId = marker,
                    isLocalResync = isLocalForegroundChannel
                )
            }
        }

        // =====================================================================
        // Step 2 (议题 4.1): 剥离标题与正文前导状态壳（[N条]、[@所有人]、[DING] 等），保留业务标签
        // =====================================================================
        val titleStripped = stripLeadingStatusAndUnread(sanitizedRawTitle)
        val cleanTitle = titleStripped.cleanText
            .replace(TRAILING_GROUP_COUNT_REGEX, "")
            .trim()
        val bodyStripped = stripLeadingStatusAndUnread(sanitizedRawBody)
        var cleanBody = bodyStripped.cleanText

        val isMentionedByTag = titleStripped.isMentioned || bodyStripped.isMentioned
        val provesGroupByTag = titleStripped.provesGroup || bodyStripped.provesGroup
        val preservedAlertBadge = bodyStripped.preservedAlertBadge ?: titleStripped.preservedAlertBadge

        // =====================================================================
        // Step 3 (议题 3.1 方案 A): 系统信道前置分流 (dt_ding / 工作通知 / 审批助手 / 运营插件 / 播报机器人)
        // =====================================================================

        // 3.0 系统级 DING 强提醒与已读回执专用通道
        // - 前台本地通道 (如真机 #973/#1233 channelId="dt_ding", title="接收人已读")
        // - 离线厂商通道泛化标题下的 DING 消息与确认回执 (如真机 #949/#964/#1050/#1217 id=1569|tag=12, title="钉钉", text="[DING确认]..." / "[DING]...发来DING消息：...")
        val isOfflineGenericDingNotice = (cleanTitle.isEmpty() || isGenericDingTalkAppTitle(cleanTitle)) && (
            preservedAlertBadge == "[DING]" ||
                sanitizedRawBody.startsWith("[DING]") ||
                sanitizedRawBody.startsWith("[DING确认]") ||
                cleanBody.startsWith("[DING确认]")
            )
        if (normalizedChannel.equals("dt_ding", ignoreCase = true) ||
            cleanTitle == "接收人已读" ||
            cleanTitle == "未读提醒" ||
            isOfflineGenericDingNotice
        ) {
            val dingChannelTitle = "钉钉 · DING提醒"
            val isReadOrConfirmReceipt = cleanTitle == "接收人已读" ||
                sanitizedRawBody.startsWith("[DING确认]") ||
                cleanBody.startsWith("[DING确认]")
            val formattedDingBody = if (cleanTitle == "接收人已读" && !cleanBody.startsWith("【接收人已读】")) {
                "【接收人已读】${restoreAlertBadgeIfMissing(cleanBody, preservedAlertBadge)}"
            } else {
                restoreAlertBadgeIfMissing(cleanBody, preservedAlertBadge)
            }
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.WORK.code,
                postTime = postTime,
                title = dingChannelTitle,
                content = formattedDingBody,
                attachmentType = 0,
                messageType = 3,
                isMentioned = !isReadOrConfirmReceipt && (isMentionedByTag || preservedAlertBadge == "[DING]"),
                groupName = null,
                senderName = dingChannelTitle,
                senderId = DINGTALK_SYSTEM_CHANNEL_MARKER,
                isLocalResync = isLocalForegroundChannel
            )
        }

        // 3.1 企业工作通知: "工作通知:浙江省体育彩票管理中心" -> "工作通知 · 浙江省体育彩票管理中心"
        val workNoticeOrg = extractWorkNoticeOrgName(cleanTitle)
        if (workNoticeOrg != null) {
            val displayChannel = if (workNoticeOrg.isNotEmpty()) {
                "工作通知 · $workNoticeOrg"
            } else {
                "钉钉 · 工作通知"
            }
            val finalContent = restoreAlertBadgeIfMissing(cleanBody, preservedAlertBadge)
            val isApprovalFlowItem = finalContent.startsWith("[审批]")
            val marker = if (isApprovalFlowItem) {
                "$DINGTALK_OA_APPROVAL_MARKER|$displayChannel"
            } else {
                DINGTALK_SYSTEM_CHANNEL_MARKER
            }
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.WORK.code,
                postTime = postTime,
                title = displayChannel,
                content = finalContent,
                attachmentType = 0,
                messageType = 3,
                isMentioned = isMentionedByTag,
                groupName = null,
                senderName = displayChannel,
                senderId = marker,
                isLocalResync = isLocalForegroundChannel
            )
        }

        // 3.2 官方审批汇总助手与跨通道审批统计周报 (#288 OA审批助手, #219 钉钉 + 审批统计, #231 企业审批统计已生成)
        if (isApprovalAssistantNotice(cleanTitle, cleanBody)) {
            val assistantChannel = "钉钉 · 审批助手"
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.WORK.code,
                postTime = postTime,
                title = assistantChannel,
                content = restoreAlertBadgeIfMissing(cleanBody, preservedAlertBadge),
                attachmentType = 0,
                messageType = 3,
                isMentioned = isMentionedByTag,
                groupName = null,
                senderName = assistantChannel,
                senderId = DINGTALK_APPROVAL_ASSISTANT_MARKER,
                isLocalResync = isLocalForegroundChannel
            )
        }

        // 3.3 钉钉内置营销与活动插件（如 #97/#304 钉钉运动，含 "💔TA说："，前置拦截防误切群聊！）
        if (isMarketingPluginTitle(cleanTitle)) {
            val channelName = cleanTitle.ifEmpty { "钉钉活动" }
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.FEED.code,
                postTime = postTime,
                title = channelName,
                content = cleanBody,
                attachmentType = 0,
                messageType = 3,
                isMentioned = false,
                groupName = null,
                senderName = channelName,
                senderId = DINGTALK_MARKETING_PLUGIN_MARKER,
                isLocalResync = isLocalForegroundChannel
            )
        }

        // 3.4 钉钉官方办公工具助手（考勤打卡、日程、待办、日志、钉盘、钉邮、视频会议系统提示等）
        if (isWorkUtilityAssistantTitle(cleanTitle)) {
            val highAlert = isMentionedByTag || MEETING_OR_CALL_ALERT_REGEX.containsMatchIn(cleanBody)
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.WORK.code,
                postTime = postTime,
                title = cleanTitle,
                content = restoreAlertBadgeIfMissing(cleanBody, preservedAlertBadge),
                attachmentType = 0,
                messageType = 3,
                isMentioned = highAlert,
                groupName = null,
                senderName = cleanTitle,
                senderId = DINGTALK_SYSTEM_CHANNEL_MARKER,
                isLocalResync = isLocalForegroundChannel
            )
        }

        // 3.5 离线泛化标题 "钉钉"：优先检查是否为音视频呼叫模板（还原真实主叫归入单聊），否则进入系统通知兜底
        if (cleanTitle.isEmpty() || isGenericDingTalkAppTitle(cleanTitle)) {
            val voipCaller = TencentNotificationHelper.matchGenericVoipCallCaller(cleanBody)
            if (voipCaller != null) {
                return InboxMessage(
                    systemKey = systemKey,
                    packageName = packageName,
                    appCategory = AppCategory.WORK.code,
                    postTime = postTime,
                    title = voipCaller,
                    content = restoreAlertBadgeIfMissing(cleanBody, preservedAlertBadge),
                    attachmentType = 2,
                    messageType = 1,
                    isMentioned = true,
                    groupName = null,
                    senderName = voipCaller,
                    senderId = DINGTALK_CONFIRMED_PRIVATE_MARKER,
                    shortcutId = shortcutId,
                    isLocalResync = isLocalForegroundChannel
                )
            }
            val genericName = "钉钉系统通知"
            val highAlert = isMentionedByTag || MEETING_OR_CALL_ALERT_REGEX.containsMatchIn(cleanBody)
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.WORK.code,
                postTime = postTime,
                title = genericName,
                content = restoreAlertBadgeIfMissing(cleanBody, preservedAlertBadge),
                attachmentType = 0,
                messageType = 3,
                isMentioned = highAlert,
                groupName = null,
                senderName = genericName,
                senderId = DINGTALK_GENERIC_SYSTEM_MARKER,
                isLocalResync = isLocalForegroundChannel
            )
        }

        // 3.6 播报类机器人 / 公告服务频道（结构特征：标题与正文前缀同源重复，如 "XX公告" -> "XX公告讯息: ..."）
        val botStrippedBody = stripRedundantBroadcastPrefix(cleanTitle, cleanBody)
        if (botStrippedBody != null || (isBroadcastChannelTitle(cleanTitle) && !provesGroupByTag && !isSystemGroup)) {
            val finalBotBody = botStrippedBody ?: cleanBody
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.WORK.code,
                postTime = postTime,
                title = cleanTitle,
                content = finalBotBody,
                attachmentType = 0,
                messageType = 3,
                isMentioned = isMentionedByTag,
                groupName = null,
                senderName = cleanTitle,
                senderId = DINGTALK_SYSTEM_CHANNEL_MARKER,
                isLocalResync = isLocalForegroundChannel
            )
        }

        // =====================================================================
        // Step 4 (议题 1 & 议题 4.2/4.3): 单聊 vs 群聊四层协议语法判定
        // =====================================================================

        // 4.1 群专属无冒号自然语言动作句式（100% 确定为群聊，如 #291 "许立新在群组里发了一个文件" / #777 "程宇旸在群组里发了一条消息"）
        val groupGenericMsgMatch = GROUP_GENERIC_MSG_ACTION_REGEX.matchEntire(cleanBody)
        if (groupGenericMsgMatch != null) {
            val speaker = groupGenericMsgMatch.groupValues[1].trim()
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.WORK.code,
                postTime = postTime,
                title = cleanTitle,
                content = restoreAlertBadgeIfMissing(cleanBody, preservedAlertBadge),
                attachmentType = 0,
                messageType = 2,
                isMentioned = isMentionedByTag,
                groupName = cleanTitle,
                senderName = speaker.ifEmpty { cleanTitle },
                senderId = DINGTALK_CONFIRMED_GROUP_MARKER,
                shortcutId = shortcutId,
                isLocalResync = isLocalForegroundChannel
            )
        }

        val groupMediaMatch = GROUP_MEDIA_ACTION_REGEX.matchEntire(cleanBody)
        if (groupMediaMatch != null) {
            val speaker = groupMediaMatch.groupValues[1].trim()
            val quantifier = groupMediaMatch.groupValues[2]
            val mediaWord = groupMediaMatch.groupValues[3]
            val attachCode = mapChineseMediaWordToAttachmentType(mediaWord)
            val normalizedActionBody = "[$mediaWord] 在群组里发了${quantifier}$mediaWord"
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.WORK.code,
                postTime = postTime,
                title = cleanTitle,
                content = normalizedActionBody,
                attachmentType = attachCode,
                messageType = 2,
                isMentioned = isMentionedByTag,
                groupName = cleanTitle,
                senderName = speaker.ifEmpty { cleanTitle },
                senderId = DINGTALK_CONFIRMED_GROUP_MARKER,
                shortcutId = shortcutId,
                isLocalResync = isLocalForegroundChannel
            )
        }

        val groupEventMatch = GROUP_EVENT_ACTION_REGEX.matchEntire(cleanBody)
        if (groupEventMatch != null) {
            val speaker = groupEventMatch.groupValues[1].trim()
            val actionDesc = groupEventMatch.groupValues[2].trim()
            val isCallAlert = MEETING_OR_CALL_ALERT_REGEX.containsMatchIn(actionDesc)
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.WORK.code,
                postTime = postTime,
                title = cleanTitle,
                content = actionDesc,
                attachmentType = 0,
                messageType = 2,
                isMentioned = isMentionedByTag || isCallAlert,
                groupName = cleanTitle,
                senderName = speaker.ifEmpty { cleanTitle },
                senderId = DINGTALK_CONFIRMED_GROUP_MARKER,
                shortcutId = shortcutId,
                isLocalResync = isLocalForegroundChannel
            )
        }

        // 群内在线文档与评论动作（如 #1216 "[钉钉文档]技术部2026年12月周报" / #1225 "卞俊华评论了12月18日反馈结果.xls"）
        if (hasExplicitGroupTitleCue(cleanTitle) || isSystemGroup || !conversationTitle.isNullOrBlank() || provesGroupByTag) {
            val commentMatch = GROUP_DOC_COMMENT_ACTION_REGEX.matchEntire(cleanBody)
            if (commentMatch != null) {
                val speaker = commentMatch.groupValues[1].trim()
                return InboxMessage(
                    systemKey = systemKey,
                    packageName = packageName,
                    appCategory = AppCategory.WORK.code,
                    postTime = postTime,
                    title = cleanTitle,
                    content = restoreAlertBadgeIfMissing(cleanBody, preservedAlertBadge),
                    attachmentType = 3,
                    messageType = 2,
                    isMentioned = isMentionedByTag,
                    groupName = cleanTitle,
                    senderName = speaker.ifEmpty { cleanTitle },
                    senderId = DINGTALK_CONFIRMED_GROUP_MARKER,
                    shortcutId = shortcutId,
                    isLocalResync = isLocalForegroundChannel
                )
            }
            if (cleanBody.startsWith("[钉钉文档]") || cleanBody.startsWith("[在线文档]")) {
                return InboxMessage(
                    systemKey = systemKey,
                    packageName = packageName,
                    appCategory = AppCategory.WORK.code,
                    postTime = postTime,
                    title = cleanTitle,
                    content = restoreAlertBadgeIfMissing(cleanBody, preservedAlertBadge),
                    attachmentType = 3,
                    messageType = 2,
                    isMentioned = isMentionedByTag,
                    groupName = cleanTitle,
                    senderName = cleanTitle,
                    senderId = DINGTALK_CONFIRMED_GROUP_MARKER,
                    shortcutId = shortcutId,
                    isLocalResync = isLocalForegroundChannel
                )
            }
        }

        // 4.2 单聊专属无冒号动作与占位句式（100% 确定为真人单聊）
        if (cleanBody == "${cleanTitle}给你发来一条消息" || cleanBody == "${cleanTitle}发来一条消息") {
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.WORK.code,
                postTime = postTime,
                title = cleanTitle,
                content = cleanBody,
                attachmentType = 0,
                messageType = 1,
                isMentioned = isMentionedByTag,
                groupName = null,
                senderName = cleanTitle,
                senderId = DINGTALK_PRIVATE_PLACEHOLDER_MARKER,
                isLocalResync = isLocalForegroundChannel
            )
        }

        val privateMediaPrefix = "${cleanTitle}给你发来"
        if (cleanBody.startsWith(privateMediaPrefix)) {
            val suffix = cleanBody.removePrefix(privateMediaPrefix).trim()
            val privateMediaMatch = PRIVATE_MEDIA_SUFFIX_REGEX.matchEntire(suffix)
            if (privateMediaMatch != null) {
                val quantifier = privateMediaMatch.groupValues[1]
                val mediaWord = privateMediaMatch.groupValues[2]
                val attachCode = mapChineseMediaWordToAttachmentType(mediaWord)
                val normalizedPrivateMedia = "[$mediaWord] 发来${quantifier}$mediaWord"
                return InboxMessage(
                    systemKey = systemKey,
                    packageName = packageName,
                    appCategory = AppCategory.WORK.code,
                    postTime = postTime,
                    title = cleanTitle,
                    content = normalizedPrivateMedia,
                    attachmentType = attachCode,
                    messageType = 1,
                    isMentioned = isMentionedByTag,
                    groupName = null,
                    senderName = cleanTitle,
                    senderId = DINGTALK_CONFIRMED_PRIVATE_MARKER,
                    isLocalResync = isLocalForegroundChannel
                )
            }
        }

        // 单聊多条未读前缀本人复读（如 "[3条]沈希杭：好的" -> 冒号前恒等于 cleanTitle）
        val selfColonHalf = "$cleanTitle:"
        val selfColonFull = "$cleanTitle："
        if (!isSystemGroup && conversationTitle.isNullOrBlank() && !provesGroupByTag &&
            (cleanBody.startsWith(selfColonHalf) || cleanBody.startsWith(selfColonFull))
        ) {
            cleanBody = cleanBody
                .removePrefix(selfColonHalf)
                .removePrefix(selfColonFull)
                .trim()
            val finalPrivateBody = restoreAlertBadgeIfMissing(cleanBody, preservedAlertBadge)
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.WORK.code,
                postTime = postTime,
                title = cleanTitle,
                content = finalPrivateBody,
                attachmentType = detectPureMediaAttachmentType(finalPrivateBody),
                messageType = 1,
                isMentioned = isMentionedByTag || MEETING_OR_CALL_ALERT_REGEX.containsMatchIn(finalPrivateBody),
                groupName = null,
                senderName = cleanTitle,
                senderId = DINGTALK_CONFIRMED_PRIVATE_MARKER,
                isLocalResync = isLocalForegroundChannel
            )
        }

        // 4.3 系统元数据或前导群广播标签直接证真为群聊（如 [@所有人]、MessagingStyle 群会话）
        if (isSystemGroup || !conversationTitle.isNullOrBlank() || provesGroupByTag) {
            val resolvedGroup = conversationTitle
                ?.let { stripLeadingStatusAndUnread(it).cleanText.replace(TRAILING_GROUP_COUNT_REGEX, "").trim() }
                ?.takeIf { it.isNotEmpty() }
                ?: cleanTitle
            val split = splitFirstLineSpeakerAndBody(cleanBody, resolvedGroup)
            val speaker = split?.first ?: resolvedGroup
            val rawGroupContent = split?.second ?: cleanBody
            val finalGroupBody = restoreAlertBadgeIfMissing(rawGroupContent, preservedAlertBadge)
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.WORK.code,
                postTime = postTime,
                title = resolvedGroup,
                content = finalGroupBody,
                attachmentType = detectPureMediaAttachmentType(finalGroupBody),
                messageType = 2,
                isMentioned = isMentionedByTag,
                groupName = resolvedGroup,
                senderName = speaker,
                senderId = DINGTALK_CONFIRMED_GROUP_MARKER,
                isLocalResync = isLocalForegroundChannel
            )
        }

        // 4.4 首行首冒号结构切分 + 群名组织特征词 / 拓扑状态机标记
        val split = splitFirstLineSpeakerAndBody(cleanBody, cleanTitle)
        if (split == null) {
            // 首行无有效发言人冒号 -> 100% 反证为真人单聊（议题 1 第2层）
            val finalPrivateBody = restoreAlertBadgeIfMissing(cleanBody, preservedAlertBadge)
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.WORK.code,
                postTime = postTime,
                title = cleanTitle,
                content = finalPrivateBody,
                attachmentType = detectPureMediaAttachmentType(finalPrivateBody),
                messageType = 1,
                isMentioned = isMentionedByTag || MEETING_OR_CALL_ALERT_REGEX.containsMatchIn(finalPrivateBody),
                groupName = null,
                senderName = cleanTitle,
                senderId = DINGTALK_CONFIRMED_PRIVATE_MARKER,
                isLocalResync = isLocalForegroundChannel
            )
        }

        val speaker = split.first
        val groupBody = restoreAlertBadgeIfMissing(split.second, preservedAlertBadge)
        val groupConfidenceMarker = if (hasExplicitGroupTitleCue(cleanTitle)) {
            DINGTALK_CONFIRMED_GROUP_MARKER
        } else {
            // 标题不含明显组织后缀（如自定义短群名 vs 从未见过的同事首句带冒号），交由 Repository 状态机核查历史单/群拓扑
            "$DINGTALK_CANDIDATE_GROUP_MARKER|$speaker"
        }

        return InboxMessage(
            systemKey = systemKey,
            packageName = packageName,
            appCategory = AppCategory.WORK.code,
            postTime = postTime,
            title = cleanTitle,
            content = groupBody,
            attachmentType = detectPureMediaAttachmentType(groupBody),
            messageType = 2,
            isMentioned = isMentionedByTag,
            groupName = cleanTitle,
            senderName = speaker,
            senderId = groupConfidenceMarker,
            shortcutId = shortcutId,
            isLocalResync = isLocalForegroundChannel
        )
    }

    companion object {
        const val DINGTALK_PACKAGE = "com.alibaba.android.rimet"

        internal const val DINGTALK_CONFIRMED_PRIVATE_MARKER = "DT_PRIVATE_CONFIRMED"
        internal const val DINGTALK_CONFIRMED_GROUP_MARKER = "DT_GROUP_CONFIRMED"
        internal const val DINGTALK_CANDIDATE_GROUP_MARKER = "DT_GROUP_CANDIDATE"
        internal const val DINGTALK_PRIVATE_PLACEHOLDER_MARKER = "DT_PRIVATE_PLACEHOLDER"
        internal const val DINGTALK_OA_APPROVAL_MARKER = "DT_OA_APPROVAL"
        internal const val DINGTALK_APPROVAL_ASSISTANT_MARKER = "DT_APPROVAL_ASSISTANT"
        internal const val DINGTALK_GENERIC_SYSTEM_MARKER = "DT_GENERIC_SYSTEM"
        internal const val DINGTALK_SYSTEM_CHANNEL_MARKER = "DT_SYSTEM_CHANNEL"
        internal const val DINGTALK_MARKETING_PLUGIN_MARKER = "DT_MARKETING_PLUGIN"
        internal const val DINGTALK_PRIVACY_MASKED_MARKER = "DT_PRIVACY_MASKED"

        fun isDingTalkPackage(packageName: String): Boolean {
            val pkg = packageName.lowercase(Locale.ROOT).trim()
            return pkg == DINGTALK_PACKAGE || pkg.startsWith("com.alibaba.android.rimet.")
        }

        private data class StatusStripResult(
            val cleanText: String,
            val isMentioned: Boolean,
            val provesGroup: Boolean,
            val preservedAlertBadge: String?
        )

        private val INVISIBLE_CONTROL_REGEX = Regex("""[\u200B-\u200F\u202A-\u202E\u2066-\u2069\uFEFF]""")

        // 剥离标题末尾可能的群人数或未读数尾巴（如 "(3条新消息)"），不误伤 "研发一组(杭州)"
        private val TRAILING_GROUP_COUNT_REGEX = Regex(
            """(?:\s*[（\(]\d+\+?\s*条(?:以上)?(?:新|未读)?(?:消息|通知)?[）\)]|\s*\[\d+\+?\s*条(?:以上)?(?:新|未读)?(?:消息|通知)?\])+$"""
        )

        private val LEADING_UNREAD_COUNT_REGEX = Regex(
            """^\[\d+\+?\s*条(?:以上)?(?:新|未读)?(?:消息|通知)?\]\s*"""
        )

        private val LEADING_DIRECT_AT_OR_DING_REGEX = Regex(
            """^\[(有人@你|有人@我|@我|DING|ding|紧急|特关|特别关注)\]\s*"""
        )

        private val LEADING_GROUP_MASS_TAG_REGEX = Regex(
            """^\[(@所有人|@全体成员|有全体消息|群公告)\]\s*"""
        )

        private val LEADING_TRANSIENT_TAG_REGEX = Regex(
            """^\[(?:草稿|弱提醒|精选)\]\s*"""
        )

        private val PRIVACY_MASK_TEXTS = setOf(
            "敏感数据已隐藏",
            "已隐藏敏感通知内容",
            "内容已隐藏",
            "锁屏隐藏通知内容"
        )

        private val MARKETING_PLUGIN_TITLES = setOf(
            "钉钉运动",
            "钉钉福利社",
            "钉钉社区",
            "钉钉圈子",
            "钉钉企典",
            "福利社",
            "精选活动"
        )

        private val WORK_UTILITY_ASSISTANT_TITLES = setOf(
            "考勤打卡",
            "智能考勤",
            "日志助手",
            "钉钉日志",
            "日程",
            "钉钉日程",
            "待办",
            "钉钉待办",
            "钉盘",
            "云盘",
            "钉邮",
            "邮箱助手",
            "智能人事",
            "钉钉会议",
            "视频会议",
            "语音通话",
            "群直播",
            "小秘书",
            "钉钉小秘书",
            "安全中心"
        )

        private val NON_SPEAKER_FIELD_LABELS = setOf(
            "验证码", "动态码", "校验码", "取件码",
            "会议时间", "开始时间", "结束时间", "截止时间", "打卡时间", "申请时间", "审批时间",
            "会议地点", "会议室", "会议号", "会议密码", "会议链接", "会议主题",
            "时间", "地点", "地址", "房间", "位置", "楼层",
            "账号", "密码", "链接", "网址", "附件", "备注", "原因", "事由", "说明", "提示", "注意", "通知", "主题", "标题", "结果", "状态",
            "http", "https", "dingtalk"
        )

        // 仅将长度 >= 3 且明确以通用组织群组词尾结尾的标题标为免查库确凿群组；
        // 其余标题（含可能带“会/科/室”单字的同事人名如“王会”或随意短标题如“周末球局”）一律输出 DT_GROUP_CANDIDATE，交由数据库单聊历史状态机兜底核验。
        private val UNAMBIGUOUS_GROUP_TITLE_REGEX = Regex(
            """^.{2,}(?:群|组|部|中心|团队|委员会|专班|办公室|讨论区|工作坊|项目部|指挥部)$"""
        )

        private val GROUP_GENERIC_MSG_ACTION_REGEX = Regex(
            """^([^:：\n]{1,24}?)在群(?:组|聊)?(?:里|中)(?:发了(?:一条|多条|\d+条)(?:消息|新消息)|@了你)\s*$"""
        )

        private val GROUP_DOC_COMMENT_ACTION_REGEX = Regex(
            """^([^:：\n]{1,20}?)(?:评论了|更新了|编辑了|创建了)(.{2,60})$"""
        )

        private val GROUP_MEDIA_ACTION_REGEX = Regex(
            """^([^:：\n]{1,20}?)在群(?:组|聊)?里发了(一个|一张|一段|一封)(文件|图片|视频|语音|红包)\s*$"""
        )

        private val GROUP_EVENT_ACTION_REGEX = Regex(
            """^([^:：\n]{1,20}?)((?:撤回了一条消息|发起了群接龙|发起了群投票|发起了群直播|发起了视频会议|开启了视频会议).*)$"""
        )

        private val PRIVATE_MEDIA_SUFFIX_REGEX = Regex(
            """^(一个|一张|一段|一封)(视频|图片|语音|文件|红包)\s*$"""
        )

        private val MEETING_OR_CALL_ALERT_REGEX = Regex(
            """(邀请你(?:加入|参与)?(?:视频会议|语音通话|语音会议)|视频会议正在进行|向你发起(?:语音|视频)通话)"""
        )

        private val APPROVAL_FLOW_COUNT_SUFFIX_REGEX = Regex(
            """\s*\(×(\d+)次流转更新\)\s*$"""
        )

        internal fun normalizeBaseApprovalContent(content: String): String {
            return content.trim().replace(APPROVAL_FLOW_COUNT_SUFFIX_REGEX, "").trim()
        }

        internal fun extractApprovalFlowCount(content: String): Int {
            val match = APPROVAL_FLOW_COUNT_SUFFIX_REGEX.find(content.trim()) ?: return 1
            return match.groupValues[1].toIntOrNull()?.coerceAtLeast(1) ?: 1
        }

        internal fun formatApprovalFlowUpdatedContent(baseContent: String, nextCount: Int): String {
            val cleanBase = normalizeBaseApprovalContent(baseContent)
            return if (nextCount <= 1) cleanBase else "$cleanBase (×${nextCount}次流转更新)"
        }

        private fun stripInvisibleControls(text: String): String {
            return text.replace(INVISIBLE_CONTROL_REGEX, "")
        }

        private fun isPrivacyMaskedContent(text: String): Boolean {
            return text.trim() in PRIVACY_MASK_TEXTS
        }

        private fun isGenericDingTalkAppTitle(title: String): Boolean {
            val normalized = title.trim().lowercase(Locale.ROOT)
            return normalized == "钉钉" || normalized == "dingtalk"
        }

        private fun extractWorkNoticeOrgName(cleanTitle: String): String? {
            if (cleanTitle == "工作通知") return ""
            if (cleanTitle.startsWith("工作通知:") || cleanTitle.startsWith("工作通知：")) {
                return cleanTitle.substring(5).trim()
            }
            return null
        }

        private fun isApprovalAssistantNotice(cleanTitle: String, cleanBody: String): Boolean {
            if (cleanTitle == "OA审批助手" || cleanTitle == "审批助手" || cleanTitle.startsWith("企业审批统计")) {
                return true
            }
            if (isGenericDingTalkAppTitle(cleanTitle) &&
                (cleanBody.contains("审批统计已生成") || cleanBody.contains("待处理审批单"))
            ) {
                return true
            }
            return false
        }

        private fun isMarketingPluginTitle(cleanTitle: String): Boolean {
            return cleanTitle in MARKETING_PLUGIN_TITLES
        }

        private fun isWorkUtilityAssistantTitle(cleanTitle: String): Boolean {
            return cleanTitle in WORK_UTILITY_ASSISTANT_TITLES
        }

        private fun isBroadcastChannelTitle(cleanTitle: String): Boolean {
            if (cleanTitle.length < 3) return false
            if (cleanTitle.endsWith("群") || cleanTitle.endsWith("组") || cleanTitle.endsWith("部")) return false
            return cleanTitle.endsWith("公告") ||
                cleanTitle.endsWith("播报") ||
                cleanTitle.endsWith("快讯") ||
                cleanTitle.endsWith("日报") ||
                cleanTitle.endsWith("周报") ||
                cleanTitle.endsWith("助手") ||
                cleanTitle.endsWith("机器人")
        }

        /**
         * 剥除播报号正文中与标题同源的冗余前缀：
         * 如 `title = "开奖公告"`, `body = "开奖公告讯息: 【浙江体彩】..."` -> `"【浙江体彩】..."`
         */
        private fun stripRedundantBroadcastPrefix(cleanTitle: String, cleanBody: String): String? {
            if (cleanTitle.isEmpty()) return null
            val escaped = Regex.escape(cleanTitle)
            val prefixRegex = Regex("""^$escaped(?:讯息|消息|通知|提醒|播报|助手|机器人)\s*[:：]\s*(.+)$""", RegexOption.DOT_MATCHES_ALL)
            val match = prefixRegex.matchEntire(cleanBody) ?: return null
            return match.groupValues[1].trim()
        }

        private fun stripLeadingStatusAndUnread(raw: String): StatusStripResult {
            var remaining = raw.trimStart()
            var isMentioned = false
            var provesGroup = false
            var alertBadge: String? = null

            while (remaining.startsWith("[")) {
                val unreadMatch = LEADING_UNREAD_COUNT_REGEX.find(remaining)
                if (unreadMatch != null) {
                    remaining = remaining.substring(unreadMatch.range.last + 1).trimStart()
                    continue
                }

                val directAtMatch = LEADING_DIRECT_AT_OR_DING_REGEX.find(remaining)
                if (directAtMatch != null) {
                    isMentioned = true
                    val tagWord = directAtMatch.groupValues[1].uppercase(Locale.ROOT)
                    if (tagWord == "DING" || tagWord == "紧急") {
                        alertBadge = "[$tagWord]"
                    }
                    remaining = remaining.substring(directAtMatch.range.last + 1).trimStart()
                    continue
                }

                val massMatch = LEADING_GROUP_MASS_TAG_REGEX.find(remaining)
                if (massMatch != null) {
                    // 群发广播标签（[@所有人] / [全体成员] / [全员] / [群公告]）仅证明群聊并保留正文群发标记，
                    // 不置位个人 isMentioned，避免看板误亮个人专属 @ 红标（与 WeChatParser 严格对齐）。
                    provesGroup = true
                    val rawTag = massMatch.groupValues[1]
                    if (alertBadge == null) {
                        alertBadge = if (rawTag == "群公告") "[群公告]" else "[@所有人]"
                    }
                    remaining = remaining.substring(massMatch.range.last + 1).trimStart()
                    continue
                }

                val transientMatch = LEADING_TRANSIENT_TAG_REGEX.find(remaining)
                if (transientMatch != null) {
                    remaining = remaining.substring(transientMatch.range.last + 1).trimStart()
                    continue
                }

                break
            }

            return StatusStripResult(
                cleanText = remaining.trim(),
                isMentioned = isMentioned,
                provesGroup = provesGroup,
                preservedAlertBadge = alertBadge
            )
        }

        private fun restoreAlertBadgeIfMissing(content: String, badge: String?): String {
            if (badge.isNullOrEmpty() || content.isEmpty()) return content
            val bareWord = badge.removeSurrounding("[", "]")
            if (content.contains(bareWord, ignoreCase = true)) return content
            return "$badge $content"
        }

        /**
         * 仅在第一行的第 1 个冒号（半角 `:` 或全角 `：`）处安全切分 `发言人` 与 `多行正文`：
         * - 完整保留第 2 行起的所有换行排版及正文内的后续冒号（如 `#149 执行总监有调整：[图片]`、`#290` 多段通知）；
         * - 严格拦截 `[审批]`、`[图片]` 等方括号业务标签开头及常见表单键值字段名（`会议地点`、`时间`、`密码` 等）。
         */
        internal fun splitFirstLineSpeakerAndBody(body: String, cleanTitle: String): Pair<String, String>? {
            if (body.isBlank() || body.startsWith("[")) return null

            val firstNewlineIdx = body.indexOf('\n')
            val firstLine = if (firstNewlineIdx >= 0) body.substring(0, firstNewlineIdx) else body

            val halfIdx = firstLine.indexOf(':')
            val fullIdx = firstLine.indexOf('：')
            val colonIdx = when {
                halfIdx >= 0 && fullIdx >= 0 -> minOf(halfIdx, fullIdx)
                halfIdx >= 0 -> halfIdx
                fullIdx >= 0 -> fullIdx
                else -> return null
            }

            if (colonIdx !in 1..20) return null

            // 防御 URL (http://) 与时间点 (14:30)
            if (firstLine[colonIdx] == ':') {
                val afterChar = firstLine.getOrNull(colonIdx + 1)
                if (afterChar == '/') return null
                val beforeChar = firstLine[colonIdx - 1]
                if (beforeChar.isDigit() && afterChar != null && afterChar.isDigit()) return null
            }

            val speaker = firstLine.substring(0, colonIdx).trim()
            if (speaker.isEmpty() || speaker == cleanTitle) return null
            if (speaker.contains("http", ignoreCase = true) || speaker.contains("www.", ignoreCase = true)) {
                return null
            }
            if (speaker.lowercase(Locale.ROOT) in NON_SPEAKER_FIELD_LABELS) {
                return null
            }
            // 数字编号列表（如 "1: xxx"）不视为发言人
            if (speaker.all { it.isDigit() || it == '.' }) return null

            val restContent = body.substring(colonIdx + 1).trim()
            if (restContent.isEmpty()) return null

            return speaker to restContent
        }

        internal fun hasExplicitGroupTitleCue(cleanTitle: String): Boolean {
            return cleanTitle.length >= 3 && UNAMBIGUOUS_GROUP_TITLE_REGEX.matches(cleanTitle)
        }

        private fun mapChineseMediaWordToAttachmentType(word: String): Int = when (word) {
            "图片" -> 1
            "语音" -> 2
            "文件" -> 3
            "视频" -> 4
            "表情" -> 5
            "红包" -> 6
            else -> 0
        }

        /**
         * 仅当整条正文为纯媒体占位符时返回非 0 附件码；图文混排（如 `#120 大乐透...[图片]`）保持 0 防止卡片摘要重复拼接前缀
         */
        private fun detectPureMediaAttachmentType(content: String): Int {
            return when (content.trim()) {
                "[图片]", "[闪照]" -> 1
                "[语音]" -> 2
                "[文件]" -> 3
                "[视频]" -> 4
                "[动画表情]", "[表情]" -> 5
                "[红包]", "[钉钉红包]" -> 6
                "[名片]", "[位置]", "[群接龙]", "[日程]", "[投票]" -> 7
                else -> 0
            }
        }
    }
}
