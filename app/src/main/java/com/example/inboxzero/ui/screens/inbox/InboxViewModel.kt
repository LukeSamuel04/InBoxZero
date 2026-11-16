package com.example.inboxzero.ui.screens.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.data.repository.MessageRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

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
 * 核心职责：
 * 1. 订阅 [MessageRepository.getActiveSessions] 真实数据库流与 [UserPreferenceSettings] 实验配置；
 * 2. 响应式完成分类过滤、Baseline/AI 双模式排序，以及焦点区与底部杂音收纳舱分流；
 * 3. 将所有前端手势交互（双击已读、左划归档、内联回复、人工提权、清空杂音、模拟来信）真实写回 SQLite。
 */
class InboxViewModel(
    private val repository: MessageRepository,
    private val userPreferenceSettings: UserPreferenceSettings
) : ViewModel() {

    private val _selectedCategoryTab = MutableStateFlow(0)
    private val simulationCounter = AtomicInteger(0)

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
        repository.getActiveSessions(),
        _selectedCategoryTab,
        filterPrefsFlow
    ) { sessions, selectedTab, prefs ->
        val categoryFiltered = if (selectedTab == 0) {
            sessions
        } else {
            sessions.filter { it.appCategory.tabIndex == selectedTab }
        }

        val (focusList, noiseList) = if (!prefs.isAiEnabled) {
            // 对照组 (Baseline 模式)：严格按最新到达时间倒序展示，不折叠杂音
            categoryFiltered.sortedByDescending { it.latestPostTime } to emptyList()
        } else {
            // 实验组 (AI 混合引擎模式)：待分析置顶 -> 未读优先于已读 -> 紧急度高分优先 -> 时间倒序
            val sorted = categoryFiltered.sortedWith(
                compareByDescending<InboxSession> { it.isAnalyzing }
                    .thenBy { it.isRead }
                    .thenByDescending { it.urgencyScore }
                    .thenByDescending { it.latestPostTime }
            )
            if (prefs.isAutoFoldEnabled) {
                val focus = sorted.filter { it.isAnalyzing || it.urgencyScore >= prefs.thresholdScore }
                val noise = sorted.filter { !it.isAnalyzing && it.urgencyScore < prefs.thresholdScore }
                focus to noise
            } else {
                sorted to emptyList()
            }
        }

        InboxUiState(
            isLoading = false,
            isAiEnabled = prefs.isAiEnabled,
            isAutoFoldEnabled = prefs.isAutoFoldEnabled,
            thresholdScore = prefs.thresholdScore,
            isHapticEnabled = prefs.isHapticEnabled,
            selectedCategoryTab = selectedTab,
            focusSessions = focusList,
            foldedNoiseSessions = noiseList
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = InboxUiState(isLoading = true)
    )

    // ==========================================
    // 用户交互写库指令
    // ==========================================

    fun selectCategoryTab(tabIndex: Int) {
        _selectedCategoryTab.value = tabIndex
    }

    fun markSessionAsRead(sessionId: String) {
        viewModelScope.launch {
            repository.markSessionAsRead(sessionId)
        }
    }

    fun archiveSession(sessionId: String) {
        viewModelScope.launch {
            repository.archiveSession(sessionId)
        }
    }

    fun sendInlineReply(sessionId: String, replyText: String) {
        if (replyText.isBlank()) return
        viewModelScope.launch {
            // TODO(Phase 4): 联动 NotificationActionStore 触发系统 RemoteInput 真实静默回复
            repository.markSessionRepliedAndArchived(sessionId)
        }
    }

    fun promoteSessionPriority(sessionId: String) {
        viewModelScope.launch {
            val promotedScore = maxOf(uiState.value.thresholdScore + 15, 75)
            repository.promoteSessionPriority(sessionId, promotedScore)
        }
    }

    fun clearAllFoldedNoise() {
        val noiseIds = uiState.value.foldedNoiseSessions.map { it.sessionId }
        if (noiseIds.isEmpty()) return
        viewModelScope.launch {
            repository.archiveSessions(noiseIds)
        }
    }

    /**
     * 顶栏“+ 模拟来信”按钮：真实写入热宽表 messages 与冷表 notification_raw_logs (处于待 AI 分析状态)
     */
    fun simulateIncomingMessage() {
        viewModelScope.launch {
            val step = simulationCounter.incrementAndGet()
            val now = System.currentTimeMillis()

            val simulatedMessage = when (step % 3) {
                1 -> InboxMessage(
                    systemKey = "sim_key_$now",
                    packageName = "com.tencent.mm",
                    appCategory = AppCategory.CHAT.code,
                    postTime = now,
                    title = "实验室 · 周博士",
                    content = "刚跑完第一批受试者的 NASA-TLX 量表方差分析，显著性 p < 0.01，快来实验室看结果！",
                    messageType = 1,
                    isMentioned = false,
                    senderName = "实验室 · 周博士"
                )
                2 -> InboxMessage(
                    systemKey = "sim_key_$now",
                    packageName = "com.alibaba.android.rimet",
                    appCategory = AppCategory.WORK.code,
                    postTime = now,
                    title = "毕设冲刺研发群",
                    content = "@你 我刚又提交了一版数据库索引优化，拉一下最新分支试试看",
                    messageType = 2,
                    isMentioned = true,
                    groupName = "毕设冲刺研发群",
                    senderName = "张学长"
                )
                else -> InboxMessage(
                    systemKey = "sim_key_$now",
                    packageName = "com.microsoft.office.outlook",
                    appCategory = AppCategory.WORK.code,
                    postTime = now,
                    title = "Academic Office",
                    content = "Reminder: Thesis defense room booking confirmation is due by 17:00 today.",
                    messageType = 1,
                    isMentioned = false,
                    senderName = "Academic Office"
                )
            }

            val simulatedRawExtras = """
                --- [${simulatedMessage.packageName} 原始包裹 (Simulated #$step)] ---
                android.title -> ${simulatedMessage.title}
                android.text -> ${simulatedMessage.content}
                sim.timestamp -> $now
            """.trimIndent()

            repository.insertMessage(
                inboxMessage = simulatedMessage,
                rawDataLog = simulatedRawExtras
            )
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
