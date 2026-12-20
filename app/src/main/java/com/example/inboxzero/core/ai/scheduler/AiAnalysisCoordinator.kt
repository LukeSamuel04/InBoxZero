package com.example.inboxzero.core.ai.scheduler

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.util.Log
import com.example.inboxzero.core.ai.client.OpenAiCompatibleClient
import com.example.inboxzero.core.ai.config.AiConfigProvider
import com.example.inboxzero.core.ai.pipeline.UrgencyScoringPipeline
import com.example.inboxzero.core.ai.rules.InstantNotificationDetector
import com.example.inboxzero.core.ai.rules.LocalRuleScoringEngine
import com.example.inboxzero.core.ai.rules.RuleEngineEvaluator
import com.example.inboxzero.core.notificationlistening.parser.PrivacyRedactionDetector
import com.example.inboxzero.core.notificationlistening.service.NotificationInterceptService
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.repository.MessageRepository
import com.example.inboxzero.data.repository.RuleRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
 * 动态可伸缩云端并发闸门：
 * 实时遵循 [com.example.inboxzero.core.ai.adapter.ApiModelRequestAdapter] 的 AIMD 并发窗口（1..6 路），
 * 无需重启 App 即可在免费低并发与商业高并发之间平滑扩缩容。
 */
internal class DynamicConcurrencyGate {
    private val mutex = Mutex()
    private var inFlightCount = 0
    private val waitQueue = ArrayDeque<CompletableDeferred<Unit>>()

    suspend fun <T> withDynamicPermit(
        limitProvider: () -> Int,
        block: suspend () -> T
    ): T {
        acquire(limitProvider)
        return try {
            block()
        } finally {
            release(limitProvider)
        }
    }

    private suspend fun acquire(limitProvider: () -> Int) {
        var waiter: CompletableDeferred<Unit>? = null
        mutex.withLock {
            val limit = limitProvider().coerceAtLeast(1)
            if (inFlightCount < limit && waitQueue.isEmpty()) {
                inFlightCount++
            } else {
                waiter = CompletableDeferred<Unit>().also { waitQueue.addLast(it) }
            }
        }
        if (waiter != null) {
            try {
                waiter!!.await()
            } catch (cancelled: Throwable) {
                mutex.withLock {
                    val removed = waitQueue.remove(waiter)
                    if (!removed && waiter!!.isCompleted) {
                        inFlightCount = (inFlightCount - 1).coerceAtLeast(0)
                        wakeUpNextEligibleLocked(limitProvider().coerceAtLeast(1))
                    }
                }
                throw cancelled
            }
        }
    }

    private suspend fun release(limitProvider: () -> Int) {
        mutex.withLock {
            inFlightCount = (inFlightCount - 1).coerceAtLeast(0)
            wakeUpNextEligibleLocked(limitProvider().coerceAtLeast(1))
        }
    }

    private fun wakeUpNextEligibleLocked(currentLimit: Int) {
        while (inFlightCount < currentLimit && waitQueue.isNotEmpty()) {
            val next = waitQueue.removeFirst()
            if (next.complete(Unit)) {
                inFlightCount++
            }
        }
    }
}

/**
 * AI 异步防抖、前置硬黑名单短路与断网恢复调度中枢 (AI Analysis Coordinator)
 *
 * 核心机制：
 * 1. 阶段 1 硬黑名单 `0ms` 前置短路：命中黑名单联系人/群组/应用且无短效登录验证信号时，0ms 本地直通 `status = 2, score = 10`；
 * 2. 分层动态防抖 + 白名单快车道：系统通知 0ms、@我 / 显式白名单 <=1.5s 快车道、私聊 2.5s、工作群 4.5s、闲聊群 9.0s（18s 封顶防饿死）；
 * 3. 规则变更 0-Token 即时重算：增删改开关任何规则时，毫秒级无损刷新看板存量活跃会话总分，取消静默立即还原 `aiScore`；
 * 4. 联网静默恢复 (`NetworkCallback` + 算力端点切换监听)：自动挑出最近 30 分钟内未归档的 `status = 3` 降级会话原地静默补评。
 */
