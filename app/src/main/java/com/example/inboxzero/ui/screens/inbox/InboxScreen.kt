package com.example.inboxzero.ui.screens.inbox

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.core.notificationlistening.service.NotificationIntentCache
import com.example.inboxzero.core.notificationlistening.service.WindowLaunchOutcome
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.repository.RuleRepository
import com.example.inboxzero.ui.components.inbox.InboxPendingProcessBox
import com.example.inboxzero.ui.components.inbox.InboxSessionCard
import com.example.inboxzero.ui.components.inbox.SourceRuleCardArchetype
import com.example.inboxzero.ui.components.inbox.resolveLocalizedTitle
import com.example.inboxzero.ui.components.inbox.resolveSourceRuleCardArchetype
import com.example.inboxzero.ui.components.shared.containers.CollapsibleContainer
import com.example.inboxzero.ui.components.shared.containers.SecondaryContainer
import com.example.inboxzero.ui.components.shared.dialogs.MuteEntireAppConfirmDialog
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
 * 1. 状态栏与筛选栏：轻量小胶囊 + 手势显隐软件性质分类筛选；
 * 2. 顶部待处理折叠块 (InboxPendingProcessBox)：所有未完成 AI 分析的新消息折叠于此；
 * 3. 置顶短效验证金卡区 + 紧贴下方的专属“⏳ 已过期的登录验证”轻量折叠条；
 * 4. 常规核心焦点卡片区 + 底部“📦 低优与广告收纳舱”（展开态底部统一搭载五档磁吸反馈滑块，展开锁位防误触）。
 */
