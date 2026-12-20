package com.example.inboxzero

import android.app.Application
import com.example.inboxzero.core.ai.config.AiConfigProvider
import com.example.inboxzero.core.ai.scheduler.AiAnalysisCoordinator
import com.example.inboxzero.core.notificationlistening.scheduler.NotificationProcessScheduler
import com.example.inboxzero.core.notificationlistening.service.NotificationIntentCache
import com.example.inboxzero.core.notificationlistening.service.NotificationInterceptService
import com.example.inboxzero.data.local.AppDatabase
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.local.switches.CapabilitySwitchLogEntity
import com.example.inboxzero.data.repository.MessageRepository
import com.example.inboxzero.data.repository.RuleRepository
import com.example.inboxzero.experiment.ExperimentTelemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class InboxZeroApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val database: AppDatabase by lazy { AppDatabase.getDatabase(this) }
    val userPreferenceSettings: UserPreferenceSettings by lazy { UserPreferenceSettings(this) }
    val repository: MessageRepository by lazy {
        MessageRepository(
            messageDao = database.messageDao(),
            rawLogDao = database.rawLogDao(),
            userPreferenceSettings = userPreferenceSettings,
            appContext = this
        )
    }
    val ruleRepository: RuleRepository by lazy {
        RuleRepository(ruleDao = database.ruleDao())
    }

    val aiConfigProvider: AiConfigProvider by lazy {
        AiConfigProvider(userPreferenceSettings = userPreferenceSettings)
    }

    val aiAnalysisCoordinator: AiAnalysisCoordinator by lazy {
        AiAnalysisCoordinator(
            repository = repository,
            configProvider = aiConfigProvider,
            userPreferenceSettings = userPreferenceSettings,
            ruleRepository = ruleRepository,
            appContext = this
        )
    }

    override fun onCreate() {
        super.onCreate()
        ExperimentTelemetry.initialize(this)

        repository.onPendingMessageInserted = { sessionId, message ->
            aiAnalysisCoordinator.onNewPendingMessage(sessionId, message)
        }
        repository.onSessionRuleRefreshRequested = { sessionId ->
            aiAnalysisCoordinator.onRulesOrSessionOverrideChanged(targetSessionId = sessionId)
        }
        ruleRepository.onRulesChanged = {
            aiAnalysisCoordinator.onRulesOrSessionOverrideChanged(targetSessionId = null)
        }
        userPreferenceSettings.onCapabilitySwitchesChanged = { switchedAt, usage, listening, ai, trigger ->
            ExperimentTelemetry.recordStageSwitch(
                switchedAtMs = switchedAt,
                usageTracking = usage,
                inboxEnabled = listening,
                aiEnabled = ai,
                trigger = trigger
            )
            appScope.launch(Dispatchers.IO) {
                database.capabilitySwitchLogDao().appendSwitchLogIfChanged(
                    switchedAt = switchedAt,
                    usageTrackingEnabled = usage,
                    messageListeningEnabled = listening,
                    aiEngineEnabled = ai,
                    triggerSource = trigger
                )
            }
        }
        appScope.launch(Dispatchers.IO) {
            bootstrapCapabilitySwitchTimelineTable()
            ExperimentTelemetry.triggerPiggybackUsageSync("app_bootstrap")
        }
        NotificationProcessScheduler.messageRepository = repository

        aiAnalysisCoordinator.start()
        NotificationInterceptService.ensureBoundIfPermitted(this)

        appScope.launch {
            userPreferenceSettings.isMessageListeningEnabled.collectLatest { enabled ->
                if (!enabled) {
                    NotificationIntentCache.clearAll()
                } else {
                    NotificationInterceptService.ensureBoundIfPermitted(this@InboxZeroApplication)
                }
            }
        }
    }

    private suspend fun bootstrapCapabilitySwitchTimelineTable() {
        val logDao = database.capabilitySwitchLogDao()
        if (logDao.getSwitchLogCount() == 0) {
            val prefHistory = userPreferenceSettings.getParsedSwitchHistoryEntries()
            if (prefHistory.isNotEmpty()) {
                logDao.insertSwitchLogs(
                    prefHistory.map { item ->
                        CapabilitySwitchLogEntity(
                            switchedAt = item.timestampMs,
                            usageTrackingEnabled = item.usageTracking,
                            messageListeningEnabled = item.messageListening,
                            aiEngineEnabled = item.messageListening && item.aiEnabled,
                            triggerSource = item.trigger
                        )
                    }
                )
            }
        }
        logDao.appendSwitchLogIfChanged(
            switchedAt = System.currentTimeMillis(),
            usageTrackingEnabled = userPreferenceSettings.isUsageTrackingEnabled.value,
            messageListeningEnabled = userPreferenceSettings.isMessageListeningEnabled.value,
            aiEngineEnabled = userPreferenceSettings.isAiEngineEnabled.value,
            triggerSource = "APP_BOOTSTRAP_SYNC"
        )
    }
}
