package com.example.inboxzero.data.repository

import android.content.Context
import com.example.inboxzero.core.ai.config.InstantCardConstants
import com.example.inboxzero.core.ai.rules.InstantNotificationDetector
import com.example.inboxzero.core.notificationlistening.parser.PrivacyRedactionDetector
import com.example.inboxzero.core.notificationlistening.parser.implementations.DingTalkParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.EmailParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.SmsParser
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.local.messages.AiMetadata
import com.example.inboxzero.data.local.messages.ArchiveMethodCode
import com.example.inboxzero.data.local.messages.InteractionState
import com.example.inboxzero.data.local.messages.MessageDao
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.messages.SenderInfo
import com.example.inboxzero.data.local.rawlogs.NotificationRawLogEntity
import com.example.inboxzero.data.local.rawlogs.RawLogDao
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.FeedbackRatingTier
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.data.model.UserFeedbackState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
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
    val isDuplicate: Boolean = (rowId == -1L),
    val isInPlaceRefresh: Boolean = false,
    val targetMessageId: Long? = rowId.takeIf { it > 0L }
)

/**
 * 看板双轨快照视图：
 * 严格实现“所有待分析新消息归入顶部待处理折叠块，已分析老消息位置与样式保持稳定不变”的注意力保护机制。
 */
data class ActiveInboxSnapshot(
    /** 已完成评分的会话列表（老消息位置与样式纹丝不动，直至新消息分析完毕后合并更新） */
    val evaluatedSessions: List<InboxSession> = emptyList(),
    /** 尚未完成 AI 分析的新消息会话列表（收纳进顶部进度条折叠块） */
    val pendingSessions: List<InboxSession> = emptyList(),
    /** 尚未完成 AI 分析的新消息原始总条数（对应 "X messages to be processed"） */
    val pendingMessageCount: Int = 0,
    /** 全量合并视图（供 Baseline 对照组模式按纯时间倒序展示） */
    val allChronologicalSessions: List<InboxSession> = emptyList()
)

/**
 * 消息数据仓库：单一事实来源 (Single Source of Truth)
 * 负责热宽表 [MessageEntity]、原始抓包冷表 [NotificationRawLogEntity] 与上层聚合会话 [InboxSession] 的双向协同。
 */
