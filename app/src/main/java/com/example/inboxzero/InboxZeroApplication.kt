package com.example.inboxzero

import android.app.Application
import com.example.inboxzero.core.ai.config.AiConfigProvider
import com.example.inboxzero.core.ai.scheduler.AiAnalysisCoordinator
import com.example.inboxzero.core.notificationlistening.scheduler.NotificationProcessScheduler
import com.example.inboxzero.core.notificationlistening.service.NotificationInterceptService
import com.example.inboxzero.data.local.AppDatabase
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.repository.MessageRepository
import com.example.inboxzero.data.repository.RuleRepository

class InboxZeroApplication : Application() {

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

        repository.onPendingMessageInserted = { sessionId, message ->
            aiAnalysisCoordinator.onNewPendingMessage(sessionId, message)
        }
        repository.onSessionRuleRefreshRequested = { sessionId ->
            aiAnalysisCoordinator.onRulesOrSessionOverrideChanged(targetSessionId = sessionId)
        }
        ruleRepository.onRulesChanged = {
            aiAnalysisCoordinator.onRulesOrSessionOverrideChanged(targetSessionId = null)
        }
        NotificationProcessScheduler.messageRepository = repository

        aiAnalysisCoordinator.start()
        NotificationInterceptService.ensureBoundIfPermitted(this)
    }
}
