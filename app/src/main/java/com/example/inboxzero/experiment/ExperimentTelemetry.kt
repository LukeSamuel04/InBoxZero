package com.example.inboxzero.experiment

import android.os.SystemClock
import android.util.Log
import com.example.inboxzero.InboxZeroApplication
import com.example.inboxzero.core.ai.rules.InstantNotificationDetector
import com.example.inboxzero.core.export.ExperimentDataExporter
import com.example.inboxzero.core.notificationlistening.parser.PrivacyRedactionDetector
import com.example.inboxzero.core.notificationlistening.parser.implementations.EmailParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.SmsParser
import com.example.inboxzero.data.local.switches.CapabilitySwitchLogEntity
import com.example.inboxzero.data.local.switches.CapabilityTimelineResolver
import com.example.inboxzero.data.model.InboxMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * 工业级实验遥测与特性门面 (`ExperimentTelemetry`)
 *
 * 极简职责边界：
 * 1. **3 项正交 Feature Flags**：
 *    - [isTelemetryEnabled]：实验黑匣子是否录制（阶段 A / B / C 全为 `true`）；
 *    - [isInboxEnabled]：产品收件箱是否接管与展示（阶段 A 为 `false`，`messages` 表 0 写入；阶段 B / C 为 `true`）；
 *    - [isAiEnabled]：AI 分级摘要、收纳舱折叠与状态栏清杂音是否启用（阶段 A / B 为 `false`；阶段 C 为 `true`）。
 * 2. **唯一单表黑匣子入口**：将通知全生命周期、看板访问批次、卡片双态停留/操作、`UsageStats` 增量同步及健康心跳统一写入 `experiment_events`；
 * 3. **模式 C 状态栏自动清杂音防自激锁**：调用 `cancelNotification` 前登记 `systemKey`，使回调移除事件精确归因至 `osRemoveReason = 100`。
 */
object ExperimentTelemetry {

    private const val TAG = "InboxZero_Telemetry"
    private const val MAX_ACTIVE_SHADE_TRACE_CACHE = 600
    private const val MAX_AUTO_SUPPRESSED_KEYS_CACHE = 500
    private const val STAGE_A_GATEWAY_DEDUP_WINDOW_MS = 15_000L

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var appRef: InboxZeroApplication? = null

    private data class ActiveShadeTrace(
        val sessionToken: String,
        val sysKeyHash: String,
        val postTime: Long,
        val productMessageId: Long?
    )