class MessageRepository(
    private val messageDao: MessageDao,
    private val rawLogDao: RawLogDao? = null,
    private val userPreferenceSettings: UserPreferenceSettings? = null,
    private val appContext: Context? = null
) {
    private val appLabelCache = ConcurrentHashMap<String, String>()

    /**
     * 新待分析消息落盘事件钩子（由 Application 层绑定至 AiAnalysisCoordinator，保持 data 层无反向依赖）
     */
    @Volatile
    var onPendingMessageInserted: ((sessionId: String, message: InboxMessage) -> Unit)? = null

    /**
     * 当用户撤销手动滑块反馈或点击确认准确后，触发协调器基于当前生效黑白名单复核该会话总分
     */
    @Volatile
    var onSessionRuleRefreshRequested: ((sessionId: String) -> Unit)? = null

    // ==========================================
    // 1. 写入、冷热分流与多引擎评分回填
    // ==========================================

    suspend fun insertMessage(
        inboxMessage: InboxMessage,
        rawDataLog: String? = null,
        suppressImmediateAiTrigger: Boolean = false
    ): InsertedMessageReceipt {
        // 拦截 QQ邮箱等客户端打开 App 时对存量未读邮件执行的「本地换壳重刷」(local = 1 / NO_SOUND_VIBRATE)
        if (inboxMessage.isLocalResync) {
            val sinceMillis = (inboxMessage.postTime - LOCAL_RESYNC_DEDUP_WINDOW_MILLIS).coerceAtLeast(0L)
            val alreadyCapturedSessionId = messageDao.findRecentMatchingEmailSessionId(
                packageName = inboxMessage.packageName,
                senderName = inboxMessage.senderName.trim(),
                groupName = inboxMessage.groupName?.trim().orEmpty(),
                content = inboxMessage.content,
                sinceMillis = sinceMillis
            )
            if (!alreadyCapturedSessionId.isNullOrBlank()) {
                return InsertedMessageReceipt(
                    rowId = -1L,
                    sessionId = alreadyCapturedSessionId,
                    isDuplicate = true
                )
            }
        }

        // 1. 议题 1 第4层：钉钉候选群聊与历史确凿单聊拓扑交叉核验（防曾发过普通单聊的同事后续发带冒号文本被误拆为群）
        val topologyResolvedMessage = reconcileDingTalkTopologyWithHistory(inboxMessage)

        // 1b. Android 15+ 隐私隐藏通知确定性历史会话归并（唯一 sbn.key 单会话溯源 + tickerText 存活会话还原，防 QQ 共享槽位误合）
        val privacyReboundMessage = rebindPrivacyRedactedMessageToHistoricalSession(topologyResolvedMessage)

        // 2. 议题 2.3：钉钉系统通知冷启动打开 App 换标题重刷吸收（如离线 title="钉钉" -> 本地 dt_msg1 title="企业审批统计已生成"）
        val dingTalkResyncReceipt = absorbDingTalkColdStartSystemResyncIfApplicable(privacyReboundMessage)
        if (dingTalkResyncReceipt != null) {
            return dingTalkResyncReceipt
        }

        val resolvedSessionId = resolveSessionIdOnInsert(privacyReboundMessage)
        val deduplicatedMessage = deduplicateEmailTurnsOnInsert(privacyReboundMessage, resolvedSessionId)

        // 3. 议题 2.4 (选项 A)：钉钉同一未归档工作通知卡片内，相同 [审批] 跨小时流转原地更新时间并递增次数
        val mergedApprovalReceipt = mergeDingTalkRepeatedApprovalInPlaceIfApplicable(
            model = deduplicatedMessage,
            resolvedSessionId = resolvedSessionId
        )
        if (mergedApprovalReceipt != null) {
            if (mergedApprovalReceipt.isInPlaceRefresh) {
                persistRawColdLogIfPresent(
                    messageId = mergedApprovalReceipt.targetMessageId,
                    packageName = deduplicatedMessage.packageName,
                    postTime = deduplicatedMessage.postTime,
                    rawDataLog = rawDataLog
                )
            }
            return mergedApprovalReceipt
        }

        // 3b. 模块 1.5：单向系统/服务/动态通知在【同一未归档会话】内跨时段重发一字不差的相同提醒（如重复极端天气预警、双通道同文资讯），原地刷新时间免堆叠
        val refreshedOneWayReceipt = refreshRepeatedOneWayNoticeInPlaceIfApplicable(
            model = deduplicatedMessage,
            resolvedSessionId = resolvedSessionId
        )
        if (refreshedOneWayReceipt != null) {
            if (refreshedOneWayReceipt.isInPlaceRefresh) {
                persistRawColdLogIfPresent(
                    messageId = refreshedOneWayReceipt.targetMessageId,
                    packageName = deduplicatedMessage.packageName,
                    postTime = deduplicatedMessage.postTime,
                    rawDataLog = rawDataLog
                )
            }
            return refreshedOneWayReceipt
        }

        // 4. 议题 2.2：钉钉单聊同秒“XXX给你发来一条消息”废话占位符与紧随卡片双向吸收
        val droppedPlaceholderReceipt = reconcileDingTalkPrivatePlaceholder(
            model = deduplicatedMessage,
            resolvedSessionId = resolvedSessionId
        )
        if (droppedPlaceholderReceipt != null) {
            return droppedPlaceholderReceipt
        }

        // 4b. Android 15+ 解锁后同 systemKey 明文补发原地替换：若 15 分钟内同槽位曾落盘未读脱敏占位行，结转已扫视时长后清理临时占位行由明文接管
        val carriedRedactedDwellMs = supersedeUnreadRedactedPlaceholderOnSameSystemKey(deduplicatedMessage)

        // 5. 议题 2.1：跨通道同会话同内容重复广播幂等防重（普通推送 15s；系统短信横幅+免打扰双通道重刷扩展至 60s）
        if (!isSimulatedSystemKey(deduplicatedMessage.systemKey)) {
            val windowMs = if (SmsParser.isSmsPackage(deduplicatedMessage.packageName)) {
                SMS_DUAL_CHANNEL_DEDUP_WINDOW_MILLIS
            } else {
                GATEWAY_DUPLICATE_WINDOW_MILLIS
            }
            val recentDupId = messageDao.findRecentIdenticalMessageId(
                sessionId = resolvedSessionId,
                senderName = deduplicatedMessage.senderName.trim(),
                content = deduplicatedMessage.content,
                postTime = deduplicatedMessage.postTime,
                windowMillis = windowMs
            )
            if (recentDupId != null) {
                return InsertedMessageReceipt(
                    rowId = -1L,
                    sessionId = resolvedSessionId,
                    isDuplicate = true
                )
            }
        }

        val rawEntity = mapToEntity(deduplicatedMessage, resolvedSessionIdOverride = resolvedSessionId)
        val entity = if (carriedRedactedDwellMs > 0L) {
            rawEntity.copy(
                interactionState = rawEntity.interactionState.copy(
                    viewDurationMs = carriedRedactedDwellMs
                )
            )
        } else {
            rawEntity
        }
        val rowId = messageDao.insertMessage(entity)

        if (rowId != -1L && !rawDataLog.isNullOrBlank() && rawLogDao != null) {
            persistRawColdLogIfPresent(
                messageId = rowId,
                packageName = entity.packageName,
                postTime = entity.postTime,
                rawDataLog = rawDataLog
            )
        }

        if (rowId != -1L && entity.aiMetadata.aiProcessStatus == 0 && !suppressImmediateAiTrigger) {
            onPendingMessageInserted?.invoke(
                entity.sessionId,
                deduplicatedMessage.copy(id = rowId, appCategory = entity.appCategory)
            )
        }

        return InsertedMessageReceipt(
            rowId = rowId,
            sessionId = entity.sessionId,
            isDuplicate = (rowId == -1L)
        )
    }

    suspend fun updateSessionAiResult(
        sessionId: String,
        status: Int = 1,
        summary: String?,
        score: Int,
        aiScore: Int? = score,
        spamConfidence: Float? = null,
        ruleScore: Int? = null,
        poissonScore: Int? = null,
        smartReplies: List<String> = emptyList(),
        isTimeSensitive: Boolean = false,
        expireAt: Long? = null,
        isExpiredDemoted: Boolean = false,
        extractedCode: String? = null,
        resolvedCategoryCode: Int? = null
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
            spamConfidence = spamConfidence,
            ruleScore = ruleScore,
            poissonScore = poissonScore,
            smartRepliesRaw = serializedReplies,
            isTimeSensitive = isTimeSensitive,
            expireAt = expireAt,
            isExpiredDemoted = isExpiredDemoted,
            extractedCode = extractedCode,
            resolvedCategoryCode = resolvedCategoryCode
        )
        if (resolvedCategoryCode != null) {
            messageDao.syncActiveSessionCategory(
                sessionId = sessionId,
                categoryCode = resolvedCategoryCode
            )
        }
    }

    suspend fun syncActiveSessionCategory(
        sessionId: String,
        categoryCode: Int
    ) {
        messageDao.syncActiveSessionCategory(
            sessionId = sessionId,
            categoryCode = categoryCode
        )
    }

    suspend fun demoteExpiredTimeSensitiveMessages(
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        return messageDao.demoteExpiredTimeSensitiveMessages(
            nowMillis = nowMillis,
            demotedScore = InstantCardConstants.EXPIRED_DEMOTED_SCORE
        )
    }

    suspend fun evaluatePendingPrivacyRedactedSession(
        sessionId: String,
        finalScore: Int,
        ruleScore: Int,
        resolvedCategoryCode: Int? = null
    ) {
        messageDao.evaluatePendingPrivacyRedactedMessages(
            sessionId = sessionId,
            finalScore = finalScore,
            ruleScore = ruleScore,
            resolvedCategoryCode = resolvedCategoryCode
        )
    }

    suspend fun findLatestHistoricalCleartextScore(sessionId: String): Int? {
        return messageDao.findLatestMessagesForSessionAnyState(sessionId = sessionId, limit = 15)
            .firstOrNull { !PrivacyRedactionDetector.isRedactedEntity(it) && it.aiMetadata.urgencyScore != null }
            ?.aiMetadata
            ?.urgencyScore
    }

    /**
     * 第 3 类纯未知隐私盲盒满 3 分钟未读后，从高优区间置顶 (`78`) 自动退火降级至低优区间置顶 (`24`)
     */
    suspend fun demoteExpiredPrivacyBlindBoxes(
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        val activeEntities = messageDao.getAllActiveMessagesSnapshot()
        if (activeEntities.isEmpty()) return 0

        var demotedSessions = 0
        for ((sessionId, sessionEntities) in activeEntities.groupBy { it.sessionId }) {
            if (!isPureCategory3BlindBoxEntities(sessionEntities)) continue
            val latest = sessionEntities.maxByOrNull { it.postTime } ?: continue
            val isAllRead = sessionEntities.all { it.interactionState.isRead }
            val isExpired = (nowMillis - latest.postTime) >= PrivacyRedactionDetector.BLIND_BOX_HIGH_TIER_TTL_MILLIS
            val currentScore = latest.aiMetadata.urgencyScore ?: PrivacyRedactionDetector.BLIND_BOX_INITIAL_HIGH_SCORE
            if ((isExpired || isAllRead) && currentScore > PrivacyRedactionDetector.BLIND_BOX_DECAYED_LOW_SCORE) {
                val updated = messageDao.demotePrivacyBlindBoxScore(
                    sessionId = sessionId,
                    lowScore = PrivacyRedactionDetector.BLIND_BOX_DECAYED_LOW_SCORE
                )
                if (updated > 0) {
                    demotedSessions++
                }
            }
        }
        return demotedSessions
    }

    /**
     * 当用户在系统横幅或原应用内读完/划掉通知触发 `onNotificationRemoved(sbn)` 时：
     * 若命中纯未知隐私盲盒空壳卡（0 明文记录），自动将其标为已读并降级至低优分 (`24`) 解除高优置顶（绝不删除或归档）。
     */
    suspend fun markPurePrivacyBlindBoxReadOnSystemDismiss(
        packageName: String,
        systemKey: String
    ) {
        if (systemKey.isBlank() || isSimulatedSystemKey(systemKey)) return
        val matchedRows = messageDao.findRecentMessagesBySystemKey(
            packageName = packageName,
            systemKey = systemKey,
            limit = 8
        ).filter { !it.interactionState.isArchived }
        if (matchedRows.isEmpty()) return

        for (sessionId in matchedRows.map { it.sessionId }.distinct()) {
            val activeSessionRows = messageDao.getRecentSessionMessages(sessionId = sessionId, limit = 20)
            if (isPureCategory3BlindBoxEntities(activeSessionRows)) {
                messageDao.markSessionAsRead(sessionId)
                messageDao.demotePrivacyBlindBoxScore(
                    sessionId = sessionId,
                    lowScore = PrivacyRedactionDetector.BLIND_BOX_DECAYED_LOW_SCORE
                )
            }
        }
    }

    suspend fun getRecentSessionMessages(sessionId: String, limit: Int = 10): List<MessageEntity> {
        return messageDao.getRecentSessionMessages(sessionId, limit)
    }

    suspend fun getRecentArchivedSessionContext(
        sessionId: String,
        sinceMillis: Long,
        beforeOrAtMillis: Long,
        limit: Int
    ): List<MessageEntity> {
        if (limit <= 0) return emptyList()
        return messageDao.getRecentArchivedSessionContext(
            sessionId = sessionId,
            sinceMillis = sinceMillis,
            beforeOrAtMillis = beforeOrAtMillis,
            limit = limit
        )
    }

    suspend fun enqueueAllUnscoredActiveMessagesForAi(): Int {
        return messageDao.enqueueAllUnscoredActiveMessagesForAi()
    }

    suspend fun countSessionMessagesSince(sessionId: String, sinceMillis: Long): Int {
        return messageDao.countSessionMessagesSince(sessionId, sinceMillis)
    }

    suspend fun getPendingAiMessages(): List<MessageEntity> {
        return messageDao.getPendingAiMessages()
    }

    suspend fun getAllActiveMessagesSnapshot(): List<MessageEntity> {
        return messageDao.getAllActiveMessagesSnapshot()
    }

    suspend fun getRecentDegradedActiveSessionIds(
        sinceMillis: Long,
        limit: Int = 25
    ): List<String> {
        return messageDao.getRecentDegradedActiveSessionIds(
            sinceMillis = sinceMillis,
            limit = limit
        )
    }

    suspend fun shortCircuitPendingSessionByRule(
        sessionId: String,
        score: Int,
        poissonScore: Int? = null
    ) {
        messageDao.shortCircuitPendingSessionByRule(
            sessionId = sessionId,
            score = score,
            poissonScore = poissonScore
        )
    }

    suspend fun updateActiveSessionRescoredResult(
        sessionId: String,
        status: Int,
        finalScore: Int,
        ruleScore: Int
    ) {
        messageDao.updateActiveSessionRescoredResult(
            sessionId = sessionId,
            status = status,
            finalScore = finalScore,
            ruleScore = ruleScore
        )
    }

    // ==========================================
    // 2. 读取操作：双轨分流聚合（待处理新消息 vs 已评估稳态消息）
    // ==========================================

    /**
     * 提供看板专用的双轨响应式快照：
     * - 所有 `aiProcessStatus == 0` 的新消息统一进入 [ActiveInboxSnapshot.pendingSessions]；
     * - 所有 `aiProcessStatus != 0` 的已评估消息进入 [ActiveInboxSnapshot.evaluatedSessions]，保持原位置与样式稳定不变。
     */
    fun getActiveInboxSnapshot(): Flow<ActiveInboxSnapshot> {
        return messageDao.getAllActiveMessages()
            .map { entities ->
                val archivedContextMap = loadRecentArchivedContextForResurrectedSessions(entities)
                val pendingEntities = entities.filter { it.aiMetadata.aiProcessStatus == 0 }
                val evaluatedEntities = if (pendingEntities.isEmpty()) {
                    entities
                } else {
                    entities.filter { it.aiMetadata.aiProcessStatus != 0 }
                }

                val evaluatedSessions = aggregateEntitiesToSessions(
                    entities = evaluatedEntities,
                    isPendingGroup = false,
                    archivedContextBySessionId = archivedContextMap
                )
                val pendingSessions = if (pendingEntities.isEmpty()) {
                    emptyList()
                } else {
                    aggregateEntitiesToSessions(
                        entities = pendingEntities,
                        isPendingGroup = true
                    )
                }
                // 稳态下（无待分析新消息时）全量时间序会话与 evaluatedSessions 集合完全等价，直接零开销复用，砍半聚合开销
                val chronoSessions = if (pendingEntities.isEmpty()) {
                    evaluatedSessions
                } else {
                    aggregateEntitiesToSessions(
                        entities = entities,
                        isPendingGroup = false,
                        archivedContextBySessionId = archivedContextMap
                    )
                }

                ActiveInboxSnapshot(
                    evaluatedSessions = evaluatedSessions,
                    pendingSessions = pendingSessions,
                    pendingMessageCount = pendingEntities.size,
                    allChronologicalSessions = chronoSessions
                )
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    fun getActiveSessions(): Flow<List<InboxSession>> {
        return messageDao.getAllActiveMessages()
            .map { entities ->
                val archivedContextMap = loadRecentArchivedContextForResurrectedSessions(entities)
                aggregateEntitiesToSessions(
                    entities = entities,
                    isPendingGroup = false,
                    archivedContextBySessionId = archivedContextMap
                )
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    private suspend fun loadRecentArchivedContextForResurrectedSessions(
        activeEntities: List<MessageEntity>
    ): Map<String, List<MessageEntity>> {
        if (activeEntities.isEmpty()) return emptyMap()
        val candidateIds = activeEntities
            .filter { row ->
                val marker = row.senderInfo.senderId.orEmpty()
                row.senderInfo.messageType == 1 ||
                    row.senderInfo.messageType == 2 ||
                    EmailParser.isEmailPackage(row.packageName) ||
                    marker.startsWith(EmailParser.MAIL_ROOT_MARKER_PREFIX) ||
                    marker.startsWith(EmailParser.MAIL_REPLY_MARKER_PREFIX)
            }
            .map { it.sessionId }
            .distinct()
        if (candidateIds.isEmpty()) return emptyMap()

        val maxActiveTime = activeEntities.maxOf { it.postTime }
        val minLookbackSince = (maxActiveTime - RESURRECTED_UI_CONTEXT_WINDOW_MILLIS).coerceAtLeast(0L)
        val rows = candidateIds.chunked(200).flatMap { chunk ->
            messageDao.getArchivedContextForSessionsSince(
                sessionIds = chunk,
                sinceMillis = minLookbackSince
            )
        }
        if (rows.isEmpty()) return emptyMap()
        return rows.groupBy { it.sessionId }
    }

    /**
     * 历史归档消息库响应式会话流（仅聚合 `isArchived = 1` 的消息，完整保留 `latestArchivedAt` 与 `latestPostTime`）
     */
    fun getArchivedSessions(): Flow<List<InboxSession>> {
        return messageDao.getAllArchivedMessages()
            .map { entities ->
                aggregateEntitiesToSessions(entities = entities, isPendingGroup = false)
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    fun getArchivedSessionCount(): Flow<Int> {
        return messageDao.getArchivedSessionCount().distinctUntilChanged()
    }

    /**
     * 单事务批量落盘看板实测的会话级查看与交互毫秒数（合并 Room 表通知为单次，配合 distinctUntilChanged 零打扰看板 UI）
     */
    suspend fun recordSessionViewDurations(deltasBySessionId: Map<String, Long>) {
        if (deltasBySessionId.isEmpty()) return
        messageDao.addBatchSessionViewDurations(deltasBySessionId)
    }

    private fun aggregateEntitiesToSessions(
        entities: List<MessageEntity>,
        isPendingGroup: Boolean,
        archivedContextBySessionId: Map<String, List<MessageEntity>> = emptyMap()
    ): List<InboxSession> {
        val nowMillis = System.currentTimeMillis()
        return entities
            .groupBy { it.sessionId }
            .map { (sessionId, sessionEntitiesDesc) ->
                val chronologicalEntities = sessionEntitiesDesc.sortedBy { it.postTime }
                val latestEntity = chronologicalEntities.last()
                val unreadEntities = chronologicalEntities.filter { !it.interactionState.isRead }
                val isSessionRead = unreadEntities.isEmpty()

                val activeInstantEntity = if (isPendingGroup) {
                    null
                } else {
                    chronologicalEntities.lastOrNull { entity ->
                        entity.aiMetadata.isTimeSensitive &&
                            !entity.aiMetadata.isExpiredDemoted &&
                            (entity.aiMetadata.expireAt != null && entity.aiMetadata.expireAt > nowMillis)
                    }
                }
                val isInstantActive = (activeInstantEntity != null)
                val latestIsTimeSensitive = latestEntity.aiMetadata.isTimeSensitive
                val isInstantExpired = !isInstantActive && latestIsTimeSensitive

                val rawEffectiveScore = if (isInstantActive) {
                    100
                } else {
                    chronologicalEntities
                        .lastOrNull { it.aiMetadata.urgencyScore != null }
                        ?.aiMetadata
                        ?.urgencyScore ?: 50
                }

                val feedbackState = UserFeedbackState.fromCode(latestEntity.feedbackRecord.userFeedbackState)
                val userTargetTier = FeedbackRatingTier.fromLevel(latestEntity.feedbackRecord.userTargetTier)

                val allMessagesRedacted = chronologicalEntities.all { PrivacyRedactionDetector.isRedactedEntity(it) }
                val hasUnreadRedaction = unreadEntities.any { PrivacyRedactionDetector.isRedactedEntity(it) }
                val latestIsRedacted = PrivacyRedactionDetector.isRedactedEntity(latestEntity)
                val isCategory3PureBlindBox = isPureCategory3BlindBoxEntities(chronologicalEntities)
                val hasKnownHistoricalCleartext = !allMessagesRedacted ||
                    chronologicalEntities.any { it.senderInfo.senderId == PrivacyRedactionDetector.PRIVACY_KNOWN_SESSION_MARKER }

                var privacyHighTierExpireAt: Long? = null
                val effectiveScore = if (
                    !isPendingGroup &&
                    !isInstantActive &&
                    isCategory3PureBlindBox &&
                    feedbackState != UserFeedbackState.CORRECTED
                ) {
                    val blindExpireAt = latestEntity.postTime + PrivacyRedactionDetector.BLIND_BOX_HIGH_TIER_TTL_MILLIS
                    if (!isSessionRead && nowMillis < blindExpireAt) {
                        privacyHighTierExpireAt = blindExpireAt
                        maxOf(rawEffectiveScore, PrivacyRedactionDetector.BLIND_BOX_INITIAL_HIGH_SCORE)
                    } else {
                        PrivacyRedactionDetector.BLIND_BOX_DECAYED_LOW_SCORE
                    }
                } else {
                    rawEffectiveScore
                }

                val showPrivacyWarningBadge = !isPendingGroup &&
                    !isInstantActive &&
                    feedbackState != UserFeedbackState.CORRECTED &&
                    (hasUnreadRedaction || !hasKnownHistoricalCleartext)

                val isPinnedAtTierTop = !isPendingGroup &&
                    !isInstantActive &&
                    !isSessionRead &&
                    hasUnreadRedaction &&
                    effectiveScore >= UserPreferenceSettings.NOISE_VAULT_SCORE_CEILING

                val effectiveAiScore = chronologicalEntities
                    .lastOrNull { it.aiMetadata.aiScore != null }
                    ?.aiMetadata
                    ?.aiScore

                val effectiveSpamConfidence = chronologicalEntities
                    .lastOrNull { it.aiMetadata.spamConfidence != null }
                    ?.aiMetadata
                    ?.spamConfidence

                val effectiveSummary = if (isPendingGroup) {
                    null
                } else {
                    chronologicalEntities
                        .lastOrNull { !it.aiMetadata.aiSummary.isNullOrBlank() }
                        ?.aiMetadata
                        ?.aiSummary
                }

                val effectiveSmartReplies = if (isPendingGroup) {
                    emptyList()
                } else {
                    latestEntity.aiMetadata.smartRepliesRaw
                        ?.split("\n")
                        ?.filter { it.isNotBlank() }
                        ?: emptyList()
                }

                val effectiveExtractedCode = activeInstantEntity?.aiMetadata?.extractedCode
                    ?: chronologicalEntities.lastOrNull { !it.aiMetadata.extractedCode.isNullOrBlank() }
                        ?.aiMetadata
                        ?.extractedCode

                val hasUnreadMention = unreadEntities.any { it.senderInfo.isMentioned }
                val isUserPromoted = chronologicalEntities.any { it.interactionState.isUserPromoted }
                val isDegradedFallback = !isPendingGroup &&
                    !isInstantActive &&
                    (latestEntity.aiMetadata.aiProcessStatus == 3) &&
                    (feedbackState != UserFeedbackState.CORRECTED) &&
                    !isUserPromoted

                val latestArchivedAt = chronologicalEntities
                    .mapNotNull { it.interactionState.archivedAt }
                    .maxOrNull()

                // 会话级拓扑单调收敛：同一 conv 会话内只要存在任意确凿群证据 (messageType == 2)，整张卡片即为群聊，
                // 彻底消除无冒号群事件（如群文档、表格评论、无冒号群 @）导致卡片拓扑与规则栏来回跳变。
                val hasGroupTurn = chronologicalEntities.any { it.senderInfo.messageType == 2 }
                val allSystemTurns = chronologicalEntities.all { it.senderInfo.messageType == 3 }
                val resolvedSessionMessageType = when {
                    hasGroupTurn -> 2
                    allSystemTurns -> 3
                    else -> 1
                }
                val resolvedGroupName = if (resolvedSessionMessageType == 2) {
                    chronologicalEntities.lastOrNull { !it.senderInfo.groupName.isNullOrBlank() }
                        ?.senderInfo?.groupName
                        ?: latestEntity.title.takeIf { it.isNotBlank() }
                        ?: latestEntity.senderInfo.senderName
                } else {
                    latestEntity.senderInfo.groupName
                }

                val resolvedSessionCategory = AppCategory.clampSessionCategoryByTopology(
                    packageName = latestEntity.packageName,
                    sessionMessageType = resolvedSessionMessageType,
                    candidateCategory = AppCategory.fromCode(latestEntity.appCategory),
                    title = latestEntity.title,
                    senderName = latestEntity.senderInfo.senderName,
                    groupName = resolvedGroupName
                )

                val hasAnyEvaluatedScore = isInstantActive ||
                    isCategory3PureBlindBox ||
                    feedbackState == UserFeedbackState.CORRECTED ||
                    chronologicalEntities.any { it.aiMetadata.urgencyScore != null }

                val markerForContext = latestEntity.senderInfo.senderId.orEmpty()
                val isEmailThreadForContext = EmailParser.isEmailPackage(latestEntity.packageName) ||
                    markerForContext.startsWith(EmailParser.MAIL_ROOT_MARKER_PREFIX) ||
                    markerForContext.startsWith(EmailParser.MAIL_REPLY_MARKER_PREFIX)
                val canAttachArchivedContext = !isPendingGroup &&
                    (isEmailThreadForContext || resolvedSessionMessageType == 1 || resolvedSessionMessageType == 2)
                val oldestActivePostTime = chronologicalEntities.first().postTime
                val minContextTime = (latestEntity.postTime - RESURRECTED_UI_CONTEXT_WINDOW_MILLIS).coerceAtLeast(0L)
                val prependedContextModels = if (canAttachArchivedContext) {
                    archivedContextBySessionId[sessionId]
                        ?.filter { it.postTime in minContextTime until oldestActivePostTime }
                        ?.sortedBy { it.postTime }
                        ?.takeLast(RESURRECTED_UI_CONTEXT_MAX_MESSAGES)
                        ?.map { mapToModel(it) }
                        .orEmpty()
                } else {
                    emptyList()
                }

                InboxSession(
                    sessionId = sessionId,
                    packageName = latestEntity.packageName,
                    appDisplayName = resolveAppDisplayName(latestEntity.packageName),
                    appCategory = resolvedSessionCategory,
                    latestPostTime = activeInstantEntity?.postTime ?: latestEntity.postTime,
                    latestArchivedAt = latestArchivedAt,
                    messageType = resolvedSessionMessageType,
                    isMentioned = hasUnreadMention,
                    groupName = resolvedGroupName,
                    senderName = latestEntity.senderInfo.senderName,
                    senderId = latestEntity.senderInfo.senderId,
                    isAnalyzing = isPendingGroup,
                    isDegradedFallback = isDegradedFallback,
                    hasEvaluatedScore = hasAnyEvaluatedScore,
                    urgencyScore = effectiveScore,
                    aiScore = effectiveAiScore,
                    spamConfidence = effectiveSpamConfidence,
                    aiSummary = effectiveSummary,
                    isTimeSensitive = latestIsTimeSensitive,
                    isInstantActive = isInstantActive,
                    isInstantExpired = isInstantExpired,
                    expireAtMillis = activeInstantEntity?.aiMetadata?.expireAt,
                    extractedCode = effectiveExtractedCode,
                    isPurePrivacyBlindBox = allMessagesRedacted,
                    hasUnreadPrivacyRedaction = hasUnreadRedaction,
                    showPrivacyWarningBadge = showPrivacyWarningBadge,
                    isPinnedAtTierTop = isPinnedAtTierTop,
                    privacyHighTierExpireAtMillis = privacyHighTierExpireAt,
                    isLatestMessagePrivacyRedacted = latestIsRedacted,
                    unreadCount = unreadEntities.size,
                    isRead = isSessionRead,
                    isUserPromoted = isUserPromoted,
                    feedbackState = feedbackState,
                    userTargetTier = userTargetTier,
                    messages = prependedContextModels + chronologicalEntities.map { mapToModel(it) },
                    canInlineReply = (resolvedSessionMessageType != 3) && !isInstantActive,
                    smartReplies = effectiveSmartReplies
                )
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

    fun getRecentDistinctPackagesFlow(): Flow<List<String>> {
        return messageDao.getRecentDistinctPackagesFlow()
    }

    fun getMessagesSinceFlow(sinceMillis: Long): Flow<List<MessageEntity>> {
        return messageDao.getMessagesSinceFlow(sinceMillis)
    }

    suspend fun getAllMessagesSnapshot(): List<MessageEntity> {
        return messageDao.getAllMessagesSnapshot()
    }

    // ==========================================
    // 3. 冷库按需调阅接口
    // ==========================================

    suspend fun getRawLogByMessageId(messageId: Long): NotificationRawLogEntity? {
        return rawLogDao?.getRawLogByMessageId(messageId)
    }

    suspend fun getRecentRawLogsByPackage(packageName: String, limit: Int = 50): List<NotificationRawLogEntity> {
        return rawLogDao?.getRecentRawLogsByPackage(packageName, limit) ?: emptyList()
    }

    // ==========================================
    // 4. 会话交互状态快操 (支持区分待处理桶与已评估列表，防止误伤未读新来信)
    // ==========================================

    suspend fun markSessionAsRead(sessionId: String) {
        messageDao.markSessionAsRead(sessionId)
        demotePureBlindBoxScoreOnReadIfApplicable(sessionId)
        onSessionRuleRefreshRequested?.invoke(sessionId)
    }

    suspend fun markEvaluatedSessionAsRead(sessionId: String) {
        messageDao.markEvaluatedSessionAsRead(sessionId)
        demotePureBlindBoxScoreOnReadIfApplicable(sessionId)
        onSessionRuleRefreshRequested?.invoke(sessionId)
    }

    private suspend fun demotePureBlindBoxScoreOnReadIfApplicable(sessionId: String) {
        val activeRows = messageDao.getRecentSessionMessages(sessionId = sessionId, limit = 20)
        if (isPureCategory3BlindBoxEntities(activeRows)) {
            messageDao.demotePrivacyBlindBoxScore(
                sessionId = sessionId,
                lowScore = PrivacyRedactionDetector.BLIND_BOX_DECAYED_LOW_SCORE
            )
        }
    }

    suspend fun markPendingSessionAsRead(sessionId: String) {
        messageDao.markPendingSessionAsRead(sessionId)
    }

    suspend fun archiveSession(
        sessionId: String,
        archiveMethod: Int = ArchiveMethodCode.MANUAL_SWIPE
    ) {
        messageDao.archiveSession(sessionId = sessionId, archiveMethod = archiveMethod)
    }

    suspend fun archiveEvaluatedSession(
        sessionId: String,
        archiveMethod: Int = ArchiveMethodCode.MANUAL_SWIPE
    ) {
        messageDao.archiveEvaluatedSession(sessionId = sessionId, archiveMethod = archiveMethod)
    }

    suspend fun archivePendingSession(
        sessionId: String,
        archiveMethod: Int = ArchiveMethodCode.MANUAL_SWIPE
    ) {
        messageDao.archivePendingSession(sessionId = sessionId, archiveMethod = archiveMethod)
    }

    suspend fun archiveSessions(
        sessionIds: List<String>,
        archiveMethod: Int = ArchiveMethodCode.MANUAL_SWIPE
    ) {
        if (sessionIds.isNotEmpty()) {
            messageDao.archiveSessions(sessionIds = sessionIds, archiveMethod = archiveMethod)
        }
    }

    suspend fun archiveEvaluatedSessions(
        sessionIds: List<String>,
        archiveMethod: Int = ArchiveMethodCode.VAULT_BATCH_CLEAR
    ) {
        if (sessionIds.isNotEmpty()) {
            messageDao.archiveEvaluatedSessions(sessionIds = sessionIds, archiveMethod = archiveMethod)
        }
    }

    suspend fun countActiveUnarchivedSessions(): Int {
        return messageDao.countActiveUnarchivedSessions()
    }

    /**
     * 切换工作模式时的通用台面清场归档（与任何具体实验阶段命名解耦）：
     * 将当前主看板全部未归档存量会话安全收进历史归档库并标记 `MODE_SWITCH_RESET`，确保新模式从干净台面起跑。
     */
    suspend fun archiveAllActiveSessionsForModeTransition(
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        return messageDao.archiveAllActiveMessagesForModeSwitch(
            archivedAt = nowMillis,
            archiveMethod = ArchiveMethodCode.MODE_SWITCH_RESET
        )
    }

    /**
     * 取消归档并将会话恢复回首页看板：
     * - 若恢复的消息此前在待处理态 (`aiProcessStatus == 0`) 就被提前归档，或是在无 AI 阶段入库的无分消息 (`urgencyScore == null`)，
     *   且当前已开启 AI 分析，自动排入推理调度器补算真实评分与摘要，杜绝回流展示默认 50 分假徽章。
     */
    suspend fun restoreArchivedSession(sessionId: String) {
        val now = System.currentTimeMillis()
        messageDao.restoreArchivedSession(
            sessionId = sessionId,
            now = now,
            freshInstantExpireAt = now + InstantCardConstants.DEFAULT_TTL_MILLIS,
            expiredDemotedScore = InstantCardConstants.EXPIRED_DEMOTED_SCORE
        )

        val isAiEnabled = userPreferenceSettings?.isAiEngineEnabled?.value ?: true
        if (isAiEnabled) {
            val recentActive = messageDao.getRecentSessionMessages(sessionId, limit = 5)
            val pendingAfterRestore = recentActive.firstOrNull { it.aiMetadata.aiProcessStatus == 0 }
            if (pendingAfterRestore != null) {
                onPendingMessageInserted?.invoke(sessionId, mapToModel(pendingAfterRestore))
            } else {
                val unscoredLatest = recentActive.firstOrNull()
                    ?.takeIf { recentActive.none { row -> row.aiMetadata.urgencyScore != null } }
                if (unscoredLatest != null) {
                    messageDao.markUnscoredMessagePendingForAi(unscoredLatest.id)
                    onPendingMessageInserted?.invoke(
                        sessionId,
                        mapToModel(
                            unscoredLatest.copy(
                                aiMetadata = unscoredLatest.aiMetadata.copy(aiProcessStatus = 0)
                            )
                        )
                    )
                } else {
                    onSessionRuleRefreshRequested?.invoke(sessionId)
                }
            }
        }
    }

    suspend fun confirmArchivedSessionFeedbackAccurate(sessionId: String) {
        messageDao.confirmArchivedSessionAiAccurate(sessionId)
    }

    suspend fun submitArchivedSessionTierCorrection(
        sessionId: String,
        tier: FeedbackRatingTier
    ) {
        val isInstantTier = (tier == FeedbackRatingTier.INSTANT)
        val now = System.currentTimeMillis()
        val extractedCode = if (isInstantTier) {
            messageDao.getRecentArchivedSessionMessages(sessionId, limit = 5)
                .firstNotNullOfOrNull { msg ->
                    InstantNotificationDetector.extractNumericOtpFromTitleAndBody(msg.title, msg.content)
                }
        } else {
            null
        }

        messageDao.applyArchivedSessionTierCorrection(
            sessionId = sessionId,
            targetTier = tier.level,
            targetScore = tier.canonicalScore,
            isInstantTier = isInstantTier,
            expireAt = if (isInstantTier) now else null,
            extractedCode = extractedCode,
            now = now
        )
    }

    suspend fun resetArchivedSessionFeedback(sessionId: String) {
        messageDao.resetArchivedSessionFeedback(sessionId)
    }

    suspend fun markSessionRepliedAndArchived(sessionId: String) {
        messageDao.markSessionRepliedAndArchived(sessionId)
    }

    suspend fun confirmSessionFeedbackAccurate(sessionId: String) {
        messageDao.confirmSessionAiAccurate(sessionId)
        onSessionRuleRefreshRequested?.invoke(sessionId)
    }

    suspend fun submitSessionTierCorrection(
        sessionId: String,
        tier: FeedbackRatingTier
    ) {
        val isInstantTier = (tier == FeedbackRatingTier.INSTANT)
        val now = System.currentTimeMillis()
        // 展开态下若调为“即时”档，给一个宽裕的临时过期窗口防止调滑块时提前过期，收起卡片时再刷新为标准 30s
        val expireAt = if (isInstantTier) {
            now + InstantCardConstants.DEFAULT_TTL_MILLIS + 120_000L
        } else {
            null
        }
        val extractedCode = if (isInstantTier) {
            messageDao.getRecentSessionMessages(sessionId, limit = 5)
                .firstNotNullOfOrNull { msg ->
                    InstantNotificationDetector.extractNumericOtpFromTitleAndBody(msg.title, msg.content)
                }
        } else {
            null
        }

        messageDao.applySessionTierCorrection(
            sessionId = sessionId,
            targetTier = tier.level,
            targetScore = tier.canonicalScore,
            isInstantTier = isInstantTier,
            expireAt = expireAt,
            extractedCode = extractedCode,
            now = now
        )
    }

    suspend fun resetSessionFeedback(sessionId: String) {
        messageDao.resetSessionFeedback(sessionId)
        onSessionRuleRefreshRequested?.invoke(sessionId)
    }

    suspend fun refreshSessionInstantCountdown(sessionId: String) {
        val newExpireAt = System.currentTimeMillis() + InstantCardConstants.DEFAULT_TTL_MILLIS
        messageDao.refreshSessionInstantExpireAt(
            sessionId = sessionId,
            newExpireAt = newExpireAt
        )
    }

    suspend fun markThreadAsRead(packageName: String, senderName: String, messageType: Int) {
        messageDao.markThreadAsRead(packageName, senderName, messageType)
    }

    /**
     * 收件箱未启用期（如实验阶段 A）独立写入原始通知抓包冷表：
     * 不触碰 `messages` 产品业务表（`messageId = null`），确保 15 天全周期冷表抓包无损保留且产品业务表 0 污染。
     */
    private suspend fun persistRawColdLogIfPresent(
        messageId: Long?,
        packageName: String,
        postTime: Long,
        rawDataLog: String?
    ) {
        if (rawDataLog.isNullOrBlank() || rawLogDao == null) return
        val insertedRawId = rawLogDao.insertRawLog(
            NotificationRawLogEntity(
                messageId = messageId,
                packageName = packageName,
                postTime = postTime,
                rawDataLog = rawDataLog
            )
        )
        if (insertedRawId > 0L && insertedRawId % RAW_LOG_PRUNE_INTERVAL == 0L) {
            val expireBefore = System.currentTimeMillis() - RAW_LOG_RETENTION_MILLIS
            rawLogDao.pruneOldRawLogs(
                expireBeforeMillis = expireBefore,
                keepCount = RAW_LOG_MAX_COUNT
            )
        }
    }

    suspend fun insertStandaloneRawLog(
        packageName: String,
        postTime: Long,
        rawDataLog: String?
    ) {
        persistRawColdLogIfPresent(
            messageId = null,
            packageName = packageName,
            postTime = postTime,
            rawDataLog = rawDataLog
        )
    }

    suspend fun clearAllMessages() {
        messageDao.clearAllMessages()
        rawLogDao?.clearAllRawLogs()
    }

    // ==========================================
    // 5. 会话键、去重指纹、应用名解析与模型映射器
    // ==========================================

    companion object {
        private const val RAW_LOG_PRUNE_INTERVAL = 100L
        private const val RAW_LOG_MAX_COUNT = 25_000
        private const val RAW_LOG_RETENTION_MILLIS = 30L * 24 * 60 * 60 * 1000L
        private const val MAIL_CHAIN_RESURRECTION_LOOKBACK_MILLIS = 30L * 24 * 60 * 60 * 1000L
        private const val RESURRECTED_UI_CONTEXT_WINDOW_MILLIS = 24L * 60 * 60 * 1000L
        private const val RESURRECTED_UI_CONTEXT_MAX_MESSAGES = 7
        private const val LOCAL_RESYNC_DEDUP_WINDOW_MILLIS = 14L * 24 * 60 * 60 * 1000L
        private const val DINGTALK_COLD_START_RESYNC_WINDOW_MILLIS = 24L * 60 * 60 * 1000L
        private const val DINGTALK_PLACEHOLDER_WINDOW_MILLIS = 3_000L
        private const val GATEWAY_DUPLICATE_WINDOW_MILLIS = 15_000L
        private const val SMS_DUAL_CHANNEL_DEDUP_WINDOW_MILLIS = 60_000L
        private const val PRIVACY_CLEARTEXT_SUPERSEDE_WINDOW_MILLIS = 15L * 60_000L

        internal fun isPureCategory3BlindBoxEntities(entities: List<MessageEntity>): Boolean {
            if (entities.isEmpty()) return false
            if (!entities.all { PrivacyRedactionDetector.isRedactedEntity(it) }) return false
            return entities.none { entity ->
                val marker = entity.senderInfo.senderId.orEmpty()
                marker == PrivacyRedactionDetector.PRIVACY_KNOWN_SESSION_MARKER ||
                    marker == PrivacyRedactionDetector.PRIVACY_APP_LOCK_AGGREGATE_MARKER ||
                    FeedAndServiceParser.isFeedPushTrack(marker) ||
                    SmsParser.isSmsPromoPushTrack(marker)
            }
        }

        private fun isSimulatedSystemKey(systemKey: String): Boolean {
            return systemKey.startsWith("sim_") || systemKey.startsWith("key_")
        }

        private val SMS_NUMERIC_ADDRESS_KEY_REGEX = Regex("""^\+?[\d\s\-()]{4,}$""")
        private val TRAILING_DYNAMIC_MEMBER_COUNT_REGEX = Regex("""^(.+?)\s*[（\(](\d{1,5})[）\)]$""")
        private val SUFFIX_ONLY_MEMBER_COUNT_REGEX = Regex("""^\s*[（\(](\d{1,5})[）\)]$""")

        internal fun normalizeSmsAddressForSessionKey(rawTarget: String): String {
            val trimmed = rawTarget.trim()
            if (!SMS_NUMERIC_ADDRESS_KEY_REGEX.matches(trimmed)) return trimmed
            val compact = trimmed.filter { it.isDigit() || it == '+' }
            if (compact.count { it.isDigit() } < 4) return trimmed
            return when {
                compact.startsWith("+86") && compact.length == 14 -> compact.removePrefix("+86")
                compact.startsWith("0086") && compact.length == 15 -> compact.removePrefix("0086")
                else -> compact
            }
        }

        private fun extractCanonicalTargetTitle(model: InboxMessage): String {
            val rawTarget = if (model.messageType == 2 && !model.groupName.isNullOrBlank()) {
                model.groupName.trim()
            } else {
                model.senderName.trim().ifEmpty { model.title.trim() }.ifEmpty { "unknown" }
            }
            return if (SmsParser.isSmsPackage(model.packageName)) {
                normalizeSmsAddressForSessionKey(rawTarget)
            } else {
                rawTarget
            }
        }

        /**
         * 工业级去拓扑化会话路由主键契约：
         * 1. `mail` 轨：邮件四元回复链 (`<pkg>|mail|<mailbox>|<sender>|<baseSubject>#<rootTime>`)；
         * 2. `push` 轨：改写了卡片总标题的纯资讯/商业营销折叠桶 (`<pkg>|push|<App的推送通知 / 品牌的推送短信>`)；
         * 3. `sc` 轨：原应用提供了 Android 11+ 官方内核 `shortcutId` (`<pkg>|sc|<shortcutId>`)；
         * 4. `conv` 轨：统一规范化信封标题 (`<pkg>|conv|<canonicalTitle>`) —— 彻底废除旧版 `|group|` vs `|direct|`
         *    与 `|chat|` vs `|notice|` 的主键分叉，使任何正文格式突变或前后台推送通道切换均无法引发裂卡。
         */
        fun computeSessionId(
            model: InboxMessage,
            existingMailChainSessionId: String? = null
        ): String {
            val marker = model.senderId.orEmpty()
            if (marker.startsWith(EmailParser.MAIL_ROOT_MARKER_PREFIX)) {
                // 若属于客户端冷启动倒序重刷存量未读（先推了最新 MAIL_REPLY 建卡、几毫秒后再补推更早的 MAIL_ROOT），并入刚建立的同链卡片防裂卡
                if (model.isLocalResync && !existingMailChainSessionId.isNullOrBlank()) {
                    return existingMailChainSessionId
                }
                val chainKey = marker.removePrefix(EmailParser.MAIL_ROOT_MARKER_PREFIX)
                return "$chainKey#${model.postTime}"
            }
            if (marker.startsWith(EmailParser.MAIL_REPLY_MARKER_PREFIX)) {
                if (!existingMailChainSessionId.isNullOrBlank()) {
                    return existingMailChainSessionId
                }
                val chainKey = marker.removePrefix(EmailParser.MAIL_REPLY_MARKER_PREFIX)
                return "$chainKey#${model.postTime}"
            }

            if (FeedAndServiceParser.isFeedPushTrack(marker) || SmsParser.isSmsPromoPushTrack(marker)) {
                val pushBucket = model.senderName.trim().ifEmpty { model.title.trim() }.ifEmpty { "push" }
                return "${model.packageName}|push|$pushBucket"
            }

            val cleanShortcut = model.shortcutId?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanShortcut != null) {
                return "${model.packageName}|sc|$cleanShortcut"
            }

            val canonicalTarget = extractCanonicalTargetTitle(model)
            return "${model.packageName}|conv|$canonicalTarget"
        }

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

    fun resolveAppDisplayName(packageName: String): String {
        appLabelCache[packageName]?.let { return it }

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

        val finalLabel = resolvedFromSystem ?: fallbackAppLabel(packageName)
        appLabelCache[packageName] = finalLabel
        return finalLabel
    }

    private fun fallbackAppLabel(packageName: String): String {
        return FeedAndServiceParser.resolveFallbackAppDisplayName(packageName)
    }

    private suspend fun resolveSessionIdOnInsert(model: InboxMessage): String {
        val marker = model.senderId.orEmpty()
        val isReplyMail = marker.startsWith(EmailParser.MAIL_REPLY_MARKER_PREFIX)
        val isOutOfOrderResyncRoot = model.isLocalResync &&
            marker.startsWith(EmailParser.MAIL_ROOT_MARKER_PREFIX)

        if (isReplyMail || isOutOfOrderResyncRoot) {
            val chainKey = if (isReplyMail) {
                marker.removePrefix(EmailParser.MAIL_REPLY_MARKER_PREFIX)
            } else {
                marker.removePrefix(EmailParser.MAIL_ROOT_MARKER_PREFIX)
            }
            val chainSince = (model.postTime - MAIL_CHAIN_RESURRECTION_LOOKBACK_MILLIS).coerceAtLeast(0L)
            val exactMatch = messageDao.findLatestActiveMailChainSessionId(
                packageName = model.packageName,
                rootMarker = "${EmailParser.MAIL_ROOT_MARKER_PREFIX}$chainKey",
                replyMarker = "${EmailParser.MAIL_REPLY_MARKER_PREFIX}$chainKey",
                sinceMillis = chainSince
            )
            val resolvedExisting = exactMatch ?: run {
                val candidates = messageDao.getActiveMailChainCandidates(
                    packageName = model.packageName,
                    sinceMillis = chainSince
                )
                EmailParser.resolveMatchingChainSessionId(
                    incomingChainKey = chainKey,
                    candidatesNewestFirst = candidates.map { it.sessionId to it.senderId }
                )
            }
            return computeSessionId(model, existingMailChainSessionId = resolvedExisting)
        }
        val baseSessionId = computeSessionId(model)
        val canonicalTitle = extractCanonicalTargetTitle(model)

        // 1. 前台携带 shortcutId 时，若此前离线推送已先建立同窗口标题的 conv 会话，沿用已有会话防前后台切换断链
        if (!model.shortcutId.isNullOrBlank() && canonicalTitle.isNotEmpty()) {
            val offlineConvId = "${model.packageName}|conv|$canonicalTitle"
            if (messageDao.findLatestMessagesForSessionAnyState(offlineConvId, limit = 1).isNotEmpty()) {
                return offlineConvId
            }
            return baseSessionId
        }

        val convPrefix = "${model.packageName}|conv|"
        if (!baseSessionId.startsWith(convPrefix)) {
            return baseSessionId
        }
        val targetName = baseSessionId.removePrefix(convPrefix)
        if (targetName.isEmpty()) return baseSessionId

        // 2. 离线推送无 shortcutId 时，若前台已建立同标题的 sc 会话，自动桥接归入该 sc 会话
        val activeShortcutSession = messageDao.findLatestActiveShortcutSessionForTitle(
            packageName = model.packageName,
            canonicalTitle = targetName
        )
        if (!activeShortcutSession.isNullOrBlank()) {
            return activeShortcutSession
        }

        // 3. 动态群人数括号查库锚定对齐（如前台 "研发群(38)" <-> 离线 "研发群"），仅在库中已存在对应无括号/带人数会话且 N>=3 时对齐，
        //    绝不盲切 "2026级计科(1)班" 或将 "计算机(1)" 与 "计算机(2)" 误合。
        val trailingCountMatch = TRAILING_DYNAMIC_MEMBER_COUNT_REGEX.matchEntire(targetName)
        if (trailingCountMatch != null) {
            val strippedBase = trailingCountMatch.groupValues[1].trim()
            val memberCount = trailingCountMatch.groupValues[2].toIntOrNull() ?: 0
            if (strippedBase.isNotEmpty() && memberCount >= 3) {
                val bareConvId = "$convPrefix$strippedBase"
                if (messageDao.findLatestMessagesForSessionAnyState(bareConvId, limit = 1).isNotEmpty()) {
                    return bareConvId
                }
            }
        } else {
            val candidates = messageDao.findMatchingConvSessionsByPrefix(
                packageName = model.packageName,
                sessionPrefix = baseSessionId
            )
            val bracketedMatches = candidates.filter { candId ->
                if (candId == baseSessionId) return@filter false
                val suffix = candId.removePrefix(baseSessionId)
                val m = SUFFIX_ONLY_MEMBER_COUNT_REGEX.matchEntire(suffix) ?: return@filter false
                (m.groupValues[1].toIntOrNull() ?: 0) >= 3
            }
            if (bracketedMatches.size == 1) {
                return bracketedMatches.first()
            }
        }

        // 4. 社媒/电商私信跨前后台对齐：若离线推送因丢失 RemoteInput 被加上 "<App> · <联系人>" 前缀，
        //    而库内已存在前台建立的活跃双向聊天会话 "<pkg>|conv|<联系人>"，自动对齐回原联系人会话。
        if (model.messageType == 3) {
            val appLabel = resolveAppDisplayName(model.packageName)
            val appPrefix = "$appLabel · "
            if (targetName.startsWith(appPrefix)) {
                val bareContact = targetName.removePrefix(appPrefix).trim()
                if (bareContact.isNotEmpty()) {
                    val bareSessionId = "$convPrefix$bareContact"
                    val existingChatRows = messageDao.findLatestMessagesForSessionAnyState(bareSessionId, limit = 4)
                    if (existingChatRows.any { it.senderInfo.messageType == 1 || it.senderInfo.messageType == 2 }) {
                        return bareSessionId
                    }
                }
            }
        }

        return baseSessionId
    }

    private suspend fun deduplicateEmailTurnsOnInsert(
        model: InboxMessage,
        resolvedSessionId: String
    ): InboxMessage {
        val marker = model.senderId.orEmpty()
        if (!marker.startsWith(EmailParser.MAIL_REPLY_MARKER_PREFIX) || !model.content.contains('\n')) {
            return model
        }
        val existingEntitiesDesc = messageDao.findLatestMessagesForSessionAnyState(resolvedSessionId, limit = 10)
        if (existingEntitiesDesc.isEmpty()) return model

        val existingContentsChronological = existingEntitiesDesc
            .sortedBy { it.postTime }
            .map { it.content }

        val deduplicatedContent = EmailParser.deduplicateEmailContentAgainstExisting(
            newFormattedContent = model.content,
            existingContentsChronological = existingContentsChronological
        )
        return if (deduplicatedContent == model.content) {
            model
        } else {
            model.copy(content = deduplicatedContent)
        }
    }

    private suspend fun reconcileDingTalkTopologyWithHistory(model: InboxMessage): InboxMessage {
        if (!DingTalkParser.isDingTalkPackage(model.packageName)) return model
        val marker = model.senderId.orEmpty()
        if (!marker.startsWith(DingTalkParser.DINGTALK_CANDIDATE_GROUP_MARKER)) return model

        val candidateContactName = model.title.trim()
        if (candidateContactName.isEmpty()) return model
        val convSessionId = "${model.packageName}|conv|$candidateContactName"
        val isKnownPrivateContact = messageDao.hasConfirmedPrivateSession(convSessionId)
        if (!isKnownPrivateContact) return model

        val originalBodyWithColon = "${model.senderName}: ${model.content}"
        return model.copy(
            messageType = 1,
            groupName = null,
            senderName = candidateContactName,
            content = originalBodyWithColon,
            senderId = DingTalkParser.DINGTALK_CONFIRMED_PRIVATE_MARKER
        )
    }

    private suspend fun absorbDingTalkColdStartSystemResyncIfApplicable(
        model: InboxMessage
    ): InsertedMessageReceipt? {
        if (!DingTalkParser.isDingTalkPackage(model.packageName)) return null
        if (model.messageType != 3 || !model.isLocalResync) return null

        val sinceMillis = (model.postTime - DINGTALK_COLD_START_RESYNC_WINDOW_MILLIS).coerceAtLeast(0L)
        val existing = messageDao.findRecentMatchingSystemNotice(
            packageName = model.packageName,
            content = model.content,
            sinceMillis = sinceMillis
        ) ?: return null

        if (existing.senderInfo.senderId == DingTalkParser.DINGTALK_GENERIC_SYSTEM_MARKER &&
            model.senderId != DingTalkParser.DINGTALK_GENERIC_SYSTEM_MARKER
        ) {
            val upgradedSessionId = computeSessionId(model)
            val upgradedDedupKey = computeDedupKey(upgradedSessionId, model)
            runCatching {
                messageDao.updateMessage(
                    existing.copy(
                        sessionId = upgradedSessionId,
                        dedupKey = upgradedDedupKey,
                        title = model.title,
                        senderInfo = existing.senderInfo.copy(
                            senderName = model.senderName,
                            senderId = model.senderId
                        )
                    )
                )
            }
            return InsertedMessageReceipt(
                rowId = -1L,
                sessionId = upgradedSessionId,
                isDuplicate = true
            )
        }

        return InsertedMessageReceipt(
            rowId = -1L,
            sessionId = existing.sessionId,
            isDuplicate = true
        )
    }

    private suspend fun mergeDingTalkRepeatedApprovalInPlaceIfApplicable(
        model: InboxMessage,
        resolvedSessionId: String
    ): InsertedMessageReceipt? {
        val marker = model.senderId.orEmpty()
        if (!marker.startsWith(DingTalkParser.DINGTALK_OA_APPROVAL_MARKER)) return null

        val activeInSession = messageDao.getRecentSessionMessages(resolvedSessionId, limit = 30)
        if (activeInSession.isEmpty()) return null

        val incomingBase = DingTalkParser.normalizeBaseApprovalContent(model.content)
        val existingMatch = activeInSession.firstOrNull {
            DingTalkParser.normalizeBaseApprovalContent(it.content) == incomingBase
        } ?: return null

        if (kotlin.math.abs(model.postTime - existingMatch.postTime) <= GATEWAY_DUPLICATE_WINDOW_MILLIS) {
            return InsertedMessageReceipt(
                rowId = -1L,
                sessionId = resolvedSessionId,
                isDuplicate = true
            )
        }

        val nextCount = DingTalkParser.extractApprovalFlowCount(existingMatch.content) + 1
        val updatedContent = DingTalkParser.formatApprovalFlowUpdatedContent(incomingBase, nextCount)
        val nextPostTime = maxOf(existingMatch.postTime, model.postTime)
        val updatedDedupKey = computeDedupKey(
            resolvedSessionId,
            model.copy(postTime = nextPostTime, content = updatedContent)
        )

        runCatching {
            messageDao.updateMessage(
                existingMatch.copy(
                    postTime = nextPostTime,
                    content = updatedContent,
                    dedupKey = updatedDedupKey,
                    interactionState = existingMatch.interactionState.copy(
                        isRead = false,
                        readAt = null
                    )
                )
            )
        }

        return InsertedMessageReceipt(
            rowId = -1L,
            sessionId = resolvedSessionId,
            isDuplicate = true,
            isInPlaceRefresh = true,
            targetMessageId = existingMatch.id
        )
    }

    private suspend fun refreshRepeatedOneWayNoticeInPlaceIfApplicable(
        model: InboxMessage,
        resolvedSessionId: String
    ): InsertedMessageReceipt? {
        if (model.messageType != 3 || model.content.isBlank()) return null
        if (FeedAndServiceParser.isNonCollapsibleLedgerNotice(model.content)) return null

        val activeInSession = messageDao.getRecentSessionMessages(resolvedSessionId, limit = 25)
        if (activeInSession.isEmpty()) return null

        val existingMatch = activeInSession.firstOrNull {
            it.senderInfo.messageType == 3 && it.content == model.content
        } ?: return null

        if (kotlin.math.abs(model.postTime - existingMatch.postTime) <= GATEWAY_DUPLICATE_WINDOW_MILLIS) {
            return InsertedMessageReceipt(
                rowId = -1L,
                sessionId = resolvedSessionId,
                isDuplicate = true
            )
        }

        val nextPostTime = maxOf(existingMatch.postTime, model.postTime)
        val updatedDedupKey = computeDedupKey(
            resolvedSessionId,
            model.copy(postTime = nextPostTime)
        )
        val shouldRefreshBlindBoxScore = isPureCategory3BlindBoxEntities(activeInSession) &&
            existingMatch.feedbackRecord.userFeedbackState != 2
        val updatedAiMetadata = if (shouldRefreshBlindBoxScore) {
            existingMatch.aiMetadata.copy(
                urgencyScore = PrivacyRedactionDetector.BLIND_BOX_INITIAL_HIGH_SCORE,
                ruleScore = PrivacyRedactionDetector.BLIND_BOX_INITIAL_HIGH_SCORE
            )
        } else {
            existingMatch.aiMetadata
        }

        runCatching {
            messageDao.updateMessage(
                existingMatch.copy(
                    systemKey = model.systemKey.ifBlank { existingMatch.systemKey },
                    postTime = nextPostTime,
                    dedupKey = updatedDedupKey,
                    aiMetadata = updatedAiMetadata,
                    interactionState = existingMatch.interactionState.copy(
                        isRead = false,
                        readAt = null
                    )
                )
            )
        }

        return InsertedMessageReceipt(
            rowId = -1L,
            sessionId = resolvedSessionId,
            isDuplicate = true,
            isInPlaceRefresh = true,
            targetMessageId = existingMatch.id
        )
    }

    private suspend fun reconcileDingTalkPrivatePlaceholder(
        model: InboxMessage,
        resolvedSessionId: String
    ): InsertedMessageReceipt? {
        if (!DingTalkParser.isDingTalkPackage(model.packageName) || model.messageType != 1) {
            return null
        }

        val nearby = messageDao.findActiveSessionMessagesInWindow(
            sessionId = resolvedSessionId,
            minPostTime = model.postTime - DINGTALK_PLACEHOLDER_WINDOW_MILLIS,
            maxPostTime = model.postTime + DINGTALK_PLACEHOLDER_WINDOW_MILLIS
        )
        if (nearby.isEmpty()) return null

        val isIncomingPlaceholder = (model.senderId == DingTalkParser.DINGTALK_PRIVATE_PLACEHOLDER_MARKER)
        if (isIncomingPlaceholder) {
            val hasSubstantiveSibling = nearby.any {
                it.senderInfo.senderId != DingTalkParser.DINGTALK_PRIVATE_PLACEHOLDER_MARKER
            }
            if (hasSubstantiveSibling) {
                return InsertedMessageReceipt(
                    rowId = -1L,
                    sessionId = resolvedSessionId,
                    isDuplicate = true
                )
            }
            return null
        }

        val placeholderIds = nearby
            .filter {
                it.senderInfo.senderId == DingTalkParser.DINGTALK_PRIVATE_PLACEHOLDER_MARKER ||
                    it.content == "${model.senderName}给你发来一条消息"
            }
            .map { it.id }

        if (placeholderIds.isNotEmpty()) {
            messageDao.deleteMessagesByIds(placeholderIds)
        }
        return null
    }

    /**
     * 第 2 类确定性历史会话归并（Zero-Guesswork Historical Rebinding）：
     * 1. 若真实状态栏槽位 `(packageName, systemKey)` 近期历史明文记录 100% 唯一指向同一 `sessionId`（如微信/钉钉独立会话槽位），
     *    直接复刻该历史会话的群聊/单聊拓扑并归入原卡；若同一槽位曾承载多个不同会话（如 QQ 共享 `id=513` 槽位），绝不强行猜测归并；
     * 2. 若外层 `tickerText` 已恢复出具体会话名（如钉钉 `tickerText="开奖公告"`），进一步对照本地明文历史修正群聊/单聊类型。
     */
    private suspend fun rebindPrivacyRedactedMessageToHistoricalSession(
        model: InboxMessage
    ): InboxMessage {
        if (!PrivacyRedactionDetector.isRedactedMessage(model)) return model
        val marker = model.senderId.orEmpty()
        if (FeedAndServiceParser.isFeedPushTrack(marker) || SmsParser.isSmsPromoPushTrack(marker)) {
            return model
        }

        if (!isSimulatedSystemKey(model.systemKey) && model.systemKey.isNotBlank()) {
            val recentByKey = messageDao.findRecentMessagesBySystemKey(
                packageName = model.packageName,
                systemKey = model.systemKey,
                limit = 8
            )
            val cleartextRows = recentByKey.filter { !PrivacyRedactionDetector.isRedactedEntity(it) }
            val distinctSessionIds = cleartextRows.map { it.sessionId }.distinct()
            if (distinctSessionIds.size == 1) {
                val anchor = cleartextRows.first()
                val anchorMarker = anchor.senderInfo.senderId.orEmpty()
                val isMailChain = anchorMarker.startsWith(EmailParser.MAIL_ROOT_MARKER_PREFIX) ||
                    anchorMarker.startsWith(EmailParser.MAIL_REPLY_MARKER_PREFIX)
                if (!isMailChain) {
                    if (anchor.senderInfo.messageType == 2 && !anchor.senderInfo.groupName.isNullOrBlank()) {
                        val gName = anchor.senderInfo.groupName.trim()
                        return model.copy(
                            appCategory = anchor.appCategory,
                            messageType = 2,
                            groupName = gName,
                            title = gName,
                            senderName = gName,
                            senderId = PrivacyRedactionDetector.PRIVACY_KNOWN_SESSION_MARKER
                        )
                    } else {
                        val directTarget = anchor.senderInfo.senderName.trim().ifEmpty { anchor.title.trim() }
                        if (directTarget.isNotEmpty()) {
                            return model.copy(
                                appCategory = anchor.appCategory,
                                messageType = anchor.senderInfo.messageType,
                                groupName = null,
                                title = directTarget,
                                senderName = directTarget,
                                senderId = PrivacyRedactionDetector.PRIVACY_KNOWN_SESSION_MARKER
                            )
                        }
                    }
                }
            }
        }

        if (marker != PrivacyRedactionDetector.PRIVACY_BLIND_BOX_MARKER &&
            marker != PrivacyRedactionDetector.PRIVACY_APP_LOCK_AGGREGATE_MARKER
        ) {
            val cleanTarget = model.groupName?.trim()?.takeIf { it.isNotEmpty() } ?: model.senderName.trim()
            if (cleanTarget.isNotEmpty()) {
                val convHistory = messageDao.findLatestMessagesForSessionAnyState(
                    sessionId = "${model.packageName}|conv|$cleanTarget",
                    limit = 8
                ).filter { !PrivacyRedactionDetector.isRedactedEntity(it) }

                if (convHistory.isNotEmpty()) {
                    val newestCleartext = convHistory.first()
                    val isGroupHistory = convHistory.any { it.senderInfo.messageType == 2 }
                    return model.copy(
                        appCategory = newestCleartext.appCategory,
                        messageType = if (isGroupHistory) 2 else newestCleartext.senderInfo.messageType,
                        groupName = if (isGroupHistory) cleanTarget else null,
                        title = cleanTarget,
                        senderName = cleanTarget,
                        senderId = PrivacyRedactionDetector.PRIVACY_KNOWN_SESSION_MARKER
                    )
                }
            }
        }

        return model
    }

    /**
     * 解锁后同 `systemKey` 明文重发原地替换：
     * 若 15 分钟内同一 `(packageName, systemKey)` 刚写入过未读脱敏占位行，删除该临时占位行以便真实明文无缝接管。
     */
    private suspend fun supersedeUnreadRedactedPlaceholderOnSameSystemKey(
        cleartextModel: InboxMessage
    ): Long {
        if (PrivacyRedactionDetector.isRedactedMessage(cleartextModel)) return 0L
        if (cleartextModel.systemKey.isBlank() || isSimulatedSystemKey(cleartextModel.systemKey)) return 0L

        val recentOnSameSlot = messageDao.findRecentMessagesBySystemKey(
            packageName = cleartextModel.packageName,
            systemKey = cleartextModel.systemKey,
            limit = 6
        )
        val placeholderRows = recentOnSameSlot.filter { row ->
            !row.interactionState.isArchived &&
                !row.interactionState.isRead &&
                PrivacyRedactionDetector.isRedactedEntity(row) &&
                kotlin.math.abs(cleartextModel.postTime - row.postTime) <= PRIVACY_CLEARTEXT_SUPERSEDE_WINDOW_MILLIS
        }
        val carriedDwellMs = placeholderRows.sumOf { it.interactionState.viewDurationMs.coerceAtLeast(0L) }
        val placeholderIds = placeholderRows.map { it.id }

        if (placeholderIds.isNotEmpty()) {
            messageDao.deleteMessagesByIds(placeholderIds)
        }
        return carriedDwellMs
    }

    private fun mapToEntity(
        model: InboxMessage,
        resolvedSessionIdOverride: String? = null
    ): MessageEntity {
        val sessionId = resolvedSessionIdOverride ?: computeSessionId(model)
        val dedupKey = computeDedupKey(sessionId, model)
        val resolvedCategory = if (model.appCategory in 1..4) {
            model.appCategory
        } else {
            AppCategory.fromPackageName(model.packageName).code
        }

        val isAiEnabled = userPreferenceSettings?.isAiEngineEnabled?.value ?: true
        val isBaselineSnapshot = !isAiEnabled
        val thresholdSnapshot = userPreferenceSettings?.getCurrentThresholdScore() ?: 40

        // 实验组模式下 100% 通知统一置为待分析 (status = 0)，交由 AI 大模型做最终语义与时效性裁决；
        // 系统/服务推送 (messageType == 3) 与携带疑似强时效信号的消息将在 AiAnalysisCoordinator 中享受 0ms 免防抖快车道。
        val aiMetadata = AiMetadata(
            aiProcessStatus = if (isBaselineSnapshot) 2 else 0
        )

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
            aiMetadata = aiMetadata,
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
