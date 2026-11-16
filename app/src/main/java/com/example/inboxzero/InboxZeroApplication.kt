package com.example.inboxzero

import android.app.Application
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

    override fun onCreate() {
        super.onCreate()
        NotificationProcessScheduler.messageRepository = repository

        // 首次建库时在后台 IO 线程自动完成种子注入，完成后放行首个 UI 会话流订阅（零空态闪烁）
        appScope.launch {
            try {
                DatabaseSeeder.seedIfNeeded(this@InboxZeroApplication, database)
            } finally {
                initialSeedGate.complete(Unit)
            }
        }
    }
}