    private val activeShadeLock = Any()
    private val activeShadeBySystemKey = object : LinkedHashMap<String, ActiveShadeTrace>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ActiveShadeTrace>?): Boolean {
            return size > MAX_ACTIVE_SHADE_TRACE_CACHE
        }
    }

    private val stageAGatewayDedupLock = Any()
    private val stageARecentFingerprintMap = object : LinkedHashMap<String, Long>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean {
            return size > 300
        }
    }

    private val suppressedLock = Any()
    private val autoSuppressedKeyTimestampMap = object : LinkedHashMap<String, Long>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean {
            return size > MAX_AUTO_SUPPRESSED_KEYS_CACHE
        }
    }

    fun initialize(app: InboxZeroApplication) {
        appRef = app
    }

    val isTelemetryEnabled: Boolean
        get() = appRef?.userPreferenceSettings?.isUsageTrackingEnabled?.value ?: false

    val isInboxEnabled: Boolean
        get() = appRef?.userPreferenceSettings?.isMessageListeningEnabled?.value ?: false

    val isAiEnabled: Boolean
        get() {
            val prefs = appRef?.userPreferenceSettings ?: return false
            return prefs.isMessageListeningEnabled.value && prefs.isAiEngineEnabled.value
        }

    val shouldCaptureRawColdLog: Boolean
        get() {
            val prefs = appRef?.userPreferenceSettings ?: return false
            return prefs.isUsageTrackingEnabled.value || prefs.isDeveloperModeEnabled.value
        }

    val shouldAutoDismissFoldedShadeSpam: Boolean
        get() {
            val prefs = appRef?.userPreferenceSettings ?: return false
            return prefs.isMessageListeningEnabled.value &&
                prefs.isAiEngineEnabled.value &&
                prefs.isAutoFoldNoise.value
        }

    fun computeFlagsMask(
        telemetry: Boolean = isTelemetryEnabled,
        inbox: Boolean = isInboxEnabled,
        ai: Boolean = isAiEnabled
    ): Int {
        var mask = 0
        if (telemetry) mask = mask or 1
        if (inbox) mask = mask or 2
        if (inbox && ai) mask = mask or 4
        return mask
    }

    fun currentStageLabel(): String {
        val prefs = appRef?.userPreferenceSettings ?: return "UNKNOWN"
        return CapabilityTimelineResolver.resolveMappedStageLabel(
            usageTracking = prefs.isUsageTrackingEnabled.value,
            messageListening = prefs.isMessageListeningEnabled.value,
            aiEnabled = prefs.isAiEngineEnabled.value
        )
    }

    fun experimentDatabase(): ExperimentDatabase? {
        val app = appRef ?: return null
        return ExperimentDatabase.getDatabase(app)
    }

    /**
     * 阶段 A 历史重刷防火墙：哪怕当前已处于阶段 B/C，若系统重刷的通知 `postTime` 归属于阶段 A（未开启收件箱期），
     * 亦严格禁止写入产品业务表 `messages`，仅记录至实验黑匣子与冷表。
     */
    fun shouldDeliverNotificationToProductInbox(
        postTimeMs: Long,
        receivedWallMs: Long,
        isLocalResync: Boolean,
        systemKey: String
    ): Boolean {
        val prefs = appRef?.userPreferenceSettings ?: return true
        val currentlyEnabled = prefs.isMessageListeningEnabled.value
        if (!currentlyEnabled) return false
        val isSim = systemKey.startsWith("sim_") || systemKey.startsWith("key_")
        if (isSim) return true

        val timelineEntities = prefs.getParsedSwitchHistoryEntries().mapIndexed { idx, entry ->
            CapabilitySwitchLogEntity(
                segmentId = (idx + 1).toLong(),
                switchedAt = entry.timestampMs,
                usageTrackingEnabled = entry.usageTracking,
                messageListeningEnabled = entry.messageListening,
                aiEngineEnabled = entry.messageListening && entry.aiEnabled,
                triggerSource = entry.trigger
            )
        }
        return CapabilityTimelineResolver.shouldDeliverToProductInbox(
            sortedLogsAsc = timelineEntities,
            postTimeMs = postTimeMs,
            receivedWallMs = receivedWallMs,
            isLocalResync = isLocalResync,
            isSimulatedKey = false,
            currentListeningEnabled = true
        )
    }

    // =========================================================================
    // 1. 阶段/开关切换与系统存活心跳记录
    // =========================================================================

    fun recordStageSwitch(
        switchedAtMs: Long,
        usageTracking: Boolean,
        inboxEnabled: Boolean,
        aiEnabled: Boolean,
        trigger: String
    ) {
        val app = appRef ?: return
        val stage = CapabilityTimelineResolver.resolveMappedStageLabel(
            usageTracking = usageTracking,
            messageListening = inboxEnabled,
            aiEnabled = aiEnabled
        )
        val mask = computeFlagsMask(usageTracking, inboxEnabled, aiEnabled)
        val payload = CompactJsonBuilder()
            .putBoolAsDigit("usage", usageTracking)
            .putBoolAsDigit("inbox", inboxEnabled)
            .putBoolAsDigit("ai", inboxEnabled && aiEnabled)
            .putString("trigger", trigger)
            .build()

        ioScope.launch {
            runCatching {
                ExperimentDatabase.getDatabase(app).experimentEventDao().insertEvent(
                    ExperimentEventEntity(
                        timestampMs = switchedAtMs,
                        elapsedRealtimeMs = SystemClock.elapsedRealtime(),
                        stageSnapshot = stage,
                        flagsMask = mask,
                        eventType = ExperimentEventType.STAGE_SWITCH,
                        payloadJson = payload
                    )
                )
            }
        }
    }

    fun recordHealthEvent(kind: String, trigger: String = kind) {
        val app = appRef ?: return
        if (!isTelemetryEnabled) return
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val stage = currentStageLabel()
        val mask = computeFlagsMask()

        ioScope.launch {
            runCatching {
                val env = UsageStatsCollector.captureEnvironmentSnapshot(app)
                val entity = UsageStatsCollector.buildHealthEventEntity(
                    nowWallMs = nowWall,
                    nowElapsedMs = nowElapsed,
                    stageSnapshot = stage,
                    flagsMask = mask,
                    kind = kind,
                    trigger = trigger,
                    env = env
                )
                ExperimentDatabase.getDatabase(app).experimentEventDao().insertEvent(entity)
            }
        }
    }

    // =========================================================================
    // 2. 零轮询 UsageStats 增量捎带同步
    // =========================================================================

    fun triggerPiggybackUsageSync(triggerReason: String, force: Boolean = false) {
        val app = appRef ?: return
        if (!isTelemetryEnabled) return
        if (!force && UsageStatsCollector.isQuickCooldownActive()) return

        ioScope.launch {
            runCatching {
                UsageStatsCollector.syncIncrementalIfDue(
                    context = app,
                    dao = ExperimentDatabase.getDatabase(app).experimentEventDao(),
                    stageSnapshot = currentStageLabel(),
                    flagsMask = computeFlagsMask(),
                    triggerReason = triggerReason,
                    force = force
                )
            }.onFailure { err ->
                Log.w(TAG, "捎带同步 UsageStats 跳过: ${err.message}")
            }
        }
    }

    fun onUsagePermissionGranted() {
        triggerPiggybackUsageSync(triggerReason = "PERMISSION_GRANTED_IMMEDIATE", force = true)
    }

    suspend fun forceFlushBeforeExport() {
        val app = appRef ?: return
        if (!isTelemetryEnabled) return
        runCatching {
            UsageStatsCollector.syncIncrementalIfDue(
                context = app,
                dao = ExperimentDatabase.getDatabase(app).experimentEventDao(),
                stageSnapshot = currentStageLabel(),
                flagsMask = computeFlagsMask(),
                triggerReason = "PRE_EXPORT_FLUSH",
                force = true
            )
        }
    }

    // =========================================================================
    // 3. 系统通知到达与状态栏消失全周期黑匣子追踪（阶段 A / B / C 通采，零文本原文）
    // =========================================================================

    /**
     * 阶段 A（不入 `messages` 表时）轻量级 15s 内存网关防重锁，过滤国产 ROM 双通道同秒重复广播
     */
    fun shouldSkipDuplicateInStageA(
        sessionId: String,
        senderName: String,
        content: String,
        postTime: Long
    ): Boolean {
        val fingerprint = "$sessionId|${senderName.trim().hashCode()}|${content.trim().hashCode()}"
        synchronized(stageAGatewayDedupLock) {
            val prevTime = stageARecentFingerprintMap[fingerprint]
            if (prevTime != null && kotlin.math.abs(postTime - prevTime) <= STAGE_A_GATEWAY_DEDUP_WINDOW_MS) {
                return true
            }
            stageARecentFingerprintMap[fingerprint] = postTime
            return false
        }
    }

    fun recordNotificationPosted(
        systemKey: String,
        cleanMessage: InboxMessage,
        resolvedSessionId: String,
        productMessageId: Long?,
        isScreenOnAtArrival: Boolean,
        osChannelImportance: Int,
        receivedWallMs: Long = System.currentTimeMillis(),
        isLocalResync: Boolean = cleanMessage.isLocalResync
    ) {
        val app = appRef ?: return
        if (!isTelemetryEnabled) return
        val nowElapsed = SystemClock.elapsedRealtime()
        val stage = currentStageLabel()
        val mask = computeFlagsMask()

        ioScope.launch {
            runCatching {
                val salt = app.userPreferenceSettings.getOrCreateStudyAnonymizationSalt()
                val sessionToken = ExperimentDataExporter.computeHmacToken(
                    salt = salt,
                    domain = "SESSION",
                    rawValue = resolvedSessionId,
                    tokenPrefix = "SES"
                )
                val groupToken = cleanMessage.groupName
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { g ->
                        ExperimentDataExporter.computeHmacToken(
                            salt = salt,
                            domain = "GROUP",
                            rawValue = "${cleanMessage.packageName.lowercase(Locale.ROOT)}::${g.lowercase(Locale.ROOT)}",
                            tokenPrefix = "GRP"
                        )
                    }
                val senderToken = cleanMessage.senderName
                    .trim()
                    .takeIf { it.isNotEmpty() }
                    ?.let { s ->
                        ExperimentDataExporter.computeHmacToken(
                            salt = salt,
                            domain = "SENDER",
                            rawValue = "${cleanMessage.packageName.lowercase(Locale.ROOT)}::${s.lowercase(Locale.ROOT)}",
                            tokenPrefix = "SND"
                        )
                    }
                val sysKeyHash = ExperimentDataExporter.computeHmacToken(
                    salt = salt,
                    domain = "SYSKEY",
                    rawValue = systemKey,
                    tokenPrefix = "KEY"
                )

                synchronized(activeShadeLock) {
                    activeShadeBySystemKey[systemKey] = ActiveShadeTrace(
                        sessionToken = sessionToken,
                        sysKeyHash = sysKeyHash,
                        postTime = cleanMessage.postTime,
                        productMessageId = productMessageId
                    )
                }

                val isRedacted = PrivacyRedactionDetector.isRedactedMessage(cleanMessage)
                val marker = cleanMessage.senderId.orEmpty()
                val trackType = when {
                    isRedacted -> "PRIVACY_REDACTED"
                    FeedAndServiceParser.isFeedPushTrack(marker) -> "FEED_PUSH"
                    SmsParser.isSmsPromoPushTrack(marker) -> "SMS_PROMO_PUSH"
                    EmailParser.isEmailPackage(cleanMessage.packageName) ||
                        marker.startsWith(EmailParser.MAIL_ROOT_MARKER_PREFIX) ||
                        marker.startsWith(EmailParser.MAIL_REPLY_MARKER_PREFIX) -> "MAIL_THREAD"
                    else -> "CONV"
                }
                val combinedText = "${cleanMessage.title} ${cleanMessage.content}"
                val hasSuspectedCode = !isRedacted && (
                    InstantNotificationDetector.extractNumericOtpCode(combinedText) != null ||
                        InstantNotificationDetector.extractParcelPickupCode(combinedText) != null
                    )
                val titleChars = if (isRedacted) 0 else cleanMessage.title.trim().length
                val bodyChars = if (isRedacted) 0 else cleanMessage.content.trim().length
                val env = UsageStatsCollector.captureEnvironmentSnapshot(app)

                val payload = CompactJsonBuilder()
                    .putString("sysKeyHash", sysKeyHash)
                    .putLong("msgId", productMessageId)
                    .putLong("receivedWallMs", receivedWallMs)
                    .putBoolAsDigit("localResync", isLocalResync)
                    .putInt("cat", cleanMessage.appCategory)
                    .putInt("msgType", cleanMessage.messageType)
                    .putString("track", trackType)
                    .putString("groupToken", groupToken)
                    .putString("senderToken", senderToken)
                    .putBoolAsDigit("mentioned", cleanMessage.isMentioned)
                    .putInt("attach", cleanMessage.attachmentType)
                    .putBoolAsDigit("hasCode", hasSuspectedCode)
                    .putBoolAsDigit("redacted", isRedacted)
                    .putInt("titleChars", titleChars)
                    .putInt("bodyChars", bodyChars)
                    .putBoolAsDigit("screenOn", isScreenOnAtArrival)
                    .putBoolAsDigit("unlocked", env.isDeviceUnlocked)
                    .putInt("importance", osChannelImportance.takeIf { it >= 0 })
                    .putInt("audioMode", env.audioMode)
                    .build()

                ExperimentDatabase.getDatabase(app).experimentEventDao().insertEvent(
                    ExperimentEventEntity(
                        timestampMs = cleanMessage.postTime,
                        elapsedRealtimeMs = nowElapsed,
                        stageSnapshot = stage,
                        flagsMask = mask,
                        eventType = ExperimentEventType.NOTIF_POSTED,
                        packageName = cleanMessage.packageName,
                        sessionToken = sessionToken,
                        dedupKey = null,
                        payloadJson = payload
                    )
                )
            }
        }
    }

    fun markSystemKeyAutoSuppressed(systemKey: String) {
        if (systemKey.isBlank()) return
        synchronized(suppressedLock) {
            autoSuppressedKeyTimestampMap[systemKey] = SystemClock.elapsedRealtime()
        }
    }

    internal fun consumeAutoSuppressedFlag(systemKey: String): Boolean {
        if (systemKey.isBlank()) return false
        synchronized(suppressedLock) {
            return autoSuppressedKeyTimestampMap.remove(systemKey) != null
        }
    }

    fun recordNotificationRemoved(
        packageName: String,
        systemKey: String,
        rawOsReason: Int,
        notifPostTimeMs: Long? = null
    ) {
        val app = appRef ?: return
        val wasAutoSuppressed = consumeAutoSuppressedFlag(systemKey)
        if (!isTelemetryEnabled) return

        val removedWallMs = System.currentTimeMillis()
        val removedElapsedMs = SystemClock.elapsedRealtime()
        val stage = currentStageLabel()
        val mask = computeFlagsMask()
        val effectiveReason = OsRemoveReasonCode.resolveEffectiveReason(
            rawOsReason = rawOsReason,
            wasMarkedAutoSuppressed = wasAutoSuppressed
        )

        val cachedTrace = synchronized(activeShadeLock) {
            activeShadeBySystemKey.remove(systemKey)
        }

        ioScope.launch {
            runCatching {
                val salt = app.userPreferenceSettings.getOrCreateStudyAnonymizationSalt()
                val sysKeyHash = cachedTrace?.sysKeyHash ?: ExperimentDataExporter.computeHmacToken(
                    salt = salt,
                    domain = "SYSKEY",
                    rawValue = systemKey,
                    tokenPrefix = "KEY"
                )
                val resolvedPostTimeMs = cachedTrace?.postTime ?: notifPostTimeMs?.takeIf { it > 0L }
                val shadeLifeMs = resolvedPostTimeMs
                    ?.let { (removedWallMs - it).coerceAtLeast(0L) }

                val payload = CompactJsonBuilder()
                    .putString("sysKeyHash", sysKeyHash)
                    .putLong("msgId", cachedTrace?.productMessageId)
                    .putLong("notifPostTimeMs", resolvedPostTimeMs)
                    .putInt("reason", effectiveReason)
                    .putString("reasonLabel", OsRemoveReasonCode.toLabel(effectiveReason))
                    .putInt("rawOsReason", rawOsReason)
                    .putBoolAsDigit("autoSuppressed", effectiveReason == OsRemoveReasonCode.INBOXZERO_AUTO_SUPPRESSED)
                    .putLong("lifeMs", shadeLifeMs)
                    .build()

                ExperimentDatabase.getDatabase(app).experimentEventDao().insertEvent(
                    ExperimentEventEntity(
                        timestampMs = removedWallMs,
                        elapsedRealtimeMs = removedElapsedMs,
                        stageSnapshot = stage,
                        flagsMask = mask,
                        eventType = ExperimentEventType.NOTIF_REMOVED,
                        packageName = packageName,
                        sessionToken = cachedTrace?.sessionToken,
                        dedupKey = null,
                        payloadJson = payload
                    )
                )
            }
        }
    }

    // =========================================================================
    // 4. 看板访问批次 (Visit Episode) 与卡片微观双态停留 / 动作打点
    // =========================================================================

    fun recordInboxVisitOpen(
        visitId: String,
        activeSessions: Int,
        unreadSessions: Int,
        foldedSessions: Int,
        expiredAuthSessions: Int
    ) {
        val app = appRef ?: return
        if (!isTelemetryEnabled) return
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val stage = currentStageLabel()
        val mask = computeFlagsMask()

        ioScope.launch {
            runCatching {
                val env = UsageStatsCollector.captureEnvironmentSnapshot(app)
                val payload = CompactJsonBuilder()
                    .putString("visitId", visitId)
                    .putInt("activeSessions", activeSessions)
                    .putInt("unreadSessions", unreadSessions)
                    .putInt("foldedSessions", foldedSessions)
                    .putInt("expiredAuth", expiredAuthSessions)
                    .putInt("audioMode", env.audioMode)
                    .putBoolAsDigit("charging", env.isCharging)
                    .build()

                ExperimentDatabase.getDatabase(app).experimentEventDao().insertEvent(
                    ExperimentEventEntity(
                        timestampMs = nowWall,
                        elapsedRealtimeMs = nowElapsed,
                        stageSnapshot = stage,
                        flagsMask = mask,
                        eventType = ExperimentEventType.INBOX_VISIT_OPEN,
                        payloadJson = payload
                    )
                )
            }
        }
    }

    fun recordInboxVisitClose(
        visitId: String,
        activeDurationMs: Long,
        rawDurationMs: Long,
        activeSessionsAtClose: Int,
        unreadSessionsAtClose: Int,
        foldedSessionsAtClose: Int,
        jumpedExternal: Boolean
    ) {
        val app = appRef ?: return
        if (!isTelemetryEnabled) return
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val stage = currentStageLabel()
        val mask = computeFlagsMask()

        ioScope.launch {
            runCatching {
                val payload = CompactJsonBuilder()
                    .putString("visitId", visitId)
                    .putLong("activeDurationMs", activeDurationMs.coerceAtLeast(0L))
                    .putLong("rawDurationMs", rawDurationMs.coerceAtLeast(0L))
                    .putInt("activeSessions", activeSessionsAtClose)
                    .putInt("unreadSessions", unreadSessionsAtClose)
                    .putInt("foldedSessions", foldedSessionsAtClose)
                    .putBoolAsDigit("jumpedExternal", jumpedExternal)
                    .build()

                ExperimentDatabase.getDatabase(app).experimentEventDao().insertEvent(
                    ExperimentEventEntity(
                        timestampMs = nowWall,
                        elapsedRealtimeMs = nowElapsed,
                        stageSnapshot = stage,
                        flagsMask = mask,
                        eventType = ExperimentEventType.INBOX_VISIT_CLOSE,
                        payloadJson = payload
                    )
                )
            }
        }
    }

    fun recordCardDwellBatch(
        visitId: String,
        packageBySessionId: Map<String, String>,
        zoneBySessionId: Map<String, String> = emptyMap(),
        collapsedGlanceBySession: Map<String, Long>,
        expandedReadBySession: Map<String, Long>,
        rawVisibleBySession: Map<String, Long>
    ) {
        val app = appRef ?: return
        if (!isTelemetryEnabled) return
        val allSessionIds = LinkedHashSet<String>().apply {
            addAll(collapsedGlanceBySession.keys)
            addAll(expandedReadBySession.keys)
            addAll(rawVisibleBySession.keys)
        }
        if (allSessionIds.isEmpty()) return

        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val stage = currentStageLabel()
        val mask = computeFlagsMask()

        ioScope.launch {
            runCatching {
                val salt = app.userPreferenceSettings.getOrCreateStudyAnonymizationSalt()
                val batch = ArrayList<ExperimentEventEntity>(allSessionIds.size)

                for (sid in allSessionIds) {
                    val glance = (collapsedGlanceBySession[sid] ?: 0L).coerceAtLeast(0L)
                    val expanded = (expandedReadBySession[sid] ?: 0L).coerceAtLeast(0L)
                    val rawVis = (rawVisibleBySession[sid] ?: 0L).coerceAtLeast(glance + expanded)
                    if (glance <= 0L && expanded <= 0L && rawVis <= 0L) continue

                    val sessionToken = ExperimentDataExporter.computeHmacToken(
                        salt = salt,
                        domain = "SESSION",
                        rawValue = sid,
                        tokenPrefix = "SES"
                    )
                    val payload = CompactJsonBuilder()
                        .putString("visitId", visitId)
                        .putString("zone", zoneBySessionId[sid])
                        .putLong("collapsedGlanceMs", glance)
                        .putLong("expandedReadMs", expanded)
                        .putLong("rawVisibleMs", rawVis)
                        .build()

                    batch.add(
                        ExperimentEventEntity(
                            timestampMs = nowWall,
                            elapsedRealtimeMs = nowElapsed,
                            stageSnapshot = stage,
                            flagsMask = mask,
                            eventType = ExperimentEventType.CARD_DWELL,
                            packageName = packageBySessionId[sid],
                            sessionToken = sessionToken,
                            payloadJson = payload
                        )
                    )
                }

                if (batch.isNotEmpty()) {
                    ExperimentDatabase.getDatabase(app).experimentEventDao()
                        .insertEventsIgnoreDuplicates(batch)
                }
            }
        }
    }

    fun recordCardAction(
        visitId: String?,
        action: String,
        sessionId: String? = null,
        packageName: String? = null,
        messageCount: Int? = null,
        isRedundantExpand: Boolean? = null,
        singleExpandStayMs: Long? = null,
        batchAffectedCount: Int? = null,
        zone: String? = null,
        extraTag: String? = null
    ) {
        val app = appRef ?: return
        if (!isTelemetryEnabled) return
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val stage = currentStageLabel()
        val mask = computeFlagsMask()

        ioScope.launch {
            runCatching {
                val sessionToken = sessionId?.takeIf { it.isNotBlank() }?.let { sid ->
                    val salt = app.userPreferenceSettings.getOrCreateStudyAnonymizationSalt()
                    ExperimentDataExporter.computeHmacToken(
                        salt = salt,
                        domain = "SESSION",
                        rawValue = sid,
                        tokenPrefix = "SES"
                    )
                }
                val payload = CompactJsonBuilder()
                    .putString("visitId", visitId)
                    .putString("action", action)
                    .putString("zone", zone)
                    .putInt("msgCount", messageCount)
                    .putBoolAsDigit("redundantExpand", isRedundantExpand)
                    .putLong("expandStayMs", singleExpandStayMs)
                    .putInt("batchCount", batchAffectedCount)
                    .putString("extra", extraTag)
                    .build()

                ExperimentDatabase.getDatabase(app).experimentEventDao().insertEvent(
                    ExperimentEventEntity(
                        timestampMs = nowWall,
                        elapsedRealtimeMs = nowElapsed,
                        stageSnapshot = stage,
                        flagsMask = mask,
                        eventType = ExperimentEventType.CARD_ACTION,
                        packageName = packageName,
                        sessionToken = sessionToken,
                        payloadJson = payload
                    )
                )
            }
        }
    }
}
