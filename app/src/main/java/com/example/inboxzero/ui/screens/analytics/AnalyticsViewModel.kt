package com.example.inboxzero.ui.screens.analytics

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.inboxzero.core.analytics.AnalyticsSnapshot
import com.example.inboxzero.core.analytics.InboxAnalyticsEngine
import com.example.inboxzero.core.export.ExperimentDataExporter
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.repository.MessageRepository
import com.example.inboxzero.experiment.AppCatalogEntry
import com.example.inboxzero.experiment.ExperimentEventDao
import com.example.inboxzero.experiment.ExperimentEventEntity
import com.example.inboxzero.experiment.ExperimentTelemetry
import com.example.inboxzero.experiment.UsageStatsCollector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * 统计与心智洞察状态中枢 (Analytics ViewModel — 口径 A 当前阶段窗口 + 三大能力开关积木驱动)
 */
class AnalyticsViewModel(
    private val appContext: Context,
    repository: MessageRepository,
    experimentEventDao: ExperimentEventDao,
    private val userPreferenceSettings: UserPreferenceSettings
) : ViewModel() {

    private val rollingSevenDaysStartMillis = InboxAnalyticsEngine.computeRollingSevenDaysStartMillis()
    private val eventsLookbackStartMillis = (rollingSevenDaysStartMillis - EVENT_STATE_LOOKBACK_MS).coerceAtLeast(1L)

    private val appCatalogCache = ConcurrentHashMap<String, AppCatalogEntry>()
    @Volatile
    private var initialCatalogLoaded = false
    @Volatile
    private var lastVisibleSyncElapsedMs = 0L

    private val studySalt: ByteArray by lazy {
        userPreferenceSettings.getOrCreateStudyAnonymizationSalt()
    }

    val isUsageTrackingEnabled: StateFlow<Boolean> = userPreferenceSettings.isUsageTrackingEnabled
    val isMessageListeningEnabled: StateFlow<Boolean> = userPreferenceSettings.isMessageListeningEnabled
    val isAiEngineEnabled: StateFlow<Boolean> = userPreferenceSettings.isAiEngineEnabled

    private val _hasUsageStatsPermission = MutableStateFlow(
        UsageStatsCollector.hasUsageStatsPermission(appContext)
    )
    val hasUsageStatsPermission: StateFlow<Boolean> = _hasUsageStatsPermission.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            warmAppCatalogCache(emptySet())
        }
    }

    private data class CombinedTelemetryInputs(
        val messages: List<MessageEntity>,
        val events: List<ExperimentEventEntity>,
        val segmentStartMs: Long,
        val isUsageEnabled: Boolean,
        val isInboxEnabled: Boolean,
        val isAutoFold: Boolean
    )

    val analyticsState: StateFlow<AnalyticsSnapshot> = combine(
        combine(
            repository.getMessagesSinceFlow(rollingSevenDaysStartMillis),
            experimentEventDao.observeAnalyticsEventsSince(eventsLookbackStartMillis),
            userPreferenceSettings.currentSegmentStartMs
        ) { messages, events, segmentStartMs ->
            Triple(messages, events, segmentStartMs)
        },
        combine(
            userPreferenceSettings.isUsageTrackingEnabled,
            userPreferenceSettings.isMessageListeningEnabled,
            userPreferenceSettings.isAutoFoldNoise
        ) { isUsage, isInbox, isAutoFold ->
            Triple(isUsage, isInbox, isAutoFold)
        }
    ) { dataTriple, flagsTriple ->
        CombinedTelemetryInputs(
            messages = dataTriple.first,
            events = dataTriple.second,
            segmentStartMs = dataTriple.third,
            isUsageEnabled = flagsTriple.first,
            isInboxEnabled = flagsTriple.second,
            isAutoFold = flagsTriple.third
        )
    }
        .flowOn(Dispatchers.IO)
        .combine(_hasUsageStatsPermission) { inputs, _ ->
            if (!inputs.isUsageEnabled && !inputs.isInboxEnabled) {
                return@combine InboxAnalyticsEngine.computeSnapshot(
                    messages = emptyList(),
                    experimentEvents = emptyList(),
                    currentSegmentStartMs = inputs.segmentStartMs
                )
            }

            val unseenPackages = collectUnseenPackages(inputs.messages, inputs.events)
            if (!initialCatalogLoaded || unseenPackages.isNotEmpty()) {
                warmAppCatalogCache(unseenPackages)
            }

            InboxAnalyticsEngine.computeSnapshot(
                messages = if (inputs.isInboxEnabled) inputs.messages else emptyList(),
                experimentEvents = inputs.events,
                appCatalogByPackage = HashMap(appCatalogCache),
                currentSegmentStartMs = inputs.segmentStartMs,
                selfPackageName = appContext.packageName,
                sessionTokenizer = { sid ->
                    ExperimentDataExporter.computeHmacToken(
                        salt = studySalt,
                        domain = "SESSION",
                        rawValue = sid,
                        tokenPrefix = "SES"
                    )
                },
                currentThreshold = UserPreferenceSettings.NOISE_VAULT_SCORE_CEILING,
                isAutoFoldEnabled = inputs.isAutoFold
            )
        }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = InboxAnalyticsEngine.computeSnapshot(
                messages = emptyList(),
                currentSegmentStartMs = userPreferenceSettings.currentSegmentStartMs.value
            )
        )

    /**
     * 统计页可见或从系统权限页返回时触发权限状态刷新与节流式增量 UsageStats 同步
     */
    fun onAnalyticsPageVisible(forceSync: Boolean = false) {
        val granted = UsageStatsCollector.hasUsageStatsPermission(appContext)
        _hasUsageStatsPermission.value = granted
        if (!granted || !userPreferenceSettings.isUsageTrackingEnabled.value) return

        val nowElapsed = SystemClock.elapsedRealtime()
        if (forceSync || lastVisibleSyncElapsedMs == 0L ||
            (nowElapsed - lastVisibleSyncElapsedMs) >= VISIBLE_SYNC_THROTTLE_MS
        ) {
            lastVisibleSyncElapsedMs = nowElapsed
            ExperimentTelemetry.triggerPiggybackUsageSync(
                triggerReason = "analytics_tab_visible",
                force = true
            )
        }
    }

    private fun collectUnseenPackages(
        messages: List<MessageEntity>,
        events: List<ExperimentEventEntity>
    ): Set<String> {
        val missing = HashSet<String>()
        for (ev in events) {
            val pkg = ev.packageName?.trim()
            if (!pkg.isNullOrEmpty() && !appCatalogCache.containsKey(pkg)) {
                missing.add(pkg)
            }
        }
        for (msg in messages) {
            val pkg = msg.packageName.trim()
            if (pkg.isNotEmpty() && !appCatalogCache.containsKey(pkg)) {
                missing.add(pkg)
            }
        }
        return missing
    }

    private fun warmAppCatalogCache(extraPackages: Set<String>) {
        runCatching {
            val entries = UsageStatsCollector.collectAppCatalogEntries(
                context = appContext,
                observedPackages = extraPackages
            )
            for (entry in entries) {
                appCatalogCache[entry.packageName] = entry
            }
            initialCatalogLoaded = true
        }
    }

    companion object {
        private const val EVENT_STATE_LOOKBACK_MS = 6L * 3_600_000L
        private const val VISIBLE_SYNC_THROTTLE_MS = 5_000L

        fun provideFactory(
            appContext: Context,
            repository: MessageRepository,
            experimentEventDao: ExperimentEventDao,
            userPreferenceSettings: UserPreferenceSettings
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                if (modelClass.isAssignableFrom(AnalyticsViewModel::class.java)) {
                    return AnalyticsViewModel(
                        appContext = appContext.applicationContext,
                        repository = repository,
                        experimentEventDao = experimentEventDao,
                        userPreferenceSettings = userPreferenceSettings
                    ) as T
                }
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
        }
    }
}
