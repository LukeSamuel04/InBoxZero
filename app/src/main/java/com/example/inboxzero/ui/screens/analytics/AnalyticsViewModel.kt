package com.example.inboxzero.ui.screens.analytics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.inboxzero.core.analytics.AnalyticsSnapshot
import com.example.inboxzero.core.analytics.InboxAnalyticsEngine
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.repository.MessageRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

/**
 * 统计与心智洞察状态中枢 (Analytics ViewModel)
 *
 * 实时订阅本地近 7 天全量通知记录（含已归档记录）与降噪阈值偏好，驱动三大莫兰迪洞察卡片实时跳变。
 */
class AnalyticsViewModel(
    repository: MessageRepository,
    userPreferenceSettings: UserPreferenceSettings
) : ViewModel() {

    private val windowStartMillis = InboxAnalyticsEngine.computeRollingSevenDaysStartMillis()

    val isMessageListeningEnabled: StateFlow<Boolean> = userPreferenceSettings.isMessageListeningEnabled
    val isAiEngineEnabled: StateFlow<Boolean> = userPreferenceSettings.isAiEngineEnabled

    val analyticsState: StateFlow<AnalyticsSnapshot> = combine(
        repository.getMessagesSinceFlow(windowStartMillis),
        userPreferenceSettings.isMessageListeningEnabled,
        userPreferenceSettings.isAutoFoldNoise,
        userPreferenceSettings.thresholdIndex
    ) { messages, isListening, isAutoFold, _ ->
        if (!isListening) {
            InboxAnalyticsEngine.computeSnapshot(emptyList())
        } else {
            InboxAnalyticsEngine.computeSnapshot(
                messages = messages,
                currentThreshold = UserPreferenceSettings.NOISE_VAULT_SCORE_CEILING,
                isAutoFoldEnabled = isAutoFold
            )
        }
    }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = InboxAnalyticsEngine.computeSnapshot(emptyList())
        )

    companion object {
        fun provideFactory(
            repository: MessageRepository,
            userPreferenceSettings: UserPreferenceSettings
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                if (modelClass.isAssignableFrom(AnalyticsViewModel::class.java)) {
                    return AnalyticsViewModel(
                        repository = repository,
                        userPreferenceSettings = userPreferenceSettings
                    ) as T
                }
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
        }
    }
}