@Composable
fun InboxScreen(
    viewModel: InboxViewModel,
    isInboxVisible: Boolean = true,
    archivedSessionCount: Int = 0,
    onOpenRuleManage: (() -> Unit)? = null,
    onOpenArchiveVault: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsState()
    val intentCacheVersion by NotificationIntentCache.cacheVersion.collectAsState()

    var isFilterBarVisible by rememberSaveable { mutableStateOf(true) }

    var revealedArchiveCardKey by rememberSaveable { mutableStateOf<String?>(null) }
    var isPendingBoxExpanded by rememberSaveable { mutableStateOf(false) }
    var isExpiredAuthExpanded by rememberSaveable { mutableStateOf(false) }
    var isNoiseVaultExpanded by rememberSaveable { mutableStateOf(false) }
    var pendingMuteAppSession by remember { mutableStateOf<InboxSession?>(null) }

    // =========================================================================
    // 看板毫秒级真实审阅与扫视遥测（仅 Tab 0 可见且前台活跃时运行，30s 无操作防发呆截断）
    // =========================================================================
    var isLifecycleResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isLifecycleResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> isLifecycleResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var lastTouchElapsedMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var lastSampleElapsedMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val pendingDwellMap = remember { LinkedHashMap<String, Long>() }

    val latestUiState by rememberUpdatedState(uiState)
    val latestExpiredExpanded by rememberUpdatedState(isExpiredAuthExpanded)
    val latestNoiseExpanded by rememberUpdatedState(isNoiseVaultExpanded)
    val isTelemetryActive = isInboxVisible && isLifecycleResumed

    fun sampleActiveDwellSlice() {
        val now = SystemClock.elapsedRealtime()
        val rawDelta = (now - lastSampleElapsedMs).coerceIn(0L, 5_000L)
        lastSampleElapsedMs = now
        if (rawDelta <= 0L) return
        if (now - lastTouchElapsedMs > INBOX_IDLE_CAP_MILLIS) return

        val snap = latestUiState
        if (snap.isLoading) return

        val expandedSessionId = snap.expandedCardKey
            ?.substringAfter('|', missingDelimiterValue = "")
            ?.takeIf { it.isNotBlank() }

        if (expandedSessionId != null) {
            pendingDwellMap[expandedSessionId] = (pendingDwellMap[expandedSessionId] ?: 0L) + rawDelta
        } else {
            val visibleOuterSessions = buildList {
                addAll(snap.activeGoldenSessions)
                addAll(snap.focusSessions)
                if (latestExpiredExpanded) addAll(snap.expiredGoldenSessions)
                if (latestNoiseExpanded) addAll(snap.foldedNoiseSessions)
            }.take(6)

            if (visibleOuterSessions.isNotEmpty()) {
                val perCardShareMs = (rawDelta / visibleOuterSessions.size).coerceAtLeast(1L)
                visibleOuterSessions.forEach { s ->
                    pendingDwellMap[s.sessionId] = (pendingDwellMap[s.sessionId] ?: 0L) + perCardShareMs
                }
            }
        }
    }

    fun flushPendingDwellToDb(boostedSessionId: String? = null, minActionFloorMs: Long = 0L) {
        if (isTelemetryActive) {
            sampleActiveDwellSlice()
        }
        if (boostedSessionId != null && minActionFloorMs > 0L) {
            val currentRecorded = pendingDwellMap[boostedSessionId] ?: 0L
            if (currentRecorded < minActionFloorMs) {
                pendingDwellMap[boostedSessionId] = minActionFloorMs
            }
        }
        if (pendingDwellMap.isNotEmpty()) {
            viewModel.recordSessionViewDurations(HashMap(pendingDwellMap))
            pendingDwellMap.clear()
        }
    }

    LaunchedEffect(isTelemetryActive) {
        if (!isTelemetryActive) return@LaunchedEffect
        val enterNow = SystemClock.elapsedRealtime()
        lastTouchElapsedMs = enterNow
        lastSampleElapsedMs = enterNow

        var tickCounter = 0
        while (true) {
            delay(500L)
            sampleActiveDwellSlice()
            tickCounter++
            if (tickCounter >= 4 && pendingDwellMap.isNotEmpty()) {
                viewModel.recordSessionViewDurations(HashMap(pendingDwellMap))
                pendingDwellMap.clear()
                tickCounter = 0
            }
        }
    }

    DisposableEffect(isTelemetryActive) {
        onDispose {
            if (pendingDwellMap.isNotEmpty()) {
                viewModel.recordSessionViewDurations(HashMap(pendingDwellMap))
                pendingDwellMap.clear()
            }
        }
    }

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

    fun handleCopyInstantCode(session: InboxSession, code: String) {
        triggerHaptic()
        flushPendingDwellToDb(boostedSessionId = session.sessionId, minActionFloorMs = 1_200L)
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("InboxZeroCode", code))
        viewModel.markSessionAsRead(sessionId = session.sessionId, isFromPendingBox = false)
        Toast.makeText(
            context,
            strings.inboxToastCodeCopied.replace("%s", code),
            Toast.LENGTH_SHORT
        ).show()
    }

    fun handleOpenTargetWindow(session: InboxSession, isFromPending: Boolean) {
        triggerHaptic()
        flushPendingDwellToDb(boostedSessionId = session.sessionId, minActionFloorMs = 1_200L)
        viewModel.markSessionAsRead(sessionId = session.sessionId, isFromPendingBox = isFromPending)
        viewModel.collapseExpandedCardIfMatching(session.sessionId)
        when (NotificationIntentCache.launchTargetWindow(context = context, session = session)) {
            WindowLaunchOutcome.OPENED_TARGET_WINDOW -> Unit
            WindowLaunchOutcome.FELL_BACK_TO_APP_HOME -> {
                Toast.makeText(context, strings.inboxToastWindowFallbackApp, Toast.LENGTH_SHORT).show()
            }
            WindowLaunchOutcome.APP_UNAVAILABLE -> {
                Toast.makeText(context, strings.inboxToastAppUnavailable, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun handleOpenSourceApp(session: InboxSession, isFromPending: Boolean) {
        triggerHaptic()
        flushPendingDwellToDb(boostedSessionId = session.sessionId, minActionFloorMs = 1_200L)
        viewModel.markSessionAsRead(sessionId = session.sessionId, isFromPendingBox = isFromPending)
        viewModel.collapseExpandedCardIfMatching(session.sessionId)
        val launched = NotificationIntentCache.launchAppHome(
            context = context,
            packageName = session.packageName
        )
        if (!launched) {
            Toast.makeText(context, strings.inboxToastAppUnavailable, Toast.LENGTH_SHORT).show()
        }
    }

    @Composable
    fun ZoneSessionCardItem(
        keyPrefix: String,
        session: InboxSession,
        zone: InboxCardZone
    ) {
        val cardKey = "$keyPrefix|${session.sessionId}"
        val isFromPending = (zone == InboxCardZone.PENDING)

        key(cardKey) {
            val canOpenWindow = remember(session.sessionId, session.messages, intentCacheVersion) {
                NotificationIntentCache.hasTargetWindowIntent(session)
            }

            InboxSessionCard(
                session = session,
                threshold = uiState.thresholdScore,
                isExpanded = (uiState.expandedCardKey == cardKey),
                isArchiveRevealed = (revealedArchiveCardKey == cardKey),
                isBaselineMode = !uiState.isAiEnabled,
                isHapticEnabled = uiState.isHapticEnabled,
                canOpenTargetWindow = canOpenWindow,
                onOpenTargetWindow = {
                    if (revealedArchiveCardKey == cardKey) {
                        revealedArchiveCardKey = null
                    }
                    handleOpenTargetWindow(session = session, isFromPending = isFromPending)
                },
                onOpenSourceApp = {
                    if (revealedArchiveCardKey == cardKey) {
                        revealedArchiveCardKey = null
                    }
                    handleOpenSourceApp(session = session, isFromPending = isFromPending)
                },
                onExpandToggle = {
                    flushPendingDwellToDb()
                    viewModel.toggleCardExpanded(
                        cardKey = cardKey,
                        session = session,
                        zone = zone
                    )
                },
                onDoubleTapReadAndExpand = {
                    triggerHaptic()
                    flushPendingDwellToDb(boostedSessionId = session.sessionId, minActionFloorMs = 1_000L)
                    viewModel.markSessionAsRead(
                        sessionId = session.sessionId,
                        isFromPendingBox = isFromPending
                    )
                    if (revealedArchiveCardKey == cardKey) {
                        revealedArchiveCardKey = null
                    }
                },
                onArchiveRevealChange = { revealed ->
                    if (revealed) {
                        triggerHaptic()
                        revealedArchiveCardKey = cardKey
                    } else if (revealedArchiveCardKey == cardKey) {
                        revealedArchiveCardKey = null
                    }
                },
                onArchiveConfirmed = { sessionId ->
                    triggerHaptic()
                    flushPendingDwellToDb(boostedSessionId = sessionId, minActionFloorMs = 900L)
                    viewModel.archiveSession(
                        sessionId = sessionId,
                        isFromPendingBox = isFromPending
                    )
                    if (revealedArchiveCardKey == cardKey) {
                        revealedArchiveCardKey = null
                    }
                },
                onCopyInstantCode = if (!isFromPending) {
                    { code -> handleCopyInstantCode(session, code) }
                } else null,
                onConfirmFeedbackAccurate = if (!isFromPending && uiState.isAiEnabled) {
                    { viewModel.confirmSessionFeedbackAccurate(session.sessionId) }
                } else null,
                onSelectFeedbackTier = if (!isFromPending && uiState.isAiEnabled) {
                    { tier -> viewModel.submitSessionTierCorrection(session.sessionId, tier) }
                } else null,
                onResetFeedback = if (!isFromPending && uiState.isAiEnabled) {
                    { viewModel.resetSessionFeedback(session.sessionId) }
                } else null,
                activeSourceRuleAction = uiState.sessionRuleActions[session.sessionId],
                directSourceRuleAction = uiState.directSessionRuleActions[session.sessionId],
                isAppPackageMuted = (
                    RuleRepository.normalizeMatchKey(session.packageName) in uiState.mutedAppPackages
                    ),
                onToggleSourceRule = if (uiState.isAiEnabled) {
                    { targetAction ->
                        val archetype = resolveSourceRuleCardArchetype(session)
                        val label = if (archetype == SourceRuleCardArchetype.EMAIL_SENDER) {
                            session.senderName.trim().ifEmpty { session.resolveLocalizedTitle(strings) }
                        } else {
                            session.resolveLocalizedTitle(strings)
                        }
                        viewModel.toggleSessionSourceRule(
                            session = session,
                            targetAction = targetAction
                        ) { resultingAction ->
                            val toastTemplate = when (resultingAction) {
                                RuleActionType.WHITELIST -> strings.sourceRuleToastWhitelisted
                                RuleActionType.BLACKLIST -> strings.sourceRuleToastBlacklisted
                                null -> strings.sourceRuleToastRemoved
                            }
                            Toast.makeText(
                                context,
                                toastTemplate.replace("%s", label),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                } else null,
                onToggleMuteApp = if (uiState.isAiEnabled && resolveSourceRuleCardArchetype(session).showsEntireAppMuteButton) {
                    {
                        val archetype = resolveSourceRuleCardArchetype(session)
                        val isAppCurrentlyMuted =
                            RuleRepository.normalizeMatchKey(session.packageName) in uiState.mutedAppPackages
                        val hasLegacyMainCardSourceMute =
                            archetype == SourceRuleCardArchetype.SERVICE_APP_MAIN &&
                                uiState.directSessionRuleActions[session.sessionId] == RuleActionType.BLACKLIST

                        if (isAppCurrentlyMuted || hasLegacyMainCardSourceMute) {
                            viewModel.setAppPackageMuted(
                                session = session,
                                muted = false,
                                clearMainCardSourceMute = (archetype == SourceRuleCardArchetype.SERVICE_APP_MAIN)
                            ) {
                                Toast.makeText(
                                    context,
                                    strings.sourceRuleToastAppUnmuted.replace("%s", session.appDisplayName),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        } else {
                            pendingMuteAppSession = session
                        }
                    }
                } else null
            )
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
                            lastTouchElapsedMs = SystemClock.elapsedRealtime()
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
            // 顶部控制抽屉（上划沉浸收起 / 下拉丝滑呼出）：
            // 1. 居中莫兰迪“灵动岛”一体式柔雾胶囊（左：AI 降噪与规则 › | 右：归档记录 ›）
            // 2. 五大软件性质筛选栏 (SegmentedPillRow)
            // =================================================================
            AnimatedVisibility(
                visible = isFilterBarVisible,
                enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
            ) {
                val canOpenRuleConfig = uiState.isAiEnabled && onOpenRuleManage != null
                val leftPillText = if (uiState.isAiEnabled) {
                    val thresholdLabel = if (uiState.isAutoFoldEnabled) {
                        strings.thresholdOptions.getOrElse(uiState.thresholdIndex) {
                            strings.thresholdOptions.getOrElse(1) { "" }
                        }
                    } else {
                        strings.summaryFilteringOff
                    }
                    "${strings.inboxTopPillAiPrefix.trimEnd()} · $thresholdLabel"
                } else {
                    strings.inboxStatusBaseline.removePrefix("●").trim()
                }

                val archivePillText = strings.inboxTopPillArchiveTemplate.replace(
                    "%d",
                    archivedSessionCount.toString()
                )
                val islandTrackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.06f)
                val islandTextColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                val islandMicroArrowColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // 第一层：复刻原版纤细低对比度质感的居中微胶囊（左：AI 降噪 | 右：归档）
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(islandTrackColor)
                        ) {
                            // 左半边：AI 降噪门槛
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .then(
                                        if (canOpenRuleConfig) {
                                            Modifier.clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                                onClick = {
                                                    triggerHaptic()
                                                    flushPendingDwellToDb()
                                                    onOpenRuleManage?.invoke()
                                                }
                                            )
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .padding(
                                        start = 10.5.dp,
                                        end = if (canOpenRuleConfig) 9.5.dp else 10.5.dp,
                                        top = 3.5.dp,
                                        bottom = 3.5.dp
                                    )
                            ) {
                                Text(
                                    text = leftPillText,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                    color = islandTextColor,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                )
                                if (canOpenRuleConfig) {
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = "▸",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                                        color = islandMicroArrowColor,
                                        maxLines = 1
                                    )
                                }
                            }

                            // 极淡中分细竖线 + 右半边：归档记录
                            if (onOpenArchiveVault != null) {
                                Box(
                                    modifier = Modifier
                                        .width(0.6.dp)
                                        .height(10.dp)
                                        .background(
                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.14f)
                                        )
                                )

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = {
                                                triggerHaptic()
                                                flushPendingDwellToDb()
                                                onOpenArchiveVault()
                                            }
                                        )
                                        .padding(start = 9.5.dp, end = 10.5.dp, top = 3.5.dp, bottom = 3.5.dp)
                                ) {
                                    Text(
                                        text = archivePillText,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                        color = islandTextColor,
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = "▸",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                                        color = islandMicroArrowColor,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    // 第二层：四大软件性质筛选栏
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
                            MorandiAmber,
                            MorandiPurple
                        )
                    )
                }
            }

            if (!uiState.isLoading) {
                // =============================================================
                // 第三层：顶部待 AI 处理新消息紧凑折叠块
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
                            ZoneSessionCardItem(
                                keyPrefix = "pending",
                                session = pendingSession,
                                zone = InboxCardZone.PENDING
                            )
                        }
                    }
                }

                // =============================================================
                // 第四层-A：活跃短效验证码流沙金置顶队列（30s 倒计时）
                // =============================================================
                if (uiState.activeGoldenSessions.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        uiState.activeGoldenSessions.forEach { goldenSession ->
                            ZoneSessionCardItem(
                                keyPrefix = "gold",
                                session = goldenSession,
                                zone = InboxCardZone.ACTIVE_GOLDEN
                            )
                        }
                    }
                }

                // =============================================================
                // 第四层-B：紧贴金卡正下方的专属“⏳ 已过期的登录验证”轻量折叠条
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
                                ZoneSessionCardItem(
                                    keyPrefix = "expired_gold",
                                    session = expiredSession,
                                    zone = InboxCardZone.EXPIRED_GOLDEN
                                )
                            }
                        }
                    }
                }

                // =============================================================
                // 第四层-C：常规核心焦点会话卡片列表（仅当连同折叠舱与过期条在内全空时才展示“收件箱已清零”）
                // =============================================================
                if (uiState.activeGoldenSessions.isEmpty() &&
                    uiState.expiredGoldenSessions.isEmpty() &&
                    uiState.focusSessions.isEmpty() &&
                    uiState.foldedNoiseSessions.isEmpty() &&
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
                            ZoneSessionCardItem(
                                keyPrefix = "eval",
                                session = session,
                                zone = InboxCardZone.FOCUS
                            )
                        }
                    }
                }

                // =============================================================
                // 第五层：低优与广告静默收纳舱（当上方无未折叠焦点卡时自动顶格上移）
                // =============================================================
                if (uiState.foldedNoiseSessions.isNotEmpty()) {
                    val safetyPeekNames = remember(uiState.foldedNoiseSessions, strings) {
                        val topNames = uiState.foldedNoiseSessions
                            .take(3)
                            .joinToString("、") { it.resolveLocalizedTitle(strings) }
                        val suffix = if (uiState.foldedNoiseSessions.size > 3) " ..." else ""
                        "${strings.inboxVaultPeekPrefix}$topNames$suffix"
                    }

                    val hasUpperVisibleCards = uiState.pendingMessageCount > 0 ||
                        uiState.activeGoldenSessions.isNotEmpty() ||
                        uiState.expiredGoldenSessions.isNotEmpty() ||
                        uiState.focusSessions.isNotEmpty()
                    if (hasUpperVisibleCards) {
                        Spacer(modifier = Modifier.height(4.dp))
                    }

                    CollapsibleContainer(
                        summaryLeftText = strings.inboxVaultTitle,
                        summaryRightHighlight = "${strings.inboxVaultFoldedPrefix} ${uiState.foldedNoiseSessions.size} ${strings.inboxVaultFoldedSuffix}".trim(),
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
                                ZoneSessionCardItem(
                                    keyPrefix = "noise",
                                    session = noiseSession,
                                    zone = InboxCardZone.NOISE_VAULT
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(96.dp))
        }
    }

    pendingMuteAppSession?.let { targetSession ->
        val archetype = resolveSourceRuleCardArchetype(targetSession)
        MuteEntireAppConfirmDialog(
            appDisplayName = targetSession.appDisplayName,
            onDismiss = { pendingMuteAppSession = null },
            onConfirmMuteWholeApp = {
                pendingMuteAppSession = null
                viewModel.setAppPackageMuted(
                    session = targetSession,
                    muted = true
                ) { isNowMuted ->
                    if (isNowMuted) {
                        Toast.makeText(
                            context,
                            strings.sourceRuleToastAppMuted.replace("%s", targetSession.appDisplayName),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            },
            onSelectMutePushOnly = if (archetype.isFromPushCard) {
                {
                    pendingMuteAppSession = null
                    val pushCardLabel = targetSession.resolveLocalizedTitle(strings)
                    viewModel.ensureSessionPushOnlyMuted(targetSession) { applied ->
                        if (applied) {
                            Toast.makeText(
                                context,
                                strings.sourceRuleToastBlacklisted.replace("%s", pushCardLabel),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            } else null
        )
    }
}

private const val INBOX_IDLE_CAP_MILLIS = 30_000L
