package com.example.inboxzero.ui.screens.inbox

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.core.notificationlistening.service.NotificationIntentCache
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.ui.components.inbox.InboxPendingProcessBox
import com.example.inboxzero.ui.components.inbox.InboxSessionCard
import com.example.inboxzero.ui.components.inbox.InboxStatusHeader
import com.example.inboxzero.ui.components.inbox.uiDisplayTitle
import com.example.inboxzero.ui.components.shared.containers.CollapsibleContainer
import com.example.inboxzero.ui.components.shared.containers.SecondaryContainer
import com.example.inboxzero.ui.components.shared.pillrows.SegmentedPillRow
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiAmber
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiGoldDeep
import com.example.inboxzero.ui.theme.MorandiGreen
import com.example.inboxzero.ui.theme.MorandiPurple
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * InboxZero 首页智能防焦虑看板 (Tab 0: Inbox Screen)
 *
 * 注意力分层架构：
 * 1. 状态栏与筛选栏：轻量小胶囊 + 手势显隐软件性质分类筛选。
 * 2. 顶部待处理折叠块 (InboxPendingProcessBox)：所有未完成 AI 分析的新消息默认折叠于此，带原地跑动进度条与待处理计数提示。
 * 3. 核心焦点卡片区：已分析老消息稳居原位，未读呈 3D 清透立体光泽，双击已读原地转为磨砂雾面质感。
 * 4. 底部杂音收纳舱：低于阈值的消息静默折叠。
 */
