package com.example.inboxzero.data.repository

import android.content.Context
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.local.messages.AiMetadata
import com.example.inboxzero.data.local.messages.InteractionState
import com.example.inboxzero.data.local.messages.MessageDao
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.messages.SenderInfo
import com.example.inboxzero.data.local.rawlogs.NotificationRawLogEntity
import com.example.inboxzero.data.local.rawlogs.RawLogDao
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.model.InboxSession
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 消息入库回执凭证：
 * - [rowId]: 新消息自增主键（若命中唯一去重锁被忽略则为 -1L）
 * - [sessionId]: 归属会话唯一键
 * - [isDuplicate]: 是否为系统重复广播通知（true 时下游调度器无需重复调用 AI）
 */
data class InsertedMessageReceipt(
    val rowId: Long,
    val sessionId: String,
    val isDuplicate: Boolean = (rowId == -1L)
)

/**
 * 消息数据仓库：单一事实来源 (Single Source of Truth)
 * 负责热宽表 [MessageEntity]、原始抓包冷表 [NotificationRawLogEntity] 与上层聚合会话 [InboxSession] 的双向协同。
 */
class MessageRepository(
    private val messageDao: MessageDao,
    private val rawLogDao: RawLogDao? = null,
    private val userPreferenceSettings: UserPreferenceSettings? = null,
    private val appContext: Context? = null,
    private val initialSeedGate: Deferred<Unit>? = null
) {
    private val appLabelCache = ConcurrentHashMap<String, String>()

    // ==========================================
    // 1. 写入、冷热分流与多引擎评分回填
    // ==========================================

    /**
     * 接收调度器传递的标准包裹：
     * 1. 生成确定性 sessionId 与幂等指纹 dedupKey，并快照当前实验模式/阈值后写入热宽表 `messages`；
     * 2. 若非重复通知且附带原始抓包文本 [rawDataLog]，旁路写入独立冷表 `notification_raw_logs` 并定期滚动淘汰旧日志。
     */
    suspend fun insertMessage(
        inboxMessage: InboxMessage,
        rawDataLog: String? = null
    ): InsertedMessageReceipt {
        val entity = mapToEntity(inboxMessage)
        val rowId = messageDao.insertMessage(entity)

        if (rowId != -1L && !rawDataLog.isNullOrBlank() && rawLogDao != null) {
            rawLogDao.insertRawLog(
                NotificationRawLogEntity(
                    messageId = rowId,
                    packageName = entity.packageName,
                    postTime = entity.postTime,
                    rawDataLog = rawDataLog
                )
            )
            if (rowId % RAW_LOG_PRUNE_INTERVAL == 0L) {
                val expireBefore = System.currentTimeMillis() - RAW_LOG_RETENTION_MILLIS
                rawLogDao.pruneOldRawLogs(
                    expireBeforeMillis = expireBefore,
                    keepCount = RAW_LOG_MAX_COUNT
                )
            }
        }

        return InsertedMessageReceipt(
            rowId = rowId,
            sessionId = entity.sessionId,
            isDuplicate = (rowId == -1L)
        )
    }

    /**
     * 回填整个会话当前活跃批次的评分、精炼摘要与快捷回复建议：
     * - 现阶段仅需传入 [score]（默认同步记入 [aiScore]）；
     * - 后续接入规则与泊松算法后，可分别传入 [aiScore]、[ruleScore]、[poissonScore] 及融合后的 [score]。
     */
    suspend fun updateSessionAiResult(
        sessionId: String,
        status: Int = 1,
        summary: String?,
        score: Int,
        aiScore: Int? = score,
        ruleScore: Int? = null,
        poissonScore: Int? = null,
        smartReplies: List<String> = emptyList()
    ) {
        val serializedReplies = smartReplies
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(separator = "\n")
            .ifEmpty { null }

        messageDao.updateSessionAiResult(
            sessionId = sessionId,
            status = status,
            summary = summary,
            finalScore = score,
            aiScore = aiScore,
            ruleScore = ruleScore,
            poissonScore = poissonScore,
            smartRepliesRaw = serializedReplies
        )
    }

    suspend fun getRecentSessionMessages(sessionId: String, limit: Int = 10): List<MessageEntity> {
        return messageDao.getRecentSessionMessages(sessionId, limit)
    }

    suspend fun countSessionMessagesSince(sessionId: String, sinceMillis: Long): Int {
        return messageDao.countSessionMessagesSince(sessionId, sinceMillis)
    }

    suspend fun getPendingAiMessages(): List<MessageEntity> {
        return messageDao.getPendingAiMessages()
    }

    // ==========================================
    // 2. 读取操作：实时聚合为前端 InboxSession 流
    // ==========================================

    /**
     * 监听所有未归档消息，按 sessionId 实时折叠聚合成 UI 所需的会话列表
     */
    fun getActiveSessions(): Flow<List<InboxSession>> {
        return messageDao.getAllActiveMessages()
            .onStart { initialSeedGate?.await() }
            .map { entities ->
            entities
                .groupBy { it.sessionId }
                .map { (sessionId, sessionEntitiesDesc) ->
                    // 数据库取出时为 postTime DESC，反转为时间正序供卡片展开态时间轴展示
                    val chronologicalEntities = sessionEntitiesDesc.sortedBy { it.postTime }
                    val latestEntity = chronologicalEntities.last()
                    val unreadEntities = chronologicalEntities.filter { !it.interactionState.isRead }
                    val isSessionRead = unreadEntities.isEmpty()

                    // 若当前最新消息尚在 AI 分析中 (status == 0)，优先沿用该会话上一条已评出的分数作为平滑过渡
                    val effectiveScore = chronologicalEntities
                        .lastOrNull { it.aiMetadata.urgencyScore != null }
                        ?.aiMetadata
                        ?.urgencyScore ?: 50

                    val effectiveAiScore = chronologicalEntities
                        .lastOrNull { it.aiMetadata.aiScore != null }
                        ?.aiMetadata
                        ?.aiScore

                    val effectiveSummary = chronologicalEntities
                        .lastOrNull { !it.aiMetadata.aiSummary.isNullOrBlank() }
                        ?.aiMetadata
                        ?.aiSummary

                    val effectiveSmartReplies = latestEntity.aiMetadata.smartRepliesRaw
                        ?.split("\n")
                        ?.filter { it.isNotBlank() }
                        ?: emptyList()

                    // 只要未读消息中包含任何一条 @我，整张会话卡片即点亮 @ 标记
                    val hasUnreadMention = unreadEntities.any { it.senderInfo.isMentioned }
                    val isUserPromoted = chronologicalEntities.any { it.interactionState.isUserPromoted }

                    InboxSession(
                        sessionId = sessionId,
                        packageName = latestEntity.packageName,
                        appDisplayName = resolveAppDisplayName(latestEntity.packageName),
                        appCategory = AppCategory.fromCode(latestEntity.appCategory),
                        latestPostTime = latestEntity.postTime,
                        messageType = latestEntity.senderInfo.messageType,
                        isMentioned = hasUnreadMention,
                        groupName = latestEntity.senderInfo.groupName,
                        senderName = latestEntity.senderInfo.senderName,
                        senderId = latestEntity.senderInfo.senderId,
                        isAnalyzing = (latestEntity.aiMetadata.aiProcessStatus == 0),
                        urgencyScore = effectiveScore,
                        aiScore = effectiveAiScore,
                        aiSummary = effectiveSummary,
                        unreadCount = unreadEntities.size,
                        isRead = isSessionRead,
                        isUserPromoted = isUserPromoted,
                        messages = chronologicalEntities.map { mapToModel(it) },
                        canInlineReply = (latestEntity.senderInfo.messageType != 3),
                        smartReplies = effectiveSmartReplies
                    )
                }
        }
    }

    fun getAllActiveMessages(): Flow<List<InboxMessage>> {
        return messageDao.getAllActiveMessages().map { entityList ->
            entityList.map { entity -> mapToModel(entity) }
        }
    }

    fun getChatThread(packageName: String, senderName: String, messageType: Int): Flow<List<InboxMessage>> {
        return messageDao.getChatThread(packageName, senderName, messageType).map { entityList ->
            entityList.map { entity -> mapToModel(entity) }
        }
    }

    fun getGlobalUnreadCount(): Flow<Int> {
        return messageDao.getGlobalUnreadCount()
    }

    fun getMessagesSinceFlow(sinceMillis: Long): Flow<List<MessageEntity>> {
        return messageDao.getMessagesSinceFlow(sinceMillis)
    }

    suspend fun getAllMessagesSnapshot(): List<MessageEntity> {
        return messageDao.getAllMessagesSnapshot()
    }

    // ==========================================
    // 3. 冷库按需调阅接口 (供调试专职 Parser 时使用)
    // ==========================================

    suspend fun getRawLogByMessageId(messageId: Long): NotificationRawLogEntity? {
        return rawLogDao?.getRawLogByMessageId(messageId)
    }

    suspend fun getRecentRawLogsByPackage(packageName: String, limit: Int = 50): List<NotificationRawLogEntity> {
        return rawLogDao?.getRecentRawLogsByPackage(packageName, limit) ?: emptyList()
    }

    // ==========================================
    // 4. 会话交互状态快操 (供 ViewModel / UI 调用)
    // ==========================================

    suspend fun markSessionAsRead(sessionId: String) {
        messageDao.markSessionAsRead(sessionId)
    }

    suspend fun archiveSession(sessionId: String) {
        messageDao.archiveSession(sessionId)
    }

    suspend fun archiveSessions(sessionIds: List<String>) {
        if (sessionIds.isNotEmpty()) {
            messageDao.archiveSessions(sessionIds)
        }
    }

    suspend fun markSessionRepliedAndArchived(sessionId: String) {
        messageDao.markSessionRepliedAndArchived(sessionId)
    }

    suspend fun promoteSessionPriority(sessionId: String, promotedScore: Int) {
        messageDao.promoteSessionPriority(sessionId, promotedScore)
    }

    suspend fun markThreadAsRead(packageName: String, senderName: String, messageType: Int) {
        messageDao.markThreadAsRead(packageName, senderName, messageType)
    }

    suspend fun clearAllMessages() {
        // messages 表配置了 ForeignKey.CASCADE，删除主表将自动级联清空 notification_raw_logs 冷表
        messageDao.clearAllMessages()
        rawLogDao?.clearAllRawLogs()
    }

    // ==========================================
    // 5. 会话键、去重指纹、应用名解析与模型映射器
    // ==========================================

    companion object {
        private const val RAW_LOG_PRUNE_INTERVAL = 50L
        private const val RAW_LOG_MAX_COUNT = 1000
        private const val RAW_LOG_RETENTION_MILLIS = 7L * 24 * 60 * 60 * 1000L // 7 天

        /**
         * 生成确定性会话归组键：
         * - 群聊按 [包名 + 群名] 归组，确保群内不同成员发言合并至同一张卡片
         * - 单聊/系统通知按 [包名 + 发件人] 归组
         */
        fun computeSessionId(model: InboxMessage): String {
            return if (model.messageType == 2 && !model.groupName.isNullOrBlank()) {
                "${model.packageName}|group|${model.groupName.trim()}"
            } else {
                val target = model.senderName.trim().ifEmpty { model.title.trim() }.ifEmpty { "unknown" }
                "${model.packageName}|direct|$target"
            }
        }

        /**
         * 生成通知幂等去重指纹：
         * - 模拟测试消息按唯一凭证直通；
         * - 真实系统通知按 [会话键 + 2秒时间桶 + 发言人哈希 + 内容哈希] 生成唯一键，拦截状态栏重发风暴。
         */
        fun computeDedupKey(sessionId: String, model: InboxMessage): String {
            if (model.systemKey.startsWith("sim_") || model.systemKey.startsWith("key_")) {
                return "sim|${model.systemKey}|${model.postTime}"
            }
            val timeBucket = model.postTime / 2000L
            val senderHash = model.senderName.trim().hashCode()
            val contentHash = model.content.trim().hashCode()
            return "$sessionId|$timeBucket|$senderHash|$contentHash"
        }
    }

    private fun resolveAppDisplayName(packageName: String): String {
        appLabelCache[packageName]?.let { return it }

        // 1. 优先通过系统 PackageManager 查询真机已安装应用的真实名称
        val resolvedFromSystem = try {
            val pm = appContext?.packageManager
            if (pm != null) {
                val appInfo = pm.getApplicationInfo(packageName, 0)
                pm.getApplicationLabel(appInfo).toString().takeIf { it.isNotBlank() }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }

        // 2. 模拟器未安装对应 App 时，回退至内置常见应用字典
        val finalLabel = resolvedFromSystem ?: fallbackAppLabel(packageName)
        appLabelCache[packageName] = finalLabel
        return finalLabel
    }

    private fun fallbackAppLabel(packageName: String): String {
        val pkg = packageName.lowercase(Locale.ROOT)
        return when {
            pkg.contains("tencent.mm") || pkg.contains("wechat") -> "微信"
            pkg.contains("mobileqq") || pkg.contains(".qq") -> "QQ"
            pkg.contains("whatsapp") -> "WhatsApp"
            pkg.contains("telegram") -> "Telegram"
            pkg.contains("rimet") || pkg.contains("ding") -> "钉钉"
            pkg.contains("canvas") -> "Canvas"
            pkg.contains("linkedin") -> "LinkedIn"
            pkg.contains("outlook") -> "Outlook"
            pkg.contains("slack") -> "Slack"
            pkg.contains("teams") -> "Teams"
            pkg.contains("feishu") || pkg.contains("lark") -> "飞书"
            pkg.contains("xhs") || pkg.contains("xingin") -> "小红书"
            pkg.contains("instagram") -> "Instagram"
            pkg.contains("tiktok") || pkg.contains("aweme") -> "TikTok"
            pkg.contains("weibo") -> "微博"
            pkg.contains("bili") -> "Bilibili"
            pkg.contains("steam") -> "Steam"
            pkg.contains("jingdong") || pkg.contains(".jd.") -> "京东"
            pkg.contains("taobao") -> "淘宝"
            pkg.contains("android") -> "系统"
            else -> packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }

    private fun mapToEntity(model: InboxMessage): MessageEntity {
        val sessionId = computeSessionId(model)
        val dedupKey = computeDedupKey(sessionId, model)
        val resolvedCategory = if (model.appCategory in 1..4) {
            model.appCategory
        } else {
            AppCategory.fromPackageName(model.packageName).code
        }

        val isAiEnabled = userPreferenceSettings?.isAiEngineEnabled?.value ?: true
        val isBaselineSnapshot = !isAiEnabled
        val thresholdSnapshot = userPreferenceSettings?.getCurrentThresholdScore() ?: 40
        val initialAiStatus = if (isBaselineSnapshot) 2 else 0

        return MessageEntity(
            dedupKey = dedupKey,
            sessionId = sessionId,
            systemKey = model.systemKey,
            packageName = model.packageName,
            appCategory = resolvedCategory,
            postTime = model.postTime,
            title = model.title,
            content = model.content,
            attachmentType = model.attachmentType,
            senderInfo = SenderInfo(
                messageType = model.messageType,
                isMentioned = model.isMentioned,
                groupName = model.groupName,
                senderName = model.senderName,
                senderId = model.senderId
            ),
            aiMetadata = AiMetadata(
                aiProcessStatus = initialAiStatus
            ),
            interactionState = InteractionState(
                isBaselineSnapshot = isBaselineSnapshot,
                thresholdSnapshot = thresholdSnapshot
            )
        )
    }

    private fun mapToModel(entity: MessageEntity): InboxMessage {
        return InboxMessage(
            id = entity.id,
            systemKey = entity.systemKey,
            packageName = entity.packageName,
            appCategory = entity.appCategory,
            postTime = entity.postTime,
            title = entity.title,
            content = entity.content,
            attachmentType = entity.attachmentType,
            messageType = entity.senderInfo.messageType,
            isMentioned = entity.senderInfo.isMentioned,
            groupName = entity.senderInfo.groupName,
            senderName = entity.senderInfo.senderName,
            senderId = entity.senderInfo.senderId
        )
    }
}
