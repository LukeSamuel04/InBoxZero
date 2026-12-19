package com.example.inboxzero.ui.screens.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.local.messages.ArchiveMethodCode
import com.example.inboxzero.data.model.FeedbackRatingTier
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.data.model.InterceptRule
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.model.RuleTargetType
import com.example.inboxzero.data.model.UserFeedbackState
import com.example.inboxzero.data.repository.MessageRepository
import com.example.inboxzero.data.repository.RuleRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 卡片当前在看板中的物理分区枚举（用于实现“模式 A：展开态原地锁位防手滑，收起卡片后才移位”）
 */
enum class InboxCardZone {
    PENDING,
    ACTIVE_GOLDEN,
    EXPIRED_GOLDEN,
    FOCUS,
    NOISE_VAULT
}

private data class PinnedExpandedLock(
    val cardKey: String,
    val sessionId: String,
    val zone: InboxCardZone,
    val frozenSortScore: Int,
    val frozenPostTime: Long,
    val frozenIsRead: Boolean,
    val frozenIsPinnedAtTierTop: Boolean
)

/**
 * 首页智能防焦虑看板 UI 状态契约
 */
data class InboxUiState(
    val isLoading: Boolean = true,
    val isUsageTrackingEnabled: Boolean = true,
    val isMessageListeningEnabled: Boolean = true,
    val isAiEnabled: Boolean = true,
    val isAutoFoldEnabled: Boolean = true,
    val thresholdIndex: Int = UserPreferenceSettings.DEFAULT_THRESHOLD_INDEX,
    val thresholdScore: Int = UserPreferenceSettings.NOISE_VAULT_SCORE_CEILING,
    val spamFoldThreshold: Float = UserPreferenceSettings.spamFoldThresholdForIndex(UserPreferenceSettings.DEFAULT_THRESHOLD_INDEX),
    val isHapticEnabled: Boolean = true,
    val selectedCategoryTab: Int = 0,
    val expandedCardKey: String? = null,
    val pendingSessions: List<InboxSession> = emptyList(),
    val pendingMessageCount: Int = 0,
    val activeGoldenSessions: List<InboxSession> = emptyList(),
    val expiredGoldenSessions: List<InboxSession> = emptyList(),
    val focusSessions: List<InboxSession> = emptyList(),
    val foldedNoiseSessions: List<InboxSession> = emptyList(),
    val sessionRuleActions: Map<String, RuleActionType> = emptyMap(),
    val directSessionRuleActions: Map<String, RuleActionType> = emptyMap(),
    val mutedAppPackages: Set<String> = emptySet()
)

private data class FilterPrefsSnapshot(
    val isUsageTrackingEnabled: Boolean,
    val isMessageListeningEnabled: Boolean,
    val isAiEnabled: Boolean,
    val isAutoFoldEnabled: Boolean,
    val thresholdIndex: Int,
    val thresholdScore: Int,
    val spamFoldThreshold: Float,
    val isHapticEnabled: Boolean
)

/**
 * 看板状态中枢 (Inbox ViewModel)
 *
 * 核心交互规则：
 * 1. 短效验证金卡队列：未读排前、已读磨砂沉在金卡队列底部；满 30s 自动转入紧贴金卡下方的专属过期折叠条；
 * 2. 评分反馈模式 A（展开锁位）：卡片处于展开态时，无论用户在五档磁吸滑块上如何调整档位，卡片仅实时预览变色，
 *    物理分区与排序锚点完全锁定不动（可随时重拉或点恢复原判）；当用户收起卡片或左滑归档时再释放锁位完成归位。
 */