@Composable
fun InboxScreen(
    viewModel: InboxViewModel,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val uiState by viewModel.uiState.collectAsState()

    var isStatusExpanded by rememberSaveable { mutableStateOf(false) }
    var statusInteractionTick by remember { mutableIntStateOf(0) }
    var isFilterBarVisible by rememberSaveable { mutableStateOf(true) }

    // 使用带前缀作用域的复合键区分待处理块与主列表中的同一会话卡片，防止展开/左划状态串位
    var expandedCardKey by rememberSaveable { mutableStateOf<String?>(null) }
    var revealedArchiveCardKey by rememberSaveable { mutableStateOf<String?>(null) }
    var isPendingBoxExpanded by rememberSaveable { mutableStateOf(false) }
    var isExpiredAuthExpanded by rememberSaveable { mutableStateOf(false) }
    var isNoiseVaultExpanded by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(isStatusExpanded, statusInteractionTick) {
        if (isStatusExpanded) {
            delay(4000L)
            isStatusExpanded = false
        }
    }

    // 若待处理消息全部清零，自动复位折叠状态
    LaunchedEffect(uiState.pendingMessageCount) {
        if (uiState.pendingMessageCount == 0) {
            isPendingBoxExpanded = false
        }
    }

    LaunchedEffect(uiState.expiredGoldenSessions.size) {
        if (uiState.expiredGoldenSessions.isEmpty()) {
            isExpiredAuthExpanded = false
        }
    }

    fun triggerHaptic() {
        if (uiState.isHapticEnabled) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    fun handleDoubleTapRead(cardKey: String, sessionId: String, isFromPendingBox: Boolean) {
        triggerHaptic()
        viewModel.markSessionAsRead(sessionId = sessionId, isFromPendingBox = isFromPendingBox)
        if (revealedArchiveCardKey == cardKey) {
            revealedArchiveCardKey = null
        }
    }

    fun handleArchiveSession(cardKey: String, sessionId: String, isFromPendingBox: Boolean) {
        triggerHaptic()
        viewModel.archiveSession(sessionId = sessionId, isFromPendingBox = isFromPendingBox)
        if (expandedCardKey == cardKey) expandedCardKey = null
        if (revealedArchiveCardKey == cardKey) revealedArchiveCardKey = null
    }

    fun handleSendInlineReply(cardKey: String, sessionId: String, replyText: String) {
        triggerHaptic()
        viewModel.sendInlineReply(sessionId, replyText)
        if (expandedCardKey == cardKey) expandedCardKey = null
        if (revealedArchiveCardKey == cardKey) revealedArchiveCardKey = null
    }

    fun handleCopyInstantCode(session: InboxSession, code: String) {
        triggerHaptic()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("InboxZeroCode", code))
        viewModel.markSessionAsRead(sessionId = session.sessionId, isFromPendingBox = false)
        Toast.makeText(
            context,
            strings.inboxToastCodeCopied.replace("%s", code),
            Toast.LENGTH_SHORT
        ).show()
    }

    fun handleOpenInstantSourceApp(session: InboxSession) {
        triggerHaptic()
        viewModel.markSessionAsRead(sessionId = session.sessionId, isFromPendingBox = false)
        val latestKey = session.messages.lastOrNull()?.systemKey
        val launched = NotificationIntentCache.launchSourceApp(
            context = context,
            packageName = session.packageName,
            systemKey = latestKey
        )
        if (!launched) {
            Toast.makeText(context, strings.inboxToastAppUnavailable, Toast.LENGTH_SHORT).show()
        }
    }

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
                    currentThreshold = uiState.thresholdScore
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
                        revealedArchiveCardKey = null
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

            if (!uiState.isLoading) {
                // =============================================================
                // 第三层：顶部待 AI 处理新消息紧凑折叠块（原地跑动进度条 + 待处理计数）
                // =============================================================
                AnimatedVisibility(
                    visible = uiState.isAiEnabled && uiState.pendingMessageCount > 0,
                    enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                    exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
                ) {
                    InboxPendingProcessBox(
                        pendingMessageCount = uiState.pendingMessageCount,
                        isExpanded = isPendingBoxExpanded,
                        onExpandChange = { isPendingBoxExpanded = it }
                    ) {
                        uiState.pendingSessions.forEach { pendingSession ->
                            val cardKey = "pending|${pendingSession.sessionId}"
                            key(cardKey) {
                                InboxSessionCard(
                                    session = pendingSession,
                                    threshold = uiState.thresholdScore,
                                    isExpanded = (expandedCardKey == cardKey),
                                    isArchiveRevealed = (revealedArchiveCardKey == cardKey),
                                    onExpandToggle = {
                                        expandedCardKey = if (expandedCardKey == cardKey) null else cardKey
                                    },
                                    onDoubleTapReadAndExpand = {
                                        handleDoubleTapRead(
                                            cardKey = cardKey,
                                            sessionId = pendingSession.sessionId,
                                            isFromPendingBox = true
                                        )
                                    },
                                    onArchiveRevealChange = { revealed ->
                                        if (revealed) {
                                            triggerHaptic()
                                            revealedArchiveCardKey = cardKey
                                        } else if (revealedArchiveCardKey == cardKey) {
                                            revealedArchiveCardKey = null
                                        }
                                    },
                                    onSendInlineReply = { sessionId, replyText ->
                                        handleSendInlineReply(cardKey, sessionId, replyText)
                                    },
                                    onArchiveConfirmed = { sessionId ->
                                        handleArchiveSession(
                                            cardKey = cardKey,
                                            sessionId = sessionId,
                                            isFromPendingBox = true
                                        )
                                    }
                                )
                            }
                        }
                    }
                }

                // =============================================================
                // 第四层-A：活跃短效验证码流沙金置顶队列（30s 倒计时）
                // =============================================================
                if (uiState.activeGoldenSessions.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        uiState.activeGoldenSessions.forEach { goldenSession ->
                            val cardKey = "gold|${goldenSession.sessionId}"
                            key(cardKey) {
                                InboxSessionCard(
                                    session = goldenSession,
                                    threshold = uiState.thresholdScore,
                                    isExpanded = (expandedCardKey == cardKey),
                                    isArchiveRevealed = (revealedArchiveCardKey == cardKey),
                                    onExpandToggle = {
                                        expandedCardKey = if (expandedCardKey == cardKey) null else cardKey
                                    },
                                    onDoubleTapReadAndExpand = {
                                        handleDoubleTapRead(
                                            cardKey = cardKey,
                                            sessionId = goldenSession.sessionId,
                                            isFromPendingBox = false
                                        )
                                    },
                                    onArchiveRevealChange = { revealed ->
                                        if (revealed) {
                                            triggerHaptic()
                                            revealedArchiveCardKey = cardKey
                                        } else if (revealedArchiveCardKey == cardKey) {
                                            revealedArchiveCardKey = null
                                        }
                                    },
                                    onSendInlineReply = { sessionId, replyText ->
                                        handleSendInlineReply(cardKey, sessionId, replyText)
                                    },
                                    onArchiveConfirmed = { sessionId ->
                                        handleArchiveSession(
                                            cardKey = cardKey,
                                            sessionId = sessionId,
                                            isFromPendingBox = false
                                        )
                                    },
                                    isBaselineMode = false,
                                    onCopyInstantCode = { code ->
                                        handleCopyInstantCode(goldenSession, code)
                                    },
                                    onOpenInstantApp = {
                                        handleOpenInstantSourceApp(goldenSession)
                                    }
                                )
                            }
                        }
                    }
                }

                // =============================================================
                // 第四层-B：紧贴金卡正下方的专属“⏳ 已过期的验证码”轻量折叠条（平时隐形 0 占位，与底部广告舱物理隔离）
                // =============================================================
                AnimatedVisibility(
                    visible = uiState.isAiEnabled && uiState.expiredGoldenSessions.isNotEmpty(),
                    enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                    exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
                ) {
                    CollapsibleContainer(
                        summaryLeftText = strings.inboxExpiredAuthTitle,
                        summaryRightHighlight = "${strings.inboxVaultFoldedPrefix} ${uiState.expiredGoldenSessions.size} ${strings.inboxVaultFoldedSuffix}".trim(),
                        summarySubtitle = null,
                        highlightColor = MorandiGoldDeep,
                        isExpanded = isExpiredAuthExpanded,
                        onExpandChange = { isExpiredAuthExpanded = it }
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
                                        .background(MorandiGoldDeep.copy(alpha = 0.14f))
                                        .border(0.8.dp, MorandiGoldDeep.copy(alpha = 0.42f), RoundedCornerShape(6.dp))
                                        .clickable {
                                            triggerHaptic()
                                            viewModel.clearAllExpiredGolden()
                                            isExpiredAuthExpanded = false
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = strings.inboxExpiredAuthBtnClear,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }

                            uiState.expiredGoldenSessions.forEach { expiredSession ->
                                val cardKey = "expired_gold|${expiredSession.sessionId}"
                                key(cardKey) {
                                    InboxSessionCard(
                                        session = expiredSession,
                                        threshold = uiState.thresholdScore,
                                        isExpanded = (expandedCardKey == cardKey),
                                        isArchiveRevealed = (revealedArchiveCardKey == cardKey),
                                        onExpandToggle = {
                                            expandedCardKey = if (expandedCardKey == cardKey) null else cardKey
                                        },
                                        onDoubleTapReadAndExpand = {
                                            handleDoubleTapRead(
                                                cardKey = cardKey,
                                                sessionId = expiredSession.sessionId,
                                                isFromPendingBox = false
                                            )
                                        },
                                        onArchiveRevealChange = { revealed ->
                                            if (revealed) {
                                                triggerHaptic()
                                                revealedArchiveCardKey = cardKey
                                            } else if (revealedArchiveCardKey == cardKey) {
                                                revealedArchiveCardKey = null
                                            }
                                        },
                                        onSendInlineReply = { sessionId, replyText ->
                                            handleSendInlineReply(cardKey, sessionId, replyText)
                                        },
                                        onArchiveConfirmed = { sessionId ->
                                            handleArchiveSession(
                                                cardKey = cardKey,
                                                sessionId = sessionId,
                                                isFromPendingBox = false
                                            )
                                        },
                                        onCopyInstantCode = { code ->
                                            handleCopyInstantCode(expiredSession, code)
                                        },
                                        onOpenInstantApp = {
                                            handleOpenInstantSourceApp(expiredSession)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // =============================================================
                // 第四层-C：常规核心已评估卡片列表 (严格按分数排序，快递取件码等长效待办常驻于此)
                // =============================================================
                if (uiState.activeGoldenSessions.isEmpty() &&
                    uiState.focusSessions.isEmpty() &&
                    uiState.pendingMessageCount == 0
                ) {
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
                } else if (uiState.focusSessions.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        uiState.focusSessions.forEach { session ->
                            val cardKey = "eval|${session.sessionId}"
                            key(cardKey) {
                                InboxSessionCard(
                                    session = session,
                                    threshold = uiState.thresholdScore,
                                    isExpanded = (expandedCardKey == cardKey),
                                    isArchiveRevealed = (revealedArchiveCardKey == cardKey),
                                    onExpandToggle = {
                                        expandedCardKey = if (expandedCardKey == cardKey) null else cardKey
                                    },
                                    onDoubleTapReadAndExpand = {
                                        handleDoubleTapRead(
                                            cardKey = cardKey,
                                            sessionId = session.sessionId,
                                            isFromPendingBox = false
                                        )
                                    },
                                    onArchiveRevealChange = { revealed ->
                                        if (revealed) {
                                            triggerHaptic()
                                            revealedArchiveCardKey = cardKey
                                        } else if (revealedArchiveCardKey == cardKey) {
                                            revealedArchiveCardKey = null
                                        }
                                    },
                                    onSendInlineReply = { sessionId, replyText ->
                                        handleSendInlineReply(cardKey, sessionId, replyText)
                                    },
                                    onArchiveConfirmed = { sessionId ->
                                        handleArchiveSession(
                                            cardKey = cardKey,
                                            sessionId = sessionId,
                                            isFromPendingBox = false
                                        )
                                    },
                                    isBaselineMode = !uiState.isAiEnabled,
                                    onCopyInstantCode = { code ->
                                        handleCopyInstantCode(session, code)
                                    },
                                    onOpenInstantApp = {
                                        handleOpenInstantSourceApp(session)
                                    }
                                )
                            }
                        }
                    }
                }

                // =============================================================
                // 第五层：底部低优与广告静默收纳舱
                // =============================================================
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
                                val cardKey = "noise|${noiseSession.sessionId}"
                                key(cardKey) {
                                    InboxSessionCard(
                                        session = noiseSession,
                                        threshold = uiState.thresholdScore,
                                        isExpanded = (expandedCardKey == cardKey),
                                        isArchiveRevealed = (revealedArchiveCardKey == cardKey),
                                        onExpandToggle = {
                                            expandedCardKey = if (expandedCardKey == cardKey) null else cardKey
                                        },
                                        onDoubleTapReadAndExpand = {
                                            handleDoubleTapRead(
                                                cardKey = cardKey,
                                                sessionId = noiseSession.sessionId,
                                                isFromPendingBox = false
                                            )
                                        },
                                        onArchiveRevealChange = { revealed ->
                                            if (revealed) {
                                                triggerHaptic()
                                                revealedArchiveCardKey = cardKey
                                            } else if (revealedArchiveCardKey == cardKey) {
                                                revealedArchiveCardKey = null
                                            }
                                        },
                                        onSendInlineReply = { sessionId, replyText ->
                                            handleSendInlineReply(cardKey, sessionId, replyText)
                                        },
                                        onArchiveConfirmed = { sessionId ->
                                            handleArchiveSession(
                                                cardKey = cardKey,
                                                sessionId = sessionId,
                                                isFromPendingBox = false
                                            )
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
