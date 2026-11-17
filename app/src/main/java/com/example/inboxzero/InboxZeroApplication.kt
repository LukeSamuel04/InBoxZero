package com.example.inboxzero

import android.app.Application
import com.example.inboxzero.core.ai.config.AiConfigProvider
import com.example.inboxzero.core.ai.scheduler.AiAnalysisCoordinator
import com.example.inboxzero.core.notificationlistening.scheduler.NotificationProcessScheduler
import com.example.inboxzero.data.local.AppDatabase
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.local.seed.DatabaseSeeder
import com.example.inboxzero.data.repository.MessageRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class InboxZeroApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initialSeedGate = CompletableDeferred<Unit>()

    val database: AppDatabase by lazy { AppDatabase.getDatabase(this) }
    val userPreferenceSettings: UserPreferenceSettings by lazy { UserPreferenceSettings(this) }
    val repository: MessageRepository by lazy {
        MessageRepository(
            messageDao = database.messageDao(),
            rawLogDao = database.rawLogDao(),
            userPreferenceSettings = userPreferenceSettings,
            appContext = this,
            initialSeedGate = initialSeedGate
        )
    }

    val aiConfigProvider: AiConfigProvider by lazy {
        AiConfigProvider(userPreferenceSettings = userPreferenceSettings)
    }

    val aiAnalysisCoordinator: AiAnalysisCoordinator by lazy {
        AiAnalysisCoordinator(
            repository = repository,
            configProvider = aiConfigProvider,
            userPreferenceSettings = userPreferenceSettings
        )
    }

    override fun onCreate() {
        super.onCreate()

        // 1. 绑定新消息落盘回调：无论是系统真实通知还是 UI 模拟来信，入库后统一由防抖调度中枢接管
        repository.onPendingMessageInserted = { sessionId, message ->
            aiAnalysisCoordinator.onNewPendingMessage(sessionId, message)
        }
        NotificationProcessScheduler.messageRepository = repository

        // 2. 完成首次种子初始化后立即启动 AI 引擎，自动消化积压的待分析消息
        appScope.launch {
            try {
                DatabaseSeeder.seedIfNeeded(this@InboxZeroApplication, database)
            } finally {
                initialSeedGate.complete(Unit)
            }
            aiAnalysisCoordinator.start()
        }
    }
}