class InboxViewModel(
    private val repository: MessageRepository,
    private val userPreferenceSettings: UserPreferenceSettings,
    private val ruleRepository: RuleRepository? = null
) : ViewModel() {

    private val _selectedCategoryTab = MutableStateFlow(0)
    private val _pinnedLock = MutableStateFlow<PinnedExpandedLock?>(null)

    // 单路共享快照流：避免到期退火协程与 uiState 双重订阅导致全表消息双倍聚合
    private val sharedInboxSnapshotFlow = repository.getActiveInboxSnapshot()
        .shareIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            replay = 1
        )

    init {
        observeAndScheduleInstantCardExpirations()
    }

    private fun observeAndScheduleInstantCardExpirations() {
        viewModelScope.launch(Dispatchers.Default) {
            repository.demoteExpiredTimeSensitiveMessages()
            repository.demoteExpiredPrivacyBlindBoxes()

            sharedInboxSnapshotFlow.collectLatest { snapshot ->
                val instantDeadlines = snapshot.evaluatedSessions
                    .asSequence()
                    .filter { it.isInstantActive && it.expireAtMillis != null }
                    .mapNotNull { it.expireAtMillis }
                val privacyBlindDeadlines = snapshot.evaluatedSessions
                    .asSequence()
                    .mapNotNull { it.privacyHighTierExpireAtMillis }
                val allDeadlines = (instantDeadlines + privacyBlindDeadlines).toList()

                if (allDeadlines.isEmpty()) return@collectLatest

                val now = System.currentTimeMillis()
                val earliestExpireAt = allDeadlines.min()
                val waitMs = (earliestExpireAt - now).coerceAtLeast(0L)

                if (waitMs > 0L) {
                    delay(waitMs + 30L)
                }
                repository.demoteExpiredTimeSensitiveMessages()
                repository.demoteExpiredPrivacyBlindBoxes()
            }
        }
    }

    private val capabilitySwitchesFlow = combine(
        userPreferenceSettings.isUsageTrackingEnabled,
        userPreferenceSettings.isMessageListeningEnabled,
        userPreferenceSettings.isAiEngineEnabled
    ) { isUsageEnabled, isMessageEnabled, isAiEnabled ->
        Triple(isUsageEnabled, isMessageEnabled, isMessageEnabled && isAiEnabled)
    }

    private val filterPrefsFlow = combine(
        capabilitySwitchesFlow,
        userPreferenceSettings.isAutoFoldNoise,
        userPreferenceSettings.thresholdIndex,
        userPreferenceSettings.isHapticEnabled
    ) { (isUsageEnabled, isMessageEnabled, isAiEnabled), isAutoFold, thresholdIndex, isHaptic ->
        val safeIdx = thresholdIndex.coerceIn(0, UserPreferenceSettings.MAX_THRESHOLD_INDEX)
        FilterPrefsSnapshot(
            isUsageTrackingEnabled = isUsageEnabled,
            isMessageListeningEnabled = isMessageEnabled,
            isAiEnabled = isAiEnabled,
            isAutoFoldEnabled = isAutoFold,
            thresholdIndex = safeIdx,
            thresholdScore = UserPreferenceSettings.NOISE_VAULT_SCORE_CEILING,
            spamFoldThreshold = UserPreferenceSettings.spamFoldThresholdForIndex(safeIdx),
            isHapticEnabled = isHaptic
        )
    }

    private val rulesFlow: Flow<List<InterceptRule>> =
        ruleRepository?.getAllRulesFlow() ?: flowOf(emptyList())

    val uiState: StateFlow<InboxUiState> = combine(
        sharedInboxSnapshotFlow,
        _selectedCategoryTab,
        filterPrefsFlow,
        _pinnedLock,
        rulesFlow
    ) { snapshot, selectedTab, prefs, lock, allRules ->
        val enabledRules = allRules.filter { it.isEnabled }
        fun List<InboxSession>.filterByTab(): List<InboxSession> {
            return if (selectedTab == 0) {
                this
            } else {
                filter { it.appCategory.tabIndex == selectedTab }
            }
        }

        if (!prefs.isMessageListeningEnabled) {
            InboxUiState(
                isLoading = false,
                isUsageTrackingEnabled = prefs.isUsageTrackingEnabled,
                isMessageListeningEnabled = false,
                isAiEnabled = false,
                isAutoFoldEnabled = prefs.isAutoFoldEnabled,
                thresholdIndex = prefs.thresholdIndex,
                thresholdScore = prefs.thresholdScore,
                spamFoldThreshold = prefs.spamFoldThreshold,
                isHapticEnabled = prefs.isHapticEnabled,
                selectedCategoryTab = selectedTab,
                expandedCardKey = null,
                pendingSessions = emptyList(),
                pendingMessageCount = 0,
                activeGoldenSessions = emptyList(),
                expiredGoldenSessions = emptyList(),
                focusSessions = emptyList(),
                foldedNoiseSessions = emptyList()
            )
        } else if (!prefs.isAiEnabled) {
            val chronoList = snapshot.allChronologicalSessions
                .filterByTab()
                .sortedByDescending { it.latestPostTime }

            InboxUiState(
                isLoading = false,
                isUsageTrackingEnabled = prefs.isUsageTrackingEnabled,
                isMessageListeningEnabled = true,
                isAiEnabled = false,
                isAutoFoldEnabled = prefs.isAutoFoldEnabled,
                thresholdIndex = prefs.thresholdIndex,
                thresholdScore = prefs.thresholdScore,
                spamFoldThreshold = prefs.spamFoldThreshold,
                isHapticEnabled = prefs.isHapticEnabled,
                selectedCategoryTab = selectedTab,
                expandedCardKey = lock?.cardKey,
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
            val activeEvalLock = lock?.takeIf { l ->
                l.zone != InboxCardZone.PENDING && evaluatedFiltered.any { it.sessionId == l.sessionId }
            }

            fun resolveEffectiveZone(session: InboxSession): InboxCardZone {
                if (activeEvalLock != null && session.sessionId == activeEvalLock.sessionId) {
                    return activeEvalLock.zone
                }
                return when {
                    session.isInstantActive -> InboxCardZone.ACTIVE_GOLDEN
                    session.isInstantExpired -> InboxCardZone.EXPIRED_GOLDEN
                    prefs.isAutoFoldEnabled && session.urgencyScore < prefs.thresholdScore -> InboxCardZone.NOISE_VAULT
                    else -> InboxCardZone.FOCUS
                }
            }

            val byZone = evaluatedFiltered.groupBy { resolveEffectiveZone(it) }

            val sortedActiveGolden = byZone[InboxCardZone.ACTIVE_GOLDEN]
                .orEmpty()
                .sortedWith(
                    compareBy<InboxSession> { s ->
                        if (s.sessionId == activeEvalLock?.sessionId) activeEvalLock.frozenIsRead else s.isRead
                    }
                        .thenByDescending { s ->
                            if (s.sessionId == activeEvalLock?.sessionId) activeEvalLock.frozenPostTime else s.latestPostTime
                        }
                        .thenBy { it.sessionId }
                )

            val sortedExpiredGolden = byZone[InboxCardZone.EXPIRED_GOLDEN]
                .orEmpty()
                .sortedWith(
                    compareByDescending<InboxSession> { s ->
                        if (s.sessionId == activeEvalLock?.sessionId) activeEvalLock.frozenPostTime else s.latestPostTime
                    }
                        .thenBy { it.sessionId }
                )

            val scoreComparator = compareByDescending<InboxSession> { s ->
                val effectiveScore = if (s.sessionId == activeEvalLock?.sessionId) {
                    activeEvalLock.frozenSortScore
                } else {
                    s.urgencyScore
                }
                priorityTierBandOf(effectiveScore)
            }
                .thenByDescending { s ->
                    if (s.sessionId == activeEvalLock?.sessionId) {
                        activeEvalLock.frozenIsPinnedAtTierTop
                    } else {
                        s.isPinnedAtTierTop
                    }
                }
                .thenByDescending { s ->
                    if (s.sessionId == activeEvalLock?.sessionId) activeEvalLock.frozenSortScore else s.urgencyScore
                }
                .thenByDescending { s ->
                    if (s.sessionId == activeEvalLock?.sessionId) activeEvalLock.frozenPostTime else s.latestPostTime
                }
                .thenBy { it.sessionId }

            val sortedFocus = byZone[InboxCardZone.FOCUS].orEmpty().sortedWith(scoreComparator)
            val sortedNoise = byZone[InboxCardZone.NOISE_VAULT].orEmpty().sortedWith(scoreComparator)

            val effectiveExpandedKey = when {
                lock == null -> null
                lock.zone == InboxCardZone.PENDING && filteredPending.any { it.sessionId == lock.sessionId } -> lock.cardKey
                activeEvalLock != null -> activeEvalLock.cardKey
                else -> null
            }

            val allVisibleSessions = filteredPending +
                sortedActiveGolden +
                sortedExpiredGolden +
                sortedFocus +
                sortedNoise
            val ruleActionsBySession = if (enabledRules.isEmpty()) {
                emptyMap()
            } else {
                buildMap {
                    for (session in allVisibleSessions) {
                        val action = RuleRepository.resolveSessionSourceRuleAction(session, enabledRules)
                        if (action != null) {
                            put(session.sessionId, action)
                        }
                    }
                }
            }
            val directRuleActionsBySession = if (enabledRules.isEmpty()) {
                emptyMap()
            } else {
                buildMap {
                    for (session in allVisibleSessions) {
                        val action = RuleRepository.resolveDirectSessionOnlyRuleAction(session, enabledRules)
                        if (action != null) {
                            put(session.sessionId, action)
                        }
                    }
                }
            }
            val mutedApps = if (enabledRules.isEmpty()) {
                emptySet()
            } else {
                enabledRules
                    .asSequence()
                    .filter {
                        it.targetType == RuleTargetType.APP_PACKAGE &&
                            it.actionType == RuleActionType.BLACKLIST
                    }
                    .map { RuleRepository.normalizeMatchKey(it.matchValue) }
                    .filter { it.isNotEmpty() }
                    .toSet()
            }

            InboxUiState(
                isLoading = false,
                isUsageTrackingEnabled = prefs.isUsageTrackingEnabled,
                isMessageListeningEnabled = true,
                isAiEnabled = true,
                isAutoFoldEnabled = prefs.isAutoFoldEnabled,
                thresholdIndex = prefs.thresholdIndex,
                thresholdScore = prefs.thresholdScore,
                spamFoldThreshold = prefs.spamFoldThreshold,
                isHapticEnabled = prefs.isHapticEnabled,
                selectedCategoryTab = selectedTab,
                expandedCardKey = effectiveExpandedKey,
                pendingSessions = filteredPending,
                pendingMessageCount = filteredPendingMsgCount,
                activeGoldenSessions = sortedActiveGolden,
                expiredGoldenSessions = sortedExpiredGolden,
                focusSessions = sortedFocus,
                foldedNoiseSessions = sortedNoise,
                sessionRuleActions = ruleActionsBySession,
                directSessionRuleActions = directRuleActionsBySession,
                mutedAppPackages = mutedApps
            )
        }
    }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = InboxUiState(isLoading = true)
        )

    /**
     * 切换卡片展开/收起状态（模式 A 核心控制点）：
     * - 展开时：快照当前物理分区与排序锚点，防止调滑块时卡片乱飞；
     * - 收起时：释放锁位使卡片平滑归位；若刚被手动改判为“即时”档，从收起这一刻起刷新满额 30s 倒计时。
     */
    fun toggleCardExpanded(
        cardKey: String,
        session: InboxSession,
        zone: InboxCardZone
    ) {
        val previousLock = _pinnedLock.value
        if (previousLock != null) {
            finalizeClosingCardIfNeeded(previousLock.sessionId)
        }

        if (previousLock?.cardKey == cardKey) {
            _pinnedLock.value = null
        } else {
            _pinnedLock.value = PinnedExpandedLock(
                cardKey = cardKey,
                sessionId = session.sessionId,
                zone = zone,
                frozenSortScore = session.urgencyScore,
                frozenPostTime = session.latestPostTime,
                frozenIsRead = session.isRead,
                frozenIsPinnedAtTierTop = session.isPinnedAtTierTop
            )
        }
    }

    fun collapseExpandedCardIfMatching(sessionId: String) {
        val currentLock = _pinnedLock.value ?: return
        if (currentLock.sessionId == sessionId) {
            finalizeClosingCardIfNeeded(currentLock.sessionId)
            _pinnedLock.value = null
        }
    }

    private fun finalizeClosingCardIfNeeded(closingSessionId: String) {
        val currentState = uiState.value
        val allEvaluated = currentState.activeGoldenSessions +
            currentState.expiredGoldenSessions +
            currentState.focusSessions +
            currentState.foldedNoiseSessions

        val target = allEvaluated.firstOrNull { it.sessionId == closingSessionId } ?: return
        if (target.feedbackState == UserFeedbackState.CORRECTED &&
            target.userTargetTier == FeedbackRatingTier.INSTANT
        ) {
            viewModelScope.launch {
                repository.refreshSessionInstantCountdown(closingSessionId)
            }
        }
    }

    fun selectCategoryTab(tabIndex: Int) {
        _pinnedLock.value?.let { finalizeClosingCardIfNeeded(it.sessionId) }
        _pinnedLock.value = null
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
        if (_pinnedLock.value?.sessionId == sessionId) {
            _pinnedLock.value = null
        }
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

    fun confirmSessionFeedbackAccurate(sessionId: String) {
        viewModelScope.launch {
            repository.confirmSessionFeedbackAccurate(sessionId)
        }
    }

    fun submitSessionTierCorrection(sessionId: String, tier: FeedbackRatingTier) {
        viewModelScope.launch {
            repository.submitSessionTierCorrection(sessionId, tier)
        }
    }

    fun resetSessionFeedback(sessionId: String) {
        viewModelScope.launch {
            repository.resetSessionFeedback(sessionId)
        }
    }

    fun clearAllExpiredGolden() {
        val expiredIds = uiState.value.expiredGoldenSessions.map { it.sessionId }
        if (expiredIds.isEmpty()) return
        if (_pinnedLock.value?.sessionId in expiredIds) {
            _pinnedLock.value = null
        }
        viewModelScope.launch {
            repository.archiveEvaluatedSessions(
                sessionIds = expiredIds,
                archiveMethod = ArchiveMethodCode.EXPIRED_AUTH_CLEAR
            )
        }
    }

    fun clearAllFoldedNoise() {
        val noiseIds = uiState.value.foldedNoiseSessions.map { it.sessionId }
        if (noiseIds.isEmpty()) return
        if (_pinnedLock.value?.sessionId in noiseIds) {
            _pinnedLock.value = null
        }
        viewModelScope.launch {
            repository.archiveEvaluatedSessions(
                sessionIds = noiseIds,
                archiveMethod = ArchiveMethodCode.VAULT_BATCH_CLEAR
            )
        }
    }

    /**
     * 将看板前台实测的会话审阅与扫视毫秒数批量写入数据库
     */
    fun recordSessionViewDurations(deltasBySessionId: Map<String, Long>) {
        if (deltasBySessionId.isEmpty()) return
        val snapshot = HashMap(deltasBySessionId)
        viewModelScope.launch {
            repository.recordSessionViewDurations(snapshot)
        }
    }

    fun toggleSessionSourceRule(
        session: InboxSession,
        targetAction: RuleActionType,
        onResult: (RuleActionType?) -> Unit = {}
    ) {
        val repo = ruleRepository ?: return
        val sourceTitle = RuleRepository.resolveCanonicalSourceTitle(session)
        val isFeedPush = FeedAndServiceParser.isFeedPushTrack(session.senderId)
        viewModelScope.launch {
            val resultingAction = repo.toggleSessionSourceRule(
                sourceTitle = sourceTitle,
                packageName = session.packageName,
                targetAction = targetAction,
                isFeedPushTrack = isFeedPush
            )
            onResult(resultingAction)
        }
    }

    fun ensureSessionPushOnlyMuted(
        session: InboxSession,
        onResult: (Boolean) -> Unit = {}
    ) {
        val repo = ruleRepository ?: return
        val sourceTitle = RuleRepository.resolveCanonicalSourceTitle(session)
        viewModelScope.launch {
            val applied = repo.ensureSessionSourceRule(
                sourceTitle = sourceTitle,
                packageName = session.packageName,
                targetAction = RuleActionType.BLACKLIST,
                isFeedPushTrack = true
            )
            onResult(applied)
        }
    }

    fun setAppPackageMuted(
        session: InboxSession,
        muted: Boolean,
        clearMainCardSourceMute: Boolean = false,
        onResult: (Boolean) -> Unit = {}
    ) {
        val repo = ruleRepository ?: return
        if (muted && FeedAndServiceParser.isProtectedCommunicationPackage(session.packageName)) return
        viewModelScope.launch {
            val isNowMuted = repo.setAppPackageMuted(
                packageName = session.packageName,
                appDisplayName = session.appDisplayName,
                muted = muted
            )
            if (!muted && clearMainCardSourceMute) {
                repo.clearSessionSourceBlacklistIfPresent(
                    sourceTitle = session.senderName,
                    packageName = session.packageName
                )
            }
            onResult(isNowMuted)
        }
    }

    companion object {
        internal fun priorityTierBandOf(score: Int): Int = when {
            score >= 70 -> 3
            score >= 45 -> 2
            score >= 20 -> 1
            else -> 0
        }

        internal fun sortSessionsWithTierTopPinning(sessions: List<InboxSession>): List<InboxSession> {
            return sessions.sortedWith(
                compareByDescending<InboxSession> { priorityTierBandOf(it.urgencyScore) }
                    .thenByDescending { it.isPinnedAtTierTop }
                    .thenByDescending { it.urgencyScore }
                    .thenByDescending { it.latestPostTime }
                    .thenBy { it.sessionId }
            )
        }

        fun provideFactory(
            repository: MessageRepository,
            userPreferenceSettings: UserPreferenceSettings,
            ruleRepository: RuleRepository? = null
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                if (modelClass.isAssignableFrom(InboxViewModel::class.java)) {
                    return InboxViewModel(repository, userPreferenceSettings, ruleRepository) as T
                }
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
        }
    }
}
