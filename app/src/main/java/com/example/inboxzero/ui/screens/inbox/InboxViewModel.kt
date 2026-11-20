package com.example.inboxzero.ui.screens.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.data.repository.MessageRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 首页智能防焦虑看板 UI 状态契约
 */
data class InboxUiState(
    val isLoading: Boolean = true,
    val isAiEnabled: Boolean = true,
    val isAutoFoldEnabled: Boolean = true,
    val thresholdScore: Int = 40,
    val isHapticEnabled: Boolean = true,
    val selectedCategoryTab: Int = 0,
    val pendingSessions: List<InboxSession> = emptyList(),
    val pendingMessageCount: Int = 0,
    val activeGoldenSessions: List<InboxSession> = emptyList(),
    val expiredGoldenSessions: List<InboxSession> = emptyList(),
    val focusSessions: List<InboxSession> = emptyList(),
    val foldedNoiseSessions: List<InboxSession> = emptyList()
)

private data class FilterPrefsSnapshot(
    val isAiEnabled: Boolean,
    val isAutoFoldEnabled: Boolean,
    val thresholdScore: Int,
    val isHapticEnabled: Boolean
)

/**
 * 看板状态中枢 (Inbox ViewModel)
 *
 * 短效验证码金色队列与专属过期收纳规则：
 * 1. 所有处于倒计时有效期内的短效验证会话 (`isInstantActive == true`) 绝对置顶于最顶端；
 * 2. 金色队列内部：未读卡片按到达时间倒序排在最前（新来的在最顶上），已读（磨砂金）卡片沉在金色队列最下方；
 * 3. 倒计时满 30s 到点瞬间，自动转入紧贴金卡正下方的独立轻量折叠条 (`expiredGoldenSessions`)，与底部的商业广告杂音舱彻底物理隔离。
 */