class AiAnalysisCoordinator(
    private val repository: MessageRepository,
    private val configProvider: AiConfigProvider,
    private val userPreferenceSettings: UserPreferenceSettings,
    private val ruleRepository: RuleRepository? = null,
    private val appContext: Context? = null,
    val sharedClient: OpenAiCompatibleClient = OpenAiCompatibleClient(
        requestAdapter = configProvider.requestAdapter,
        responseSanitizer = configProvider.responseSanitizer,
        tierProber = configProvider.tierProber
    ),
    private val pipeline: UrgencyScoringPipeline = UrgencyScoringPipeline(
        repository = repository,
        configProvider = configProvider,
        userPreferenceSettings = userPreferenceSettings,
        ruleRepository = ruleRepository,
        llmClient = sharedClient
    )
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val timerMutex = Mutex()
    private val rescoreMutex = Mutex()
    private val inFlightMutex = Mutex()
    private val pendingTimers = HashMap<String, SessionDebounceTicket>()
    private val inFlightSessions = HashSet<String>()
    private val pendingFollowUpSessions = HashSet<String>()
    private val validatedNetworksLock = Any()
    private val validatedNetworks = HashSet<Network>()

    private val localGpuSemaphore = Semaphore(permits = 1)
    private val cloudDynamicGate = DynamicConcurrencyGate()

    @Volatile
    private var networkRecoveryJob: Job? = null

    @Volatile
    private var isNetworkCallbackRegistered = false

    @Volatile
    private var lastForegroundSweepElapsedMs: Long = 0L

    private data class SessionDebounceTicket(
        val firstQueuedElapsedMs: Long,
        var scheduledJob: Job
    )

    fun start() {
        registerConnectivityRecoveryObserver()

        scope.launch {
            userPreferenceSettings.isAiEngineEnabled.collectLatest { enabled ->
                if (enabled) {
                    val enqueuedUnscored = repository.enqueueAllUnscoredActiveMessagesForAi()
                    if (enqueuedUnscored > 0) {
                        Log.i(TAG, "✨ AI 引擎开启，已将主看板 $enqueuedUnscored 条未归档无分留存消息排入自动补评队列")
                    }
                    onRulesOrSessionOverrideChanged(targetSessionId = null)
                    sweepPendingDatabaseQueue()
                    sweepRecentDegradedSessions()
                } else {
                    cancelAllPendingTimers()
                }
            }
        }

        // 当用户从“未配置端点”切换/保存了新的云端或局域网有效端点时，自动补评待处理与近期降级会话
        scope.launch {
            combine(
                userPreferenceSettings.selectedEndpointChannel,
                userPreferenceSettings.activeCloudProfileId,
                userPreferenceSettings.savedLanBaseUrl,
                userPreferenceSettings.selectedLanModel
            ) { channel, cloudId, lanUrl, lanModel ->
                "$channel|$cloudId|$lanUrl|$lanModel"
            }
                .distinctUntilChanged()
                .collectLatest {
                    if (userPreferenceSettings.isAiEngineEnabled.value &&
                        !configProvider.currentEndpointConfig().isUnconfiguredSentinel
                    ) {
                        delay(400L)
                        sweepPendingDatabaseQueue()
                        sweepRecentDegradedSessions()
                    }
                }
        }

        // 当用户切换「自动折叠严格度 (0.94 / 0.90 / 0.85 / 0.75)」时，0-Token 即时重算存量活跃会话的折叠状态
        scope.launch {
            var isInitialEmission = true
            userPreferenceSettings.thresholdIndex.collectLatest {
                if (isInitialEmission) {
                    isInitialEmission = false
                    return@collectLatest
                }
                onRulesOrSessionOverrideChanged(targetSessionId = null)
            }
        }

        // 当用户在设置页调整离线策略、联网补评时间范围或单次补评上限时，若当前已在线则立即触发补评
        scope.launch {
            var isInitialRecoveryEmission = true
            combine(
                userPreferenceSettings.offlineFallbackMode,
                userPreferenceSettings.degradedRecoveryWindow,
                userPreferenceSettings.degradedRecoveryBatchLimit
            ) { mode, window, limit ->
                "${mode.name}|${window.name}|${limit.name}"
            }
                .distinctUntilChanged()
                .collectLatest {
                    if (isInitialRecoveryEmission) {
                        isInitialRecoveryEmission = false
                        return@collectLatest
                    }
                    if (userPreferenceSettings.isAiEngineEnabled.value &&
                        !configProvider.currentEndpointConfig().isUnconfiguredSentinel
                    ) {
                        delay(300L)
                        sweepPendingDatabaseQueue()
                        sweepRecentDegradedSessions()
                    }
                }
        }
    }

    /**
     * App 回到前台时执行的节流唤醒检查（60 秒冷却）：
     * 兜底国产系统后台冻结网络回调或国际漫游延迟鉴权后遗留的待处理/降级会话。
     */
    fun onAppForegrounded() {
        if (!userPreferenceSettings.isAiEngineEnabled.value) return
        if (configProvider.currentEndpointConfig().isUnconfiguredSentinel) return

        val nowElapsed = SystemClock.elapsedRealtime()
        val prev = lastForegroundSweepElapsedMs
        if (prev != 0L && nowElapsed - prev < FOREGROUND_RECOVERY_COOLDOWN_MS) return
        lastForegroundSweepElapsedMs = nowElapsed

        scope.launch {
            sweepPendingDatabaseQueue()
            sweepRecentDegradedSessions()
        }
    }

    fun onNewPendingMessage(sessionId: String, message: InboxMessage) {
        if (!userPreferenceSettings.isAiEngineEnabled.value) return

        scope.launch {
            val hasInstantSignal = InstantNotificationDetector.hasSuspectedAuthSignal(
                packageName = message.packageName,
                title = message.title,
                content = message.content
            )

            val enabledRules = ruleRepository?.getEnabledRulesSnapshot().orEmpty()
            var isExplicitWhitelisted = false

            if (enabledRules.isNotEmpty()) {
                val recentChrono = repository.getRecentSessionMessages(sessionId = sessionId, limit = 6)
                    .sortedBy { it.postTime }
                if (recentChrono.isNotEmpty()) {
                    val ruleMatch = RuleEngineEvaluator.matchSessionRules(
                        chronologicalMessages = recentChrono,
                        enabledRules = enabledRules
                    )
                    // 阶段 1：硬来源黑名单（联系人/群组/整包应用）0ms 前置短路拦截（短效登录验证码除外）
                    if (ruleMatch.shouldShortCircuitHardBlacklist && !hasInstantSignal) {
                        cancelPendingTimerForSession(sessionId)
                        repository.shortCircuitPendingSessionByRule(
                            sessionId = sessionId,
                            score = RuleEngineEvaluator.HARD_BLACKLIST_SCORE,
                            poissonScore = 0
                        )
                        val safeToDismiss = recentChrono.none { row ->
                            row.senderInfo.isMentioned ||
                                PrivacyRedactionDetector.isRedactedEntity(row) ||
                                row.interactionState.isUserPromoted ||
                                row.feedbackRecord.userFeedbackState == 2
                        }
                        if (safeToDismiss) {
                            NotificationInterceptService.dismissFoldedNoiseFromShadeIfPresent(
                                recentChrono.map { it.systemKey }
                            )
                        }
                        Log.i(
                            TAG,
                            "🛑 [0ms 硬黑名单前置短路] 会话 [$sessionId] 命中来源静默规则，免调大模型直通 10 分"
                        )
                        return@launch
                    }
                    isExplicitWhitelisted = ruleMatch.hasExplicitWhitelistHit
                }
            }

            val isRedactedPlaceholder = PrivacyRedactionDetector.isRedactedMessage(message)
            val policy = configProvider.debouncePolicy
            val baseDelayMs = if (isRedactedPlaceholder) {
                0L
            } else {
                policy.computeDebounceMillis(
                    messageType = message.messageType,
                    appCategory = AppCategory.fromCode(message.appCategory),
                    isMentioned = message.isMentioned,
                    hasInstantSignal = hasInstantSignal
                )
            }
            val requestedDelayMs = if (isExplicitWhitelisted && !hasInstantSignal) {
                minOf(baseDelayMs, WHITELIST_FAST_TRACK_MAX_DELAY_MS)
            } else {
                baseDelayMs
            }

            scheduleSessionWithDebounce(
                sessionId = sessionId,
                requestedDelayMs = requestedDelayMs,
                maxWaitCapMs = policy.maxWaitCapMs
            )
        }
    }

    /**
     * 当黑白名单规则发生增删改开关，或用户在单张卡片撤销手动滑块改判时，
     * 在后台对存量未归档活跃会话执行 0-Token 毫秒级无损重算。
     */
    fun onRulesOrSessionOverrideChanged(targetSessionId: String? = null) {
        if (!userPreferenceSettings.isAiEngineEnabled.value) return

        scope.launch {
            rescoreMutex.withLock {
                val enabledRules = ruleRepository?.getEnabledRulesSnapshot().orEmpty()
                val activeSnapshot = if (targetSessionId != null) {
                    repository.getRecentSessionMessages(targetSessionId, limit = 30)
                        .sortedBy { it.postTime }
                } else {
                    repository.getAllActiveMessagesSnapshot()
                }
                if (activeSnapshot.isEmpty()) return@withLock

                val nowMillis = System.currentTimeMillis()
                val recoveryWindowMs = currentRecoveryWindowMillis()
                val recoveryBatchCap = currentRecoveryBatchLimit()
                val grouped = activeSnapshot.groupBy { it.sessionId }
                val freshEvalCandidates = ArrayList<Pair<String, Long>>()

                for ((sessionId, chronologicalMsgs) in grouped) {
                    val latest = chronologicalMsgs.last()
                    val sessionMsgType = when {
                        chronologicalMsgs.any { it.senderInfo.messageType == 2 } -> 2
                        chronologicalMsgs.all { it.senderInfo.messageType == 3 } -> 3
                        else -> 1
                    }
                    val effectiveGroupName = chronologicalMsgs
                        .lastOrNull { !it.senderInfo.groupName.isNullOrBlank() }
                        ?.senderInfo
                        ?.groupName
                    val clampedCategory = AppCategory.clampSessionCategoryByTopology(
                        packageName = latest.packageName,
                        sessionMessageType = sessionMsgType,
                        candidateCategory = AppCategory.fromCode(latest.appCategory),
                        title = latest.title,
                        senderName = latest.senderInfo.senderName,
                        groupName = effectiveGroupName
                    )
                    if (chronologicalMsgs.any { it.appCategory != clampedCategory.code }) {
                        repository.syncActiveSessionCategory(
                            sessionId = sessionId,
                            categoryCode = clampedCategory.code
                        )
                    }

                    // 若当前正处于待处理防抖队列 (status == 0) 且刚被加入硬来源黑名单，立即取消计时并 0ms 短路
                    if (latest.aiMetadata.aiProcessStatus == 0) {
                        val hasAuth = InstantNotificationDetector.hasSuspectedAuthSignal(
                            packageName = latest.packageName,
                            title = latest.title,
                            content = latest.content
                        )
                        val match = RuleEngineEvaluator.matchSessionRules(chronologicalMsgs, enabledRules)
                        if (match.shouldShortCircuitHardBlacklist && !hasAuth) {
                            cancelPendingTimerForSession(sessionId)
                            repository.shortCircuitPendingSessionByRule(
                                sessionId = sessionId,
                                score = RuleEngineEvaluator.HARD_BLACKLIST_SCORE,
                                poissonScore = 0
                            )
                        }
                        continue
                    }

                    val recent3m = chronologicalMsgs.count {
                        latest.postTime - it.postTime <= LocalRuleScoringEngine.BURST_WINDOW_MILLIS
                    }
                    val currentSpamCutoff = userPreferenceSettings.getCurrentSpamFoldThreshold()
                    val outcome = RuleEngineEvaluator.recomputeExistingSessionScore(
                        chronologicalMessages = chronologicalMsgs,
                        recentCountIn3m = recent3m,
                        enabledRules = enabledRules,
                        nowMillis = nowMillis,
                        spamFoldThreshold = currentSpamCutoff
                    ) ?: continue

                    val prevMeta = latest.aiMetadata
                    val scoreChanged = outcome.updatedUrgencyScore != prevMeta.urgencyScore ||
                        outcome.updatedRuleScore != prevMeta.ruleScore ||
                        outcome.updatedStatus != prevMeta.aiProcessStatus

                    if (scoreChanged) {
                        repository.updateActiveSessionRescoredResult(
                            sessionId = sessionId,
                            status = outcome.updatedStatus,
                            finalScore = outcome.updatedUrgencyScore,
                            ruleScore = outcome.updatedRuleScore
                        )
                    }

                    if (outcome.needsFreshAiEvaluation &&
                        nowMillis - latest.postTime <= recoveryWindowMs
                    ) {
                        freshEvalCandidates.add(sessionId to latest.postTime)
                    }
                }

                if (freshEvalCandidates.isNotEmpty() &&
                    !configProvider.currentEndpointConfig().isUnconfiguredSentinel
                ) {
                    val prioritizedIds = freshEvalCandidates
                        .sortedByDescending { it.second }
                        .take(recoveryBatchCap)
                        .map { it.first }
                    prioritizedIds.forEachIndexed { index, sid ->
                        scope.launch {
                            if (index > 0) {
                                delay(index * 450L)
                            }
                            dispatchToPipeline(sessionId = sid, allowReevaluatingDegraded = true)
                        }
                    }
                }
            }
        }
    }

    suspend fun sweepPendingDatabaseQueue() {
        if (!userPreferenceSettings.isAiEngineEnabled.value) return

        val pendingEntities = repository.getPendingAiMessages()
        if (pendingEntities.isEmpty()) return

        val enabledRules = ruleRepository?.getEnabledRulesSnapshot().orEmpty()
        val grouped = pendingEntities.groupBy { it.sessionId }
        val orderedEntries = grouped.entries.sortedByDescending { (_, msgs) ->
            msgs.maxOfOrNull { it.postTime } ?: 0L
        }
        Log.i(TAG, "🔍 扫描发现 ${pendingEntities.size} 条待处理消息（归属 ${orderedEntries.size} 个会话），按最新优先排入推理队列")

        orderedEntries.forEach { (sessionId, sessionMsgs) ->
            val chronological = sessionMsgs.sortedBy { it.postTime }
            val hasAuth = chronological.any { msg ->
                InstantNotificationDetector.hasSuspectedAuthSignal(
                    packageName = msg.packageName,
                    title = msg.title,
                    content = msg.content
                )
            }
            if (enabledRules.isNotEmpty() && !hasAuth) {
                val match = RuleEngineEvaluator.matchSessionRules(chronological, enabledRules)
                if (match.shouldShortCircuitHardBlacklist) {
                    repository.shortCircuitPendingSessionByRule(
                        sessionId = sessionId,
                        score = RuleEngineEvaluator.HARD_BLACKLIST_SCORE,
                        poissonScore = 0
                    )
                    val safeToDismiss = chronological.none { row ->
                        row.senderInfo.isMentioned ||
                            PrivacyRedactionDetector.isRedactedEntity(row) ||
                            row.interactionState.isUserPromoted ||
                            row.feedbackRecord.userFeedbackState == 2
                    }
                    if (safeToDismiss) {
                        NotificationInterceptService.dismissFoldedNoiseFromShadeIfPresent(
                            chronological.map { it.systemKey }
                        )
                    }
                    return@forEach
                }
            }

            val isFastTrack = hasAuth || chronological.any { it.senderInfo.messageType == 3 }
            val sweepDelay = if (isFastTrack) 200L else 1_200L
            scheduleSessionWithDebounce(
                sessionId = sessionId,
                requestedDelayMs = sweepDelay,
                maxWaitCapMs = configProvider.debouncePolicy.maxWaitCapMs
            )
        }
    }

    private fun currentRecoveryWindowMillis(): Long =
        userPreferenceSettings.degradedRecoveryWindow.value.durationMillis

    private fun currentRecoveryBatchLimit(): Int =
        userPreferenceSettings.degradedRecoveryBatchLimit.value.limit

    /**
     * 网络恢复、真联网鉴权通过或切换有效算力端点后：
     * 按用户设定的补评时间范围（6h / 12h / 24h）与单次数量上限（15 / 25 / 50 个会话），
     * 按最新消息优先挑出主看板未归档的 `status = 3` 降级会话原地静默补评。
     */
    suspend fun sweepRecentDegradedSessions(
        windowMillis: Long = currentRecoveryWindowMillis(),
        batchLimit: Int = currentRecoveryBatchLimit()
    ) {
        if (!userPreferenceSettings.isAiEngineEnabled.value) return
        if (configProvider.currentEndpointConfig().isUnconfiguredSentinel) return

        val sinceMillis = System.currentTimeMillis() - windowMillis
        val degradedSessionIds = repository.getRecentDegradedActiveSessionIds(
            sinceMillis = sinceMillis,
            limit = batchLimit
        )
        if (degradedSessionIds.isEmpty()) return

        Log.i(
            TAG,
            "🌐 网络/算力通道就绪，开始静默补评最近 ${degradedSessionIds.size} 个离线降级会话 (window=${windowMillis / 3_600_000L}h, limit=$batchLimit)"
        )
        degradedSessionIds.forEachIndexed { index, sessionId ->
            scope.launch {
                if (index > 0) {
                    delay(index * 450L)
                }
                dispatchToPipeline(sessionId = sessionId, allowReevaluatingDegraded = true)
            }
        }
    }

    private fun scheduleNetworkRecoverySweep(delayMs: Long) {
        networkRecoveryJob?.cancel()
        networkRecoveryJob = scope.launch {
            if (delayMs > 0L) {
                delay(delayMs)
            }
            sweepPendingDatabaseQueue()
            sweepRecentDegradedSessions()
        }
    }

    private fun registerConnectivityRecoveryObserver() {
        val ctx = appContext ?: return
        if (isNetworkCallbackRegistered) return

        runCatching {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    // 覆盖无外网的纯局域网 Ollama 路由器重连以及常规连网恢复（预留 2.2s 让系统路由与 DNS 稳定）
                    scheduleNetworkRecoverySweep(delayMs = 2_200L)
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities
                ) {
                    val isValidated = networkCapabilities.hasCapability(
                        NetworkCapabilities.NET_CAPABILITY_VALIDATED
                    )
                    val newlyValidated = synchronized(validatedNetworksLock) {
                        if (isValidated) {
                            validatedNetworks.add(network)
                        } else {
                            validatedNetworks.remove(network)
                            false
                        }
                    }
                    // 当国际漫游数据 APN 延迟完成鉴权，或校园网/机场 Wi-Fi Portal 认证刚刚通过 (false -> true) 时再次触发补评
                    if (newlyValidated) {
                        scheduleNetworkRecoverySweep(delayMs = 1_000L)
                    }
                }

                override fun onLost(network: Network) {
                    synchronized(validatedNetworksLock) {
                        validatedNetworks.remove(network)
                    }
                }
            })
            isNetworkCallbackRegistered = true
        }.onFailure { err ->
            Log.w(TAG, "注册网络状态恢复监听跳过: ${err.message}")
        }
    }

    private fun scheduleSessionWithDebounce(
        sessionId: String,
        requestedDelayMs: Long,
        maxWaitCapMs: Long
    ) {
        scope.launch {
            val nowElapsed = SystemClock.elapsedRealtime()
            timerMutex.withLock {
                val existing = pendingTimers[sessionId]
                val firstQueuedAt = existing?.firstQueuedElapsedMs ?: nowElapsed
                existing?.scheduledJob?.cancel()

                val alreadyWaitedMs = (nowElapsed - firstQueuedAt).coerceAtLeast(0L)
                val remainingCapMs = (maxWaitCapMs - alreadyWaitedMs).coerceAtLeast(0L)
                val effectiveDelayMs = minOf(requestedDelayMs, remainingCapMs)

                Log.d(
                    TAG,
                    "⏱️ 会话防抖计时 [$sessionId]: 请求等待=${requestedDelayMs}ms, 实际等待=${effectiveDelayMs}ms (已累计等待=${alreadyWaitedMs}ms)"
                )

                val job = scope.launch {
                    if (effectiveDelayMs > 0L) {
                        delay(effectiveDelayMs)
                    }
                    timerMutex.withLock {
                        pendingTimers.remove(sessionId)
                    }
                    dispatchToPipeline(sessionId = sessionId, allowReevaluatingDegraded = false)
                }

                pendingTimers[sessionId] = SessionDebounceTicket(
                    firstQueuedElapsedMs = firstQueuedAt,
                    scheduledJob = job
                )
            }
        }
    }

    private suspend fun cancelPendingTimerForSession(sessionId: String) {
        timerMutex.withLock {
            pendingTimers.remove(sessionId)?.scheduledJob?.cancel()
        }
    }

    private suspend fun dispatchToPipeline(
        sessionId: String,
        allowReevaluatingDegraded: Boolean
    ) {
        if (!userPreferenceSettings.isAiEngineEnabled.value) return

        val acquired = inFlightMutex.withLock {
            if (inFlightSessions.contains(sessionId)) {
                if (!allowReevaluatingDegraded) {
                    pendingFollowUpSessions.add(sessionId)
                }
                false
            } else {
                inFlightSessions.add(sessionId)
                true
            }
        }
        if (!acquired) {
            Log.d(TAG, "⏭️ 会话 [$sessionId] 已有推理请求在途，合并/跳过重复派发")
            return
        }

        var needsFollowUp = false
        try {
            val endpointSnapshot = configProvider.currentEndpointConfig()
            if (endpointSnapshot.isLocalOrLanEndpoint) {
                localGpuSemaphore.withPermit {
                    if (!userPreferenceSettings.isAiEngineEnabled.value) return@withPermit
                    pipeline.evaluateAndPersistSession(
                        sessionId = sessionId,
                        allowReevaluatingDegraded = allowReevaluatingDegraded
                    )
                }
            } else {
                cloudDynamicGate.withDynamicPermit(
                    limitProvider = {
                        configProvider.requestAdapter.currentMaxConcurrency(
                            configProvider.currentEndpointConfig()
                        )
                    }
                ) {
                    if (!userPreferenceSettings.isAiEngineEnabled.value) return@withDynamicPermit
                    val slotDelayMs = configProvider.requestAdapter.reserveDispatchDelayMillis(
                        configProvider.currentEndpointConfig()
                    )
                    if (slotDelayMs > 0L) {
                        delay(slotDelayMs)
                    }
                    if (!userPreferenceSettings.isAiEngineEnabled.value) return@withDynamicPermit
                    pipeline.evaluateAndPersistSession(
                        sessionId = sessionId,
                        allowReevaluatingDegraded = allowReevaluatingDegraded
                    )
                }
            }
        } finally {
            inFlightMutex.withLock {
                inFlightSessions.remove(sessionId)
                needsFollowUp = pendingFollowUpSessions.remove(sessionId)
            }
        }

        if (needsFollowUp && userPreferenceSettings.isAiEngineEnabled.value) {
            dispatchToPipeline(sessionId = sessionId, allowReevaluatingDegraded = false)
        }
    }

    suspend fun cancelAllPendingTimers() {
        timerMutex.withLock {
            pendingTimers.values.forEach { it.scheduledJob.cancel() }
            pendingTimers.clear()
        }
    }

    companion object {
        private const val TAG = "InboxZero_AiCoord"
        private const val WHITELIST_FAST_TRACK_MAX_DELAY_MS = 1_500L
        private const val FOREGROUND_RECOVERY_COOLDOWN_MS = 60_000L
    }
}
