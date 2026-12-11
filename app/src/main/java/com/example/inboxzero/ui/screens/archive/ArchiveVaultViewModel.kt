package com.example.inboxzero.ui.screens.archive

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.model.FeedbackRatingTier
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.data.repository.MessageRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * 历史归档消息库排序模式：
 * - [BY_ARCHIVED_TIME]: 默认按归档操作发生时间倒序，专治“刚刚手滑左划或一键清空杂音后立刻找回”；
 * - [BY_RECEIVED_TIME]: 按通知原始到达时间倒序，专治“按记忆时间线回溯某天的通知”。
 */
enum class ArchiveSortMode {
    BY_ARCHIVED_TIME,
    BY_RECEIVED_TIME
}

data class ArchiveVaultUiState(
    val isLoading: Boolean = true,
    val isAiEnabled: Boolean = true,
    val isHapticEnabled: Boolean = true,
    val sortMode: ArchiveSortMode = ArchiveSortMode.BY_ARCHIVED_TIME,
    val searchQuery: String = "",
    val selectedCategoryTab: Int = 0,
    val expandedSessionId: String? = null,
    val totalArchivedSessions: Int = 0,
    val totalArchivedMessages: Int = 0,
    val visibleSessions: List<InboxSession> = emptyList()
)

private data class ArchiveQueryFilter(
    val sortMode: ArchiveSortMode,
    val searchQuery: String,
    val selectedCategoryTab: Int,
    val expandedSessionId: String?
)

