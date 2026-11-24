package com.example.inboxzero.core.ai.scheduler

import android.os.SystemClock
import android.util.Log
import com.example.inboxzero.core.ai.client.OpenAiCompatibleClient
import com.example.inboxzero.core.ai.config.AiConfigProvider
import com.example.inboxzero.core.ai.pipeline.UrgencyScoringPipeline
import com.example.inboxzero.core.ai.rules.InstantNotificationDetector
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.repository.MessageRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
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
 * AI 异步防抖与自适应并发调度中枢 (AI Analysis Coordinator)
 *
 * 核心机制：
 * 1. 分层动态防抖：系统通知 0ms 立即发车、@我 1.5s 快车道、私聊 2.5s、工作群 4.5s、闲聊群 9.0s；
 * 2. 最大等待封顶防饿死 (18s Max-Wait Cap)：持续刷屏大群最多累计等待 18s 必发车结算一批；
 * 3. 本地单卡串行保护 vs 云端 AIMD 弹性并发：
 *    - 本地/局域网 Ollama 严格限制为 1 路串行推理，防止多群并发挤爆本地显存；
 *    - 线上云端 API 由发送侧适配器根据服务端实时反馈自动在 1..6 路并发间平滑伸缩，并遵守 429 冷却窗口；
 * 4. 启动与开关补扫：App 启动或切换可用端点后，自动扫描消化所有遗留的 `status == 0` 待处理消息。
 */
class AiAnalysisCoordinator(
    private val repository: MessageRepository,
    private val configProvider: AiConfigProvider,
    private val userPreferenceSettings: UserPreferenceSettings,
    val sharedClient: OpenAiCompatibleClient = OpenAiCompatibleClient(
        requestAdapter = configProvider.requestAdapter,
        responseSanitizer = configProvider.responseSanitizer,
        tierProber = configProvider.tierProber
    ),
    private val pipeline: UrgencyScoringPipeline = UrgencyScoringPipeline(
        repository = repository,
        configProvider = configProvider,
        userPreferenceSettings = userPreferenceSettings,
        llmClient = sharedClient
    )
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val timerMutex = Mutex()
    private val pendingTimers = HashMap<String, SessionDebounceTicket>()

    private val localGpuSemaphore = Semaphore(permits = 1)
    private val cloudDynamicGate = DynamicConcurrencyGate()

    private data class SessionDebounceTicket(
        val firstQueuedElapsedMs: Long,
        var scheduledJob: Job
    )

    fun start() {
        scope.launch {
            userPreferenceSettings.isAiEngineEnabled.collectLatest { enabled ->
                if (enabled) {
                    sweepPendingDatabaseQueue()
                } else {
                    cancelAllPendingTimers()
                }
            }
        }
    }

    fun onNewPendingMessage(sessionId: String, message: InboxMessage) {
        if (!userPreferenceSettings.isAiEngineEnabled.value) return

        val policy = configProvider.debouncePolicy
        val hasInstantSignal = InstantNotificationDetector.hasSuspectedAuthSignal(
            packageName = message.packageName,
            title = message.title,
            content = message.content
        )
        val requestedDelayMs = policy.computeDebounceMillis(
            messageType = message.messageType,
            appCategory = AppCategory.fromCode(message.appCategory),
            isMentioned = message.isMentioned,
            hasInstantSignal = hasInstantSignal
        )

        scheduleSessionWithDebounce(
            sessionId = sessionId,
            requestedDelayMs = requestedDelayMs,
            maxWaitCapMs = policy.maxWaitCapMs
        )
    }

    suspend fun sweepPendingDatabaseQueue() {
        if (!userPreferenceSettings.isAiEngineEnabled.value) return

        val pendingEntities = repository.getPendingAiMessages()
        if (pendingEntities.isEmpty()) return

        val grouped = pendingEntities.groupBy { it.sessionId }
        Log.i(TAG, "🔍 扫描发现 ${pendingEntities.size} 条待处理消息（归属 ${grouped.size} 个会话），开始排入推理队列")

        grouped.forEach { (sessionId, sessionMsgs) ->
            val isFastTrack = sessionMsgs.any { msg ->
                msg.senderInfo.messageType == 3 ||
                    InstantNotificationDetector.hasSuspectedAuthSignal(
                        packageName = msg.packageName,
                        title = msg.title,
                        content = msg.content
                    )
            }
            val sweepDelay = if (isFastTrack) 200L else 1_200L
            scheduleSessionWithDebounce(
                sessionId = sessionId,
                requestedDelayMs = sweepDelay,
                maxWaitCapMs = configProvider.debouncePolicy.maxWaitCapMs
            )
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
                    dispatchToPipeline(sessionId)
                }

                pendingTimers[sessionId] = SessionDebounceTicket(
                    firstQueuedElapsedMs = firstQueuedAt,
                    scheduledJob = job
                )
            }
        }
    }

    private suspend fun dispatchToPipeline(sessionId: String) {
        if (!userPreferenceSettings.isAiEngineEnabled.value) return

        val endpointSnapshot = configProvider.currentEndpointConfig()
        if (endpointSnapshot.isLocalOrLanEndpoint) {
            localGpuSemaphore.withPermit {
                if (!userPreferenceSettings.isAiEngineEnabled.value) return@withPermit
                pipeline.evaluateAndPersistSession(sessionId)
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
                // 按确定性账户等级通过无碰撞令牌桶预约发射时间槽（商业付费 0ms 直发，免费受限突发后自动错峰排队）
                val slotDelayMs = configProvider.requestAdapter.reserveDispatchDelayMillis(
                    configProvider.currentEndpointConfig()
                )
                if (slotDelayMs > 0L) {
                    delay(slotDelayMs)
                }
                if (!userPreferenceSettings.isAiEngineEnabled.value) return@withDynamicPermit
                pipeline.evaluateAndPersistSession(sessionId)
            }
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
    }
}
