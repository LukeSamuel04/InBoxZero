package com.example.inboxzero.ui.screens.inbox

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.ui.components.inbox.InboxSessionCard
import com.example.inboxzero.ui.components.inbox.InboxStatusHeader
import com.example.inboxzero.ui.components.inbox.uiDisplayTitle
import com.example.inboxzero.ui.components.shared.containers.CollapsibleContainer
import com.example.inboxzero.ui.components.shared.containers.SecondaryContainer
import com.example.inboxzero.ui.components.shared.pillrows.SegmentedPillRow
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiAmber
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiGreen
import com.example.inboxzero.ui.theme.MorandiPurple
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * InboxZero 首页智能防焦虑看板 (Tab 0: Inbox Screen)
 *
 * 已全量接入 [InboxViewModel] 与底层 Room 数据库响应式数据流：
 * 1. 状态栏 (InboxStatusHeader)：默认折叠为顶部轻量小胶囊；点击展开大框，停止交互 4 秒后自动缩回。
 * 2. 筛选栏 (SegmentedPillRow)：默认常驻展示；手指上推浏览列表时平滑隐藏，下拉或点小胶囊时展开。
 * 3. 会话卡片与杂音收纳舱：100% 实时映射 SQLite `messages` 热宽表状态。
 */
@Composable
fun InboxScreen(
    viewModel: InboxViewModel,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val haptic = LocalHapticFeedback.current
    val uiState by viewModel.uiState.collectAsState()

    // --- 顶栏与卡片瞬态交互状态 (纯视觉显隐状态，业务数据全部由 ViewModel 驱动) ---
    var isStatusExpanded by rememberSaveable { mutableStateOf(false) }
    var statusInteractionTick by remember { mutableIntStateOf(0) }
    var isFilterBarVisible by rememberSaveable { mutableStateOf(true) }

    var expandedSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    var revealedArchiveSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    var isNoiseVaultExpanded by rememberSaveable { mutableStateOf(false) }

    // 仅当用户主动展开状态栏时，启动 4 秒无操作自动收起倒计时（连点“+ 模拟来信”自动续期）
    LaunchedEffect(isStatusExpanded, statusInteractionTick) {
        if (isStatusExpanded) {
            delay(4000L)
            isStatusExpanded = false
        }
    }

    fun triggerHaptic() {
        if (uiState.isHapticEnabled) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    fun handleDoubleTapReadAndExpand(sessionId: String) {
        triggerHaptic()
        viewModel.markSessionAsRead(sessionId)
        expandedSessionId = sessionId
    }

    fun handleArchiveSession(sessionId: String) {
        triggerHaptic()
        viewModel.archiveSession(sessionId)
        if (expandedSessionId == sessionId) expandedSessionId = null
        if (revealedArchiveSessionId == sessionId) revealedArchiveSessionId = null
    }

    fun handleSendInlineReply(sessionId: String, replyText: String) {
        triggerHaptic()
        viewModel.sendInlineReply(sessionId, replyText)
        if (expandedSessionId == sessionId) expandedSessionId = null
        if (revealedArchiveSessionId == sessionId) revealedArchiveSessionId = null
    }

    // 原始触摸位移监听：既不拦截子卡片点击/左划事件，又能确保列表较短无法滚动时上下滑动依然灵敏控制筛选栏显隐
    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    var verticalAccumulator = 0f
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull()
                        if (change != null && change.pressed) {
                            val delta = change.positionChangeIgnoreConsumed()
                            if (abs(delta.y) > abs(delta.x) * 1.2f) {
                                if ((delta.y > 0 && verticalAccumulator < 0) ||
                                    (delta.y < 0 && verticalAccumulator > 0)
                                ) {
                                    verticalAccumulator = 0f
                                }
                                verticalAccumulator += delta.y

                                if (verticalAccumulator > 28f) {
                                    if (!isFilterBarVisible) {
                                        isFilterBarVisible = true
                                    }
                                    verticalAccumulator = 0f
                                } else if (verticalAccumulator < -28f) {
                                    if (isFilterBarVisible) {
                                        isFilterBarVisible = false
                                    }
                                    if (isStatusExpanded) {
                                        isStatusExpanded = false
                                    }
                                    verticalAccumulator = 0f
                                }
                            }
                        } else {
                            verticalAccumulator = 0f
                        }
                    }
                }
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // =================================================================
            // 第一层：状态条区域（默认显示顶部轻量小胶囊；点击展开完整状态条与模拟按钮）
            // =================================================================
            AnimatedVisibility(
                visible = !isStatusExpanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                val activeFilterSuffix = if (!isFilterBarVisible && uiState.selectedCategoryTab > 0) {
                    val tabName = strings.inboxCategoryTabs.getOrNull(uiState.selectedCategoryTab) ?: ""
                    if (tabName.isNotBlank()) " · $tabName" else ""
                } else {
                    ""
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                isStatusExpanded = true
                                isFilterBarVisible = true
                                statusInteractionTick++
                            }
                        )
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.08f),
                        shape = CircleShape
                    ) {
                        Text(
                            text = "▾ ${if (uiState.isAiEnabled) strings.inboxStatusAiActive else strings.inboxStatusBaseline}$activeFilterSuffix",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = isStatusExpanded,
                enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
            ) {
                InboxStatusHeader(
                    isAiEngineEnabled = uiState.isAiEnabled,
                    currentThreshold = uiState.thresholdScore,
                    onSimulateMessageClick = {
                        triggerHaptic()
                        statusInteractionTick++
                        viewModel.simulateIncomingMessage()
                    }
                )
            }

            // =================================================================
            // 第二层：四大软件性质筛选栏
            // =================================================================
            AnimatedVisibility(
                visible = isFilterBarVisible,
                enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
            ) {
                SegmentedPillRow(
                    options = strings.inboxCategoryTabs,
                    selectedIndex = uiState.selectedCategoryTab,
                    onOptionSelected = { index ->
                        viewModel.selectCategoryTab(index)
                        revealedArchiveSessionId = null
                    },
                    optionColors = listOf(
                        null,
                        MorandiGreen,
                        MorandiBlue,
                        MorandiPurple,
                        MorandiAmber
                    )
                )
            }

            // =================================================================
            // 第三层：核心焦点会话卡片列表 (待分析青 > 高优红 > 中等橙 > 中低绿 > 纯白噪音)
            // =================================================================
            if (!uiState.isLoading) {
                if (uiState.focusSessions.isEmpty()) {
                    SecondaryContainer(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = strings.inboxEmptyTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MorandiGreen,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = strings.inboxEmptySubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        uiState.focusSessions.forEach { session ->
                            key(session.sessionId) {
                                InboxSessionCard(
                                    session = session,
                                    threshold = uiState.thresholdScore,
                                    isExpanded = (expandedSessionId == session.sessionId),
                                    isArchiveRevealed = (revealedArchiveSessionId == session.sessionId),
                                    onExpandToggle = {
                                        expandedSessionId =
                                            if (expandedSessionId == session.sessionId) null else session.sessionId
                                    },
                                    onDoubleTapReadAndExpand = {
                                        handleDoubleTapReadAndExpand(session.sessionId)
                                    },
                                    onArchiveRevealChange = { revealed ->
                                        if (revealed) {
                                            triggerHaptic()
                                            revealedArchiveSessionId = session.sessionId
                                        } else if (revealedArchiveSessionId == session.sessionId) {
                                            revealedArchiveSessionId = null
                                        }
                                    },
                                    onSendInlineReply = { sessionId, replyText ->
                                        handleSendInlineReply(sessionId, replyText)
                                    },
                                    onArchiveConfirmed = { sessionId ->
                                        handleArchiveSession(sessionId)
                                    },
                                    isBaselineMode = !uiState.isAiEnabled
                                )
                            }
                        }
                    }
                }

                // =================================================================
                // 第四层：底部低优与广告静默收纳舱
                // =================================================================
                if (uiState.foldedNoiseSessions.isNotEmpty()) {
                    val safetyPeekNames = remember(uiState.foldedNoiseSessions, strings) {
                        val topNames = uiState.foldedNoiseSessions.take(3).joinToString("、") { it.uiDisplayTitle }
                        val suffix = if (uiState.foldedNoiseSessions.size > 3) " ..." else ""
                        "${strings.inboxVaultPeekPrefix}$topNames$suffix"
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    CollapsibleContainer(
                        summaryLeftText = strings.inboxVaultTitle,
                        summaryRightHighlight = "${strings.inboxVaultFoldedPrefix} ${uiState.foldedNoiseSessions.size} ${strings.inboxVaultFoldedSuffix}",
                        summarySubtitle = safetyPeekNames,
                        highlightColor = MorandiGreen,
                        isExpanded = isNoiseVaultExpanded,
                        onExpandChange = { isNoiseVaultExpanded = it }
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(MorandiGreen.copy(alpha = 0.14f))
                                        .border(0.8.dp, MorandiGreen.copy(alpha = 0.40f), RoundedCornerShape(6.dp))
                                        .clickable {
                                            triggerHaptic()
                                            viewModel.clearAllFoldedNoise()
                                            isNoiseVaultExpanded = false
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = strings.inboxVaultBtnClearAll,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }

                            uiState.foldedNoiseSessions.forEach { noiseSession ->
                                key(noiseSession.sessionId) {
                                    InboxSessionCard(
                                        session = noiseSession,
                                        threshold = uiState.thresholdScore,
                                        isExpanded = (expandedSessionId == noiseSession.sessionId),
                                        isArchiveRevealed = (revealedArchiveSessionId == noiseSession.sessionId),
                                        onExpandToggle = {
                                            expandedSessionId =
                                                if (expandedSessionId == noiseSession.sessionId) null else noiseSession.sessionId
                                        },
                                        onDoubleTapReadAndExpand = {
                                            handleDoubleTapReadAndExpand(noiseSession.sessionId)
                                        },
                                        onArchiveRevealChange = { revealed ->
                                            if (revealed) {
                                                triggerHaptic()
                                                revealedArchiveSessionId = noiseSession.sessionId
                                            } else if (revealedArchiveSessionId == noiseSession.sessionId) {
                                                revealedArchiveSessionId = null
                                            }
                                        },
                                        onSendInlineReply = { sessionId, replyText ->
                                            handleSendInlineReply(sessionId, replyText)
                                        },
                                        onArchiveConfirmed = { sessionId ->
                                            handleArchiveSession(sessionId)
                                        },
                                        onPromotePriority = { sessionId ->
                                            triggerHaptic()
                                            viewModel.promoteSessionPriority(sessionId)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(96.dp))
        }
    }
}