class ArchiveVaultViewModel(
    private val repository: MessageRepository,
    userPreferenceSettings: UserPreferenceSettings
) : ViewModel() {

    private val _sortMode = MutableStateFlow(ArchiveSortMode.BY_ARCHIVED_TIME)
    private val _searchQuery = MutableStateFlow("")
    private val _selectedCategoryTab = MutableStateFlow(0)
    private val _expandedSessionId = MutableStateFlow<String?>(null)

    private val queryFilterFlow = combine(
        _sortMode,
        _searchQuery,
        _selectedCategoryTab,
        _expandedSessionId
    ) { sortMode, searchQuery, selectedCategoryTab, expandedSessionId ->
        ArchiveQueryFilter(
            sortMode = sortMode,
            searchQuery = searchQuery,
            selectedCategoryTab = selectedCategoryTab,
            expandedSessionId = expandedSessionId
        )
    }

    val uiState: StateFlow<ArchiveVaultUiState> = combine(
        repository.getArchivedSessions(),
        queryFilterFlow,
        userPreferenceSettings.isAiEngineEnabled,
        userPreferenceSettings.isHapticEnabled
    ) { allArchivedSessions, filter, isAiEnabled, isHapticEnabled ->
        val totalMessages = allArchivedSessions.sumOf { it.messages.size }
        val filteredAndSorted = filterAndSortArchivedSessions(
            sessions = allArchivedSessions,
            sortMode = filter.sortMode,
            searchQuery = filter.searchQuery,
            selectedCategoryTab = filter.selectedCategoryTab
        )
        val validExpandedId = filter.expandedSessionId?.takeIf { targetId ->
            filteredAndSorted.any { it.sessionId == targetId }
        }

        ArchiveVaultUiState(
            isLoading = false,
            isAiEnabled = isAiEnabled,
            isHapticEnabled = isHapticEnabled,
            sortMode = filter.sortMode,
            searchQuery = filter.searchQuery,
            selectedCategoryTab = filter.selectedCategoryTab,
            expandedSessionId = validExpandedId,
            totalArchivedSessions = allArchivedSessions.size,
            totalArchivedMessages = totalMessages,
            visibleSessions = filteredAndSorted
        )
    }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = ArchiveVaultUiState()
        )

    fun setSortMode(mode: ArchiveSortMode) {
        _sortMode.value = mode
    }

    fun toggleSortMode() {
        _sortMode.value = when (_sortMode.value) {
            ArchiveSortMode.BY_ARCHIVED_TIME -> ArchiveSortMode.BY_RECEIVED_TIME
            ArchiveSortMode.BY_RECEIVED_TIME -> ArchiveSortMode.BY_ARCHIVED_TIME
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectCategoryTab(tabIndex: Int) {
        _selectedCategoryTab.value = tabIndex
    }

    fun toggleSessionExpanded(sessionId: String) {
        _expandedSessionId.value = if (_expandedSessionId.value == sessionId) {
            null
        } else {
            sessionId
        }
    }

    fun restoreSessionToInbox(sessionId: String) {
        if (_expandedSessionId.value == sessionId) {
            _expandedSessionId.value = null
        }
        viewModelScope.launch {
            repository.restoreArchivedSession(sessionId)
        }
    }

    fun confirmSessionFeedbackAccurate(sessionId: String) {
        viewModelScope.launch {
            repository.confirmArchivedSessionFeedbackAccurate(sessionId)
        }
    }

    fun submitSessionTierCorrection(sessionId: String, tier: FeedbackRatingTier) {
        viewModelScope.launch {
            repository.submitArchivedSessionTierCorrection(sessionId, tier)
        }
    }

    fun resetSessionFeedback(sessionId: String) {
        viewModelScope.launch {
            repository.resetArchivedSessionFeedback(sessionId)
        }
    }

    companion object {
        /**
         * 纯函数过滤与双时间轴排序（零 Android 框架依赖，便于 JVM 单元测试覆盖）
         */
        internal fun filterAndSortArchivedSessions(
            sessions: List<InboxSession>,
            sortMode: ArchiveSortMode,
            searchQuery: String,
            selectedCategoryTab: Int
        ): List<InboxSession> {
            val tokens = searchQuery
                .trim()
                .lowercase(Locale.ROOT)
                .split(Regex("\\s+"))
                .filter { it.isNotEmpty() }

            val filtered = sessions.filter { session ->
                val matchesCategory = (selectedCategoryTab == 0) ||
                    (session.appCategory.tabIndex == selectedCategoryTab)
                if (!matchesCategory) return@filter false

                if (tokens.isEmpty()) return@filter true

                tokens.all { token -> sessionMatchesToken(session, token) }
            }

            return when (sortMode) {
                ArchiveSortMode.BY_ARCHIVED_TIME -> {
                    filtered.sortedWith(
                        compareByDescending<InboxSession> { it.latestArchivedAt ?: it.latestPostTime }
                            .thenByDescending { it.latestPostTime }
                            .thenBy { it.sessionId }
                    )
                }

                ArchiveSortMode.BY_RECEIVED_TIME -> {
                    filtered.sortedWith(
                        compareByDescending<InboxSession> { it.latestPostTime }
                            .thenByDescending { it.latestArchivedAt ?: 0L }
                            .thenBy { it.sessionId }
                    )
                }
            }
        }

        private fun sessionMatchesToken(session: InboxSession, token: String): Boolean {
            if (session.senderName.lowercase(Locale.ROOT).contains(token)) return true
            if (session.groupName?.lowercase(Locale.ROOT)?.contains(token) == true) return true
            if (session.appDisplayName.lowercase(Locale.ROOT).contains(token)) return true
            if (session.aiSummary?.lowercase(Locale.ROOT)?.contains(token) == true) return true
            if (session.extractedCode?.lowercase(Locale.ROOT)?.contains(token) == true) return true

            return session.messages.any { msg ->
                msg.title.lowercase(Locale.ROOT).contains(token) ||
                    msg.content.lowercase(Locale.ROOT).contains(token) ||
                    msg.senderName.lowercase(Locale.ROOT).contains(token)
            }
        }

        fun provideFactory(
            repository: MessageRepository,
            userPreferenceSettings: UserPreferenceSettings
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                if (modelClass.isAssignableFrom(ArchiveVaultViewModel::class.java)) {
                    return ArchiveVaultViewModel(repository, userPreferenceSettings) as T
                }
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
        }
    }
}