class InboxViewModel(
    private val repository: MessageRepository,
    private val userPreferenceSettings: UserPreferenceSettings
) : ViewModel() {

    private val _selectedCategoryTab = MutableStateFlow(0)

    init {
        observeAndScheduleInstantCardExpirations()
    }

    private fun observeAndScheduleInstantCardExpirations() {
        viewModelScope.launch {
            repository.demoteExpiredTimeSensitiveMessages()

            repository.getActiveInboxSnapshot().collectLatest { snapshot ->
                val activeExpiring = snapshot.evaluatedSessions
                    .filter { it.isInstantActive && it.expireAtMillis != null }

                if (activeExpiring.isEmpty()) return@collectLatest

                val now = System.currentTimeMillis()
                val earliestExpireAt = activeExpiring.minOf { it.expireAtMillis!! }
                val waitMs = (earliestExpireAt - now).coerceAtLeast(0L)

                if (waitMs > 0L) {
                    delay(waitMs + 30L)
                }
                repository.demoteExpiredTimeSensitiveMessages()
            }
        }
    }

    private val filterPrefsFlow = combine(
        userPreferenceSettings.isAiEngineEnabled,
        userPreferenceSettings.isAutoFoldNoise,
        userPreferenceSettings.thresholdIndex,
        userPreferenceSettings.isHapticEnabled
    ) { isAiEnabled, isAutoFold, thresholdIndex, isHaptic ->
        val thresholdScore = when (thresholdIndex) {
            0 -> 20
            2 -> 60
            else -> 40
        }
        FilterPrefsSnapshot(
            isAiEnabled = isAiEnabled,
            isAutoFoldEnabled = isAutoFold,
            thresholdScore = thresholdScore,
            isHapticEnabled = isHaptic
        )
    }

    val uiState: StateFlow<InboxUiState> = combine(
        repository.getActiveInboxSnapshot(),
        _selectedCategoryTab,
        filterPrefsFlow
    ) { snapshot, selectedTab, prefs ->
        fun List<InboxSession>.filterByTab(): List<InboxSession> {
            return if (selectedTab == 0) {
                this
            } else {
                filter { it.appCategory.tabIndex == selectedTab }
            }
        }

        if (!prefs.isAiEnabled) {
            val chronoList = snapshot.allChronologicalSessions
                .filterByTab()
                .sortedByDescending { it.latestPostTime }

            InboxUiState(
                isLoading = false,
                isAiEnabled = false,
                isAutoFoldEnabled = prefs.isAutoFoldEnabled,
                thresholdScore = prefs.thresholdScore,
                isHapticEnabled = prefs.isHapticEnabled,
                selectedCategoryTab = selectedTab,
                pendingSessions = emptyList(),
                pendingMessageCount = 0,
                activeGoldenSessions = emptyList(),
                expiredGoldenSessions = emptyList(),
                focusSessions = chronoList,
                foldedNoiseSessions = emptyList()
            )
        } else {
            val filteredPending = snapshot.pendingSessions
                .filterByTab()
                .sortedByDescending { it.latestPostTime }
            val filteredPendingMsgCount = filteredPending.sumOf { it.messages.size }

            val evaluatedFiltered = snapshot.evaluatedSessions.filterByTab()

            // A. 活跃置顶金色队列：未读排前、已读磨砂沉在金卡队列底部；同态按到达时间倒序
            val sortedActiveGolden = evaluatedFiltered
                .filter { it.isInstantActive }
                .sortedWith(
                    compareBy<InboxSession> { it.isRead }
                        .thenByDescending { it.latestPostTime }
                        .thenBy { it.sessionId }
                )

            // B. 已过期的验证码专属队列（紧贴金卡下方独立折叠，绝不混入底部垃圾广告舱）
            val sortedExpiredGolden = evaluatedFiltered
                .filter { it.isInstantExpired }
                .sortedWith(
                    compareByDescending<InboxSession> { it.latestPostTime }
                        .thenBy { it.sessionId }
                )

            // C. 常规已评估队列：严格按紧急度分数排序
            val sortedNormal = evaluatedFiltered
                .filter { !it.isInstantActive && !it.isInstantExpired }
                .sortedWith(
                    compareByDescending<InboxSession> { it.urgencyScore }
                        .thenByDescending { it.latestPostTime }
                        .thenBy { it.sessionId }
                )

            val (normalFocus, normalNoise) = if (prefs.isAutoFoldEnabled) {
                val focus = sortedNormal.filter { it.urgencyScore >= prefs.thresholdScore }
                val noise = sortedNormal.filter { it.urgencyScore < prefs.thresholdScore }
                focus to noise
            } else {
                sortedNormal to emptyList()
            }

            InboxUiState(
                isLoading = false,
                isAiEnabled = true,
                isAutoFoldEnabled = prefs.isAutoFoldEnabled,
                thresholdScore = prefs.thresholdScore,
                isHapticEnabled = prefs.isHapticEnabled,
                selectedCategoryTab = selectedTab,
                pendingSessions = filteredPending,
                pendingMessageCount = filteredPendingMsgCount,
                activeGoldenSessions = sortedActiveGolden,
                expiredGoldenSessions = sortedExpiredGolden,
                focusSessions = normalFocus,
                foldedNoiseSessions = normalNoise
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = InboxUiState(isLoading = true)
    )

    fun selectCategoryTab(tabIndex: Int) {
        _selectedCategoryTab.value = tabIndex
    }

    fun markSessionAsRead(sessionId: String, isFromPendingBox: Boolean = false) {
        viewModelScope.launch {
            if (!uiState.value.isAiEnabled) {
                repository.markSessionAsRead(sessionId)
            } else if (isFromPendingBox) {
                repository.markPendingSessionAsRead(sessionId)
            } else {
                repository.markEvaluatedSessionAsRead(sessionId)
            }
        }
    }

    fun archiveSession(sessionId: String, isFromPendingBox: Boolean = false) {
        viewModelScope.launch {
            if (!uiState.value.isAiEnabled) {
                repository.archiveSession(sessionId)
            } else if (isFromPendingBox) {
                repository.archivePendingSession(sessionId)
            } else {
                repository.archiveEvaluatedSession(sessionId)
            }
        }
    }

    fun sendInlineReply(sessionId: String, replyText: String) {
        if (replyText.isBlank()) return
        viewModelScope.launch {
            repository.markSessionRepliedAndArchived(sessionId)
        }
    }

    fun promoteSessionPriority(sessionId: String) {
        viewModelScope.launch {
            val promotedScore = maxOf(uiState.value.thresholdScore + 15, 75)
            repository.promoteSessionPriority(sessionId, promotedScore)
        }
    }

    fun clearAllExpiredGolden() {
        val expiredIds = uiState.value.expiredGoldenSessions.map { it.sessionId }
        if (expiredIds.isEmpty()) return
        viewModelScope.launch {
            repository.archiveEvaluatedSessions(expiredIds)
        }
    }

    fun clearAllFoldedNoise() {
        val noiseIds = uiState.value.foldedNoiseSessions.map { it.sessionId }
        if (noiseIds.isEmpty()) return
        viewModelScope.launch {
            repository.archiveEvaluatedSessions(noiseIds)
        }
    }

    companion object {
        fun provideFactory(
            repository: MessageRepository,
            userPreferenceSettings: UserPreferenceSettings
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                if (modelClass.isAssignableFrom(InboxViewModel::class.java)) {
                    return InboxViewModel(repository, userPreferenceSettings) as T
                }
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
        }
    }
}
