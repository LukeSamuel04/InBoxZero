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
    val pendingSessions: List<InboxSession> = emptyList(),
    val pendingMessageCount: Int = 0,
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
 * 1. 双轨分流：所有尚未完成分析的新消息统一进入顶部 [InboxUiState.pendingSessions] 折叠块，
 *    而已完成分析的老消息保持原位置和样式不变，直至新消息分析完毕后无缝更新；
 * 2. 空间稳定排序：已读与未读严格共享同一套紧急度排序规则（双击已读仅改变为磨砂材质，绝不跳动位置或下沉倒挂）；
 * 3. 精准写库：分别针对待处理折叠块与已评估列表执行精细化状态写入，防止误删未读新来信。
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
            // 对照组 (Baseline 模式)：无 AI 待处理折叠块，全量消息严格按最新到达时间倒序展示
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
                focusSessions = chronoList,
                foldedNoiseSessions = emptyList()
            )
        } else {
            // 实验组 (AI 引擎模式)：
            // 1. 待处理折叠块：仅收纳 aiProcessStatus == 0 的新消息，按到达时间倒序排列
            val filteredPending = snapshot.pendingSessions
                .filterByTab()
                .sortedByDescending { it.latestPostTime }
            val filteredPendingMsgCount = filteredPending.sumOf { it.messages.size }

            // 2. 已评估稳态列表：严格按紧急度分数排序（已读与未读保持完全一致的排序顺位，不发生跳变倒挂）
            val sortedEvaluated = snapshot.evaluatedSessions
                .filterByTab()
                .sortedWith(
                    compareByDescending<InboxSession> { it.urgencyScore }
                        .thenByDescending { it.latestPostTime }
                        .thenBy { it.sessionId }
                )

            val (focusList, noiseList) = if (prefs.isAutoFoldEnabled) {
                val focus = sortedEvaluated.filter { it.urgencyScore >= prefs.thresholdScore }
                val noise = sortedEvaluated.filter { it.urgencyScore < prefs.thresholdScore }
                focus to noise
            } else {
                sortedEvaluated to emptyList()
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
                focusSessions = focusList,
                foldedNoiseSessions = noiseList
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = InboxUiState(isLoading = true)
    )

    // ==========================================
    // 用户交互写库指令 (精准区分待处理折叠块 vs 已评估列表)
    // ==========================================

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
            repository.archiveEvaluatedSessions(noiseIds)
        }
    }

    /**
     * 顶栏“+ 模拟来信”按钮：真实写入热宽表与冷库表 (新消息进入顶部待处理进度折叠块，已评估老卡片位置样式保持不变)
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
