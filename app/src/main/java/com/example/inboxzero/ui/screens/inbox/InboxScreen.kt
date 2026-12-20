package com.example.inboxzero.ui.screens.inbox

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.inboxzero.core.notificationlistening.service.NotificationIntentCache
import com.example.inboxzero.core.notificationlistening.service.WindowLaunchOutcome
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.repository.RuleRepository
import com.example.inboxzero.experiment.ExperimentTelemetry
import com.example.inboxzero.ui.components.inbox.InboxPendingProcessBox
import com.example.inboxzero.ui.components.inbox.InboxSessionCard
import com.example.inboxzero.ui.components.inbox.SourceRuleCardArchetype
import com.example.inboxzero.ui.components.inbox.resolveLocalizedTitle
import com.example.inboxzero.ui.components.inbox.resolveSourceRuleCardArchetype
import com.example.inboxzero.ui.components.shared.containers.CompactContainer
import com.example.inboxzero.ui.components.shared.containers.SecondaryContainer
import com.example.inboxzero.ui.components.shared.dialogs.MuteEntireAppConfirmDialog
import com.example.inboxzero.ui.components.shared.pillrows.SegmentedPillRow
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiAmber
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiGreen
import com.example.inboxzero.ui.theme.MorandiOat
import com.example.inboxzero.ui.theme.MorandiOatDark
import com.example.inboxzero.ui.theme.MorandiPurple
import com.example.inboxzero.ui.theme.MorandiSlateDark
import com.example.inboxzero.ui.theme.MorandiSlateMuted
import com.example.inboxzero.ui.theme.MorandiTeal
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * 非响应式触控时钟与访问批次持有者：避免 120Hz 手指拖动期间每像素写入 Compose Snapshot 状态触发写锁开销
 */
private class TelemetryClockHolder(
    var lastTouchElapsedMs: Long,
    var lastSampleElapsedMs: Long,
    var currentVisitId: String = "",
    var visitStartElapsedMs: Long = 0L,
    var visitActiveDurationMs: Long = 0L,
    var visitJumpedExternal: Boolean = false,
    var activeExpandSessionId: String? = null,
    var activeExpandStartElapsedMs: Long = 0L
)

private data class InboxBacklogCounts(
    val activeSessions: Int,
    val unreadSessions: Int,
    val foldedSessions: Int,
    val expiredAuthSessions: Int
)

private fun computeBacklogCounts(state: InboxUiState): InboxBacklogCounts {
    val allBySession = LinkedHashMap<String, InboxSession>()
    state.pendingSessions.forEach { allBySession.putIfAbsent(it.sessionId, it) }
    state.activeGoldenSessions.forEach { allBySession[it.sessionId] = it }
    state.expiredGoldenSessions.forEach { allBySession[it.sessionId] = it }
    state.focusSessions.forEach { allBySession[it.sessionId] = it }
    state.foldedNoiseSessions.forEach { allBySession[it.sessionId] = it }
    return InboxBacklogCounts(
        activeSessions = allBySession.size,
        unreadSessions = allBySession.values.count { !it.isRead },
        foldedSessions = state.foldedNoiseSessions.size,
        expiredAuthSessions = state.expiredGoldenSessions.size
    )
}

/**
 * InboxZero 首页智能防焦虑看板 (Tab 0: Inbox Screen)
 *
 * 高刷性能优化架构：
 * 1. 全扁平虚拟化 `LazyColumn`：包括焦点会话、置顶验证金卡、过期验证折叠区及底部「低优与广告收纳舱」展开后的全部子卡均按需虚拟化挂载，
 *    屏幕同一时刻仅实例化并渲染可见的 5~8 张卡片；
 * 2. 零自激内存缓冲遥测：手指滑动期间仅在内存累加真实可见会话 (`LazyListState.visibleItemsInfo`) 的毫秒数，不触发 SQLite 写入，
 *    在切换 Tab（如滑向统计页）、退后台、打开二级页或操作卡片瞬间单事务落盘。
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
    val listState = rememberLazyListState()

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

    val clockHolder = remember {
        val now = SystemClock.elapsedRealtime()
        TelemetryClockHolder(lastTouchElapsedMs = now, lastSampleElapsedMs = now)
    }
    val pendingDwellMap = remember { LinkedHashMap<String, Long>() }
    val pendingCollapsedGlanceMap = remember { LinkedHashMap<String, Long>() }
    val pendingExpandedReadMap = remember { LinkedHashMap<String, Long>() }
    val pendingRawVisibleMap = remember { LinkedHashMap<String, Long>() }
    val knownPackageBySessionMap = remember { LinkedHashMap<String, String>() }
    val knownZoneBySessionMap = remember { LinkedHashMap<String, String>() }
    val lastExpandedPostTimeBySession = remember { LinkedHashMap<String, Long>() }

    val latestUiState by rememberUpdatedState(uiState)
    val latestExpiredExpanded by rememberUpdatedState(isExpiredAuthExpanded)
    val latestNoiseExpanded by rememberUpdatedState(isNoiseVaultExpanded)
    val isTelemetryActive = isInboxVisible &&
        isLifecycleResumed &&
        uiState.isUsageTrackingEnabled &&
        uiState.isMessageListeningEnabled
    val isVisitEpisodeActive = isTelemetryActive && !uiState.isLoading

    fun cacheSessionPackages(snap: InboxUiState) {
        if (knownPackageBySessionMap.size > 600) {
            knownPackageBySessionMap.clear()
            knownZoneBySessionMap.clear()
        }
        snap.pendingSessions.forEach {
            knownPackageBySessionMap[it.sessionId] = it.packageName
            knownZoneBySessionMap[it.sessionId] = InboxCardZone.PENDING.name
        }
        snap.activeGoldenSessions.forEach {
            knownPackageBySessionMap[it.sessionId] = it.packageName
            knownZoneBySessionMap[it.sessionId] = InboxCardZone.ACTIVE_GOLDEN.name
        }
        snap.expiredGoldenSessions.forEach {
            knownPackageBySessionMap[it.sessionId] = it.packageName
            knownZoneBySessionMap[it.sessionId] = InboxCardZone.EXPIRED_GOLDEN.name
        }
        snap.focusSessions.forEach {
            knownPackageBySessionMap[it.sessionId] = it.packageName
            knownZoneBySessionMap[it.sessionId] = InboxCardZone.FOCUS.name
        }
        snap.foldedNoiseSessions.forEach {
            knownPackageBySessionMap[it.sessionId] = it.packageName
            knownZoneBySessionMap[it.sessionId] = InboxCardZone.NOISE_VAULT.name
        }
    }

    fun clearAllPendingDwellBuffers() {
        pendingDwellMap.clear()
        pendingCollapsedGlanceMap.clear()
        pendingExpandedReadMap.clear()
        pendingRawVisibleMap.clear()
    }

    fun commitBufferedDwellMapsToStorage() {
        if (pendingDwellMap.isNotEmpty()) {
            viewModel.recordSessionViewDurations(HashMap(pendingDwellMap))
            pendingDwellMap.clear()
        }
        if (pendingCollapsedGlanceMap.isNotEmpty() ||
            pendingExpandedReadMap.isNotEmpty() ||
            pendingRawVisibleMap.isNotEmpty()
        ) {
            ExperimentTelemetry.recordCardDwellBatch(
                visitId = clockHolder.currentVisitId.ifBlank { "V_NO_EPISODE" },
                packageBySessionId = HashMap(knownPackageBySessionMap),
                zoneBySessionId = HashMap(knownZoneBySessionMap),
                collapsedGlanceBySession = HashMap(pendingCollapsedGlanceMap),
                expandedReadBySession = HashMap(pendingExpandedReadMap),
                rawVisibleBySession = HashMap(pendingRawVisibleMap)
            )
            pendingCollapsedGlanceMap.clear()
            pendingExpandedReadMap.clear()
            pendingRawVisibleMap.clear()
        }
    }

    fun sampleActiveDwellSlice() {
        val now = SystemClock.elapsedRealtime()
        val rawDelta = (now - clockHolder.lastSampleElapsedMs).coerceIn(0L, 5_000L)
        clockHolder.lastSampleElapsedMs = now
        if (rawDelta <= 0L) return

        val snap = latestUiState
        if (snap.isLoading) return
        cacheSessionPackages(snap)

        val isActiveAttention = (now - clockHolder.lastTouchElapsedMs) <= INBOX_IDLE_CAP_MILLIS
        if (isActiveAttention) {
            clockHolder.visitActiveDurationMs += rawDelta
        }

        val expandedSessionId = snap.expandedCardKey
            ?.substringAfter('|', missingDelimiterValue = "")
            ?.takeIf { it.isNotBlank() }

        if (expandedSessionId != null) {
            pendingRawVisibleMap[expandedSessionId] =
                (pendingRawVisibleMap[expandedSessionId] ?: 0L) + rawDelta
            if (isActiveAttention) {
                pendingDwellMap[expandedSessionId] =
                    (pendingDwellMap[expandedSessionId] ?: 0L) + rawDelta
                pendingExpandedReadMap[expandedSessionId] =
                    (pendingExpandedReadMap[expandedSessionId] ?: 0L) + rawDelta
            }
        } else {
            // 优先直接从 LazyListState 读取屏幕当前真实可见的会话卡片 key，实现精确视口归因
            val visibleSessionIdsFromViewport = listState.layoutInfo.visibleItemsInfo
                .mapNotNull { info ->
                    val k = info.key as? String ?: return@mapNotNull null
                    if (k.startsWith("gold|") ||
                        k.startsWith("eval|") ||
                        k.startsWith("expired_gold|") ||
                        k.startsWith("noise|")
                    ) {
                        k.substringAfter('|', missingDelimiterValue = "").takeIf { it.isNotEmpty() }
                    } else null
                }

            val attributedIds = if (visibleSessionIdsFromViewport.isNotEmpty()) {
                visibleSessionIdsFromViewport
            } else {
                buildList {
                    snap.activeGoldenSessions.forEach { add(it.sessionId) }
                    snap.focusSessions.forEach { add(it.sessionId) }
                    if (latestExpiredExpanded) snap.expiredGoldenSessions.forEach { add(it.sessionId) }
                    if (latestNoiseExpanded) snap.foldedNoiseSessions.forEach { add(it.sessionId) }
                }.take(6)
            }

            if (attributedIds.isNotEmpty()) {
                val perCardShareMs = (rawDelta / attributedIds.size).coerceAtLeast(1L)
                for (sid in attributedIds) {
                    pendingRawVisibleMap[sid] = (pendingRawVisibleMap[sid] ?: 0L) + perCardShareMs
                    if (isActiveAttention) {
                        pendingDwellMap[sid] = (pendingDwellMap[sid] ?: 0L) + perCardShareMs
                        pendingCollapsedGlanceMap[sid] =
                            (pendingCollapsedGlanceMap[sid] ?: 0L) + perCardShareMs
                    }
                }
            }
        }
    }

    fun flushPendingDwellToDb(boostedSessionId: String? = null, minActionFloorMs: Long = 0L) {
        if (!latestUiState.isUsageTrackingEnabled || !latestUiState.isMessageListeningEnabled) {
            clearAllPendingDwellBuffers()
            return
        }
        if (isTelemetryActive) {
            sampleActiveDwellSlice()
        }
        cacheSessionPackages(latestUiState)
        if (boostedSessionId != null && minActionFloorMs > 0L) {
            val currentRecorded = pendingDwellMap[boostedSessionId] ?: 0L
            if (currentRecorded < minActionFloorMs) {
                val deltaBoost = minActionFloorMs - currentRecorded
                pendingDwellMap[boostedSessionId] = minActionFloorMs
                val isCurrentlyExpanded = latestUiState.expandedCardKey
                    ?.substringAfter('|', missingDelimiterValue = "") == boostedSessionId
                if (isCurrentlyExpanded) {
                    pendingExpandedReadMap[boostedSessionId] =
                        (pendingExpandedReadMap[boostedSessionId] ?: 0L) + deltaBoost
                } else {
                    pendingCollapsedGlanceMap[boostedSessionId] =
                        (pendingCollapsedGlanceMap[boostedSessionId] ?: 0L) + deltaBoost
                }
                val minTotal = (pendingCollapsedGlanceMap[boostedSessionId] ?: 0L) +
                    (pendingExpandedReadMap[boostedSessionId] ?: 0L)
                if ((pendingRawVisibleMap[boostedSessionId] ?: 0L) < minTotal) {
                    pendingRawVisibleMap[boostedSessionId] = minTotal
                }
            }
        }
        commitBufferedDwellMapsToStorage()
    }

    LaunchedEffect(isTelemetryActive) {
        if (!isTelemetryActive) return@LaunchedEffect
        val enterNow = SystemClock.elapsedRealtime()
        clockHolder.lastTouchElapsedMs = enterNow
        clockHolder.lastSampleElapsedMs = enterNow

        var quietCheckpointTicks = 0
        while (true) {
            delay(1_000L)
            sampleActiveDwellSlice()
            quietCheckpointTicks++
            val idleMs = SystemClock.elapsedRealtime() - clockHolder.lastTouchElapsedMs
            // 仅当手指已停止滑动静置 >= 3s 且累计满 20s 时做一次低频后台单事务检查点，滑动途中 0 次数据库打断
            if (quietCheckpointTicks >= 20 && idleMs >= 3_000L && pendingDwellMap.isNotEmpty()) {
                commitBufferedDwellMapsToStorage()
                quietCheckpointTicks = 0
            }
        }
    }

    DisposableEffect(isVisitEpisodeActive) {
        if (!isVisitEpisodeActive) {
            onDispose { }
        } else {
            val enterElapsed = SystemClock.elapsedRealtime()
            val newVisitId = "V_${System.currentTimeMillis().toString(36)}_${(enterElapsed % 9000L + 1000L)}"
            clockHolder.currentVisitId = newVisitId
            clockHolder.visitStartElapsedMs = enterElapsed
            clockHolder.visitActiveDurationMs = 0L
            clockHolder.visitJumpedExternal = false
            clockHolder.lastTouchElapsedMs = enterElapsed
            clockHolder.lastSampleElapsedMs = enterElapsed

            val openSnap = latestUiState
            cacheSessionPackages(openSnap)
            val openCounts = computeBacklogCounts(openSnap)
            ExperimentTelemetry.recordInboxVisitOpen(
                visitId = newVisitId,
                activeSessions = openCounts.activeSessions,
                unreadSessions = openCounts.unreadSessions,
                foldedSessions = openCounts.foldedSessions,
                expiredAuthSessions = openCounts.expiredAuthSessions
            )

            onDispose {
                val exitElapsed = SystemClock.elapsedRealtime()
                val tailDelta = (exitElapsed - clockHolder.lastSampleElapsedMs).coerceIn(0L, 5_000L)
                clockHolder.lastSampleElapsedMs = exitElapsed
                if (tailDelta > 0L && (exitElapsed - clockHolder.lastTouchElapsedMs) <= INBOX_IDLE_CAP_MILLIS) {
                    clockHolder.visitActiveDurationMs += tailDelta
                }
                if (latestUiState.isUsageTrackingEnabled && latestUiState.isMessageListeningEnabled) {
                    commitBufferedDwellMapsToStorage()
                } else {
                    clearAllPendingDwellBuffers()
                }

                val closeCounts = computeBacklogCounts(latestUiState)
                val rawVisitMs = (exitElapsed - clockHolder.visitStartElapsedMs)
                    .coerceAtLeast(clockHolder.visitActiveDurationMs)
                ExperimentTelemetry.recordInboxVisitClose(
                    visitId = newVisitId,
                    activeDurationMs = clockHolder.visitActiveDurationMs,
                    rawDurationMs = rawVisitMs,
                    activeSessionsAtClose = closeCounts.activeSessions,
                    unreadSessionsAtClose = closeCounts.unreadSessions,
                    foldedSessionsAtClose = closeCounts.foldedSessions,
                    jumpedExternal = clockHolder.visitJumpedExternal
                )
                clockHolder.activeExpandSessionId = null
                clockHolder.activeExpandStartElapsedMs = 0L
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
        ExperimentTelemetry.recordCardAction(
            visitId = clockHolder.currentVisitId.ifBlank { null },
            action = "COPY_CODE",
            sessionId = session.sessionId,
            packageName = session.packageName,
            messageCount = session.messages.size
        )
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
        clockHolder.visitJumpedExternal = true
        flushPendingDwellToDb(boostedSessionId = session.sessionId, minActionFloorMs = 1_200L)
        viewModel.markSessionAsRead(sessionId = session.sessionId, isFromPendingBox = isFromPending)
        viewModel.collapseExpandedCardIfMatching(session.sessionId)
        val outcome = NotificationIntentCache.launchTargetWindow(context = context, session = session)
        ExperimentTelemetry.recordCardAction(
            visitId = clockHolder.currentVisitId.ifBlank { null },
            action = "JUMP_WINDOW",
            sessionId = session.sessionId,
            packageName = session.packageName,
            messageCount = session.messages.size,
            extraTag = outcome.name
        )
        when (outcome) {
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
        clockHolder.visitJumpedExternal = true
        flushPendingDwellToDb(boostedSessionId = session.sessionId, minActionFloorMs = 1_200L)
        viewModel.markSessionAsRead(sessionId = session.sessionId, isFromPendingBox = isFromPending)
        viewModel.collapseExpandedCardIfMatching(session.sessionId)
        val launched = NotificationIntentCache.launchAppHome(
            context = context,
            packageName = session.packageName
        )
        ExperimentTelemetry.recordCardAction(
            visitId = clockHolder.currentVisitId.ifBlank { null },
            action = "JUMP_APP",
            sessionId = session.sessionId,
            packageName = session.packageName,
            messageCount = session.messages.size,
            extraTag = if (launched) "LAUNCHED" else "APP_UNAVAILABLE"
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

        val canOpenWindow = remember(
            session.sessionId,
            session.messages.size,
            session.latestPostTime,
            intentCacheVersion
        ) {
            NotificationIntentCache.hasTargetWindowIntent(session)
        }
        val archetype = remember(
            session.packageName,
            session.messageType,
            session.senderId,
            session.senderName,
            session.appDisplayName
        ) {
            resolveSourceRuleCardArchetype(session)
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
                val nowElapsed = SystemClock.elapsedRealtime()
                val wasExpanded = (uiState.expandedCardKey == cardKey)
                flushPendingDwellToDb()
                if (wasExpanded) {
                    val stayMs = if (clockHolder.activeExpandSessionId == session.sessionId &&
                        clockHolder.activeExpandStartElapsedMs > 0L
                    ) {
                        (nowElapsed - clockHolder.activeExpandStartElapsedMs).coerceAtLeast(0L)
                    } else null
                    clockHolder.activeExpandSessionId = null
                    clockHolder.activeExpandStartElapsedMs = 0L
                    ExperimentTelemetry.recordCardAction(
                        visitId = clockHolder.currentVisitId.ifBlank { null },
                        action = "COLLAPSE",
                        sessionId = session.sessionId,
                        packageName = session.packageName,
                        messageCount = session.messages.size,
                        singleExpandStayMs = stayMs,
                        zone = zone.name
                    )
                } else {
                    val prevSeenPostTime = lastExpandedPostTimeBySession[session.sessionId]
                    val isRedundant = (prevSeenPostTime != null && prevSeenPostTime == session.latestPostTime)
                    lastExpandedPostTimeBySession[session.sessionId] = session.latestPostTime
                    clockHolder.activeExpandSessionId = session.sessionId
                    clockHolder.activeExpandStartElapsedMs = nowElapsed
                    ExperimentTelemetry.recordCardAction(
                        visitId = clockHolder.currentVisitId.ifBlank { null },
                        action = "EXPAND",
                        sessionId = session.sessionId,
                        packageName = session.packageName,
                        messageCount = session.messages.size,
                        isRedundantExpand = isRedundant,
                        zone = zone.name
                    )
                }
                viewModel.toggleCardExpanded(
                    cardKey = cardKey,
                    session = session,
                    zone = zone
                )
            },
            onDoubleTapReadAndExpand = {
                triggerHaptic()
                flushPendingDwellToDb(boostedSessionId = session.sessionId, minActionFloorMs = 1_000L)
                ExperimentTelemetry.recordCardAction(
                    visitId = clockHolder.currentVisitId.ifBlank { null },
                    action = "DOUBLE_TAP_READ",
                    sessionId = session.sessionId,
                    packageName = session.packageName,
                    messageCount = session.messages.size,
                    zone = zone.name
                )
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
                ExperimentTelemetry.recordCardAction(
                    visitId = clockHolder.currentVisitId.ifBlank { null },
                    action = "SWIPE_ARCHIVE",
                    sessionId = sessionId,
                    packageName = session.packageName,
                    messageCount = session.messages.size,
                    zone = zone.name
                )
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
                {
                    ExperimentTelemetry.recordCardAction(
                        visitId = clockHolder.currentVisitId.ifBlank { null },
                        action = "FEEDBACK",
                        sessionId = session.sessionId,
                        packageName = session.packageName,
                        zone = zone.name,
                        extraTag = "ACCURATE"
                    )
                    viewModel.confirmSessionFeedbackAccurate(session.sessionId)
                }
            } else null,
            onSelectFeedbackTier = if (!isFromPending && uiState.isAiEnabled) {
                { tier ->
                    ExperimentTelemetry.recordCardAction(
                        visitId = clockHolder.currentVisitId.ifBlank { null },
                        action = "FEEDBACK",
                        sessionId = session.sessionId,
                        packageName = session.packageName,
                        zone = zone.name,
                        extraTag = "CORRECTION_${tier.name}"
                    )
                    viewModel.submitSessionTierCorrection(session.sessionId, tier)
                }
            } else null,
            onResetFeedback = if (!isFromPending && uiState.isAiEnabled) {
                {
                    ExperimentTelemetry.recordCardAction(
                        visitId = clockHolder.currentVisitId.ifBlank { null },
                        action = "FEEDBACK",
                        sessionId = session.sessionId,
                        packageName = session.packageName,
                        zone = zone.name,
                        extraTag = "RESET"
                    )
                    viewModel.resetSessionFeedback(session.sessionId)
                }
            } else null,
            activeSourceRuleAction = uiState.sessionRuleActions[session.sessionId],
            directSourceRuleAction = uiState.directSessionRuleActions[session.sessionId],
            isAppPackageMuted = (
                RuleRepository.normalizeMatchKey(session.packageName) in uiState.mutedAppPackages
                ),
            onToggleSourceRule = if (uiState.isAiEnabled) {
                { targetAction ->
                    val label = if (archetype == SourceRuleCardArchetype.EMAIL_SENDER) {
                        session.senderName.trim().ifEmpty { session.resolveLocalizedTitle(strings) }
                    } else {
                        session.resolveLocalizedTitle(strings)
                    }
                        viewModel.toggleSessionSourceRule(
                        session = session,
                        targetAction = targetAction
                    ) { resultingAction ->
                        ExperimentTelemetry.recordCardAction(
                            visitId = clockHolder.currentVisitId.ifBlank { null },
                            action = "SOURCE_RULE",
                            sessionId = session.sessionId,
                            packageName = session.packageName,
                            zone = zone.name,
                            extraTag = resultingAction?.name ?: "REMOVED"
                        )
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
            onToggleMuteApp = if (uiState.isAiEnabled && archetype.showsEntireAppMuteButton) {
                {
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
                            ExperimentTelemetry.recordCardAction(
                                visitId = clockHolder.currentVisitId.ifBlank { null },
                                action = "MUTE_APP_PACKAGE",
                                sessionId = session.sessionId,
                                packageName = session.packageName,
                                zone = zone.name,
                                extraTag = "UNMUTED"
                            )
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

    val safetyPeekNames = remember(uiState.foldedNoiseSessions, strings) {
        if (uiState.foldedNoiseSessions.isEmpty()) {
            ""
        } else {
            val topNames = uiState.foldedNoiseSessions
                .take(3)
                .joinToString("、") { it.resolveLocalizedTitle(strings) }
            val moreSuffix = if (uiState.foldedNoiseSessions.size > 3) "…" else ""
            "${strings.inboxVaultPeekPrefix}$topNames$moreSuffix"
        }
    }

    if (!uiState.isMessageListeningEnabled) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            SecondaryContainer(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MorandiTeal.copy(alpha = 0.13f))
                            .border(0.8.dp, MorandiTeal.copy(alpha = 0.42f), CircleShape)
                            .padding(horizontal = 12.dp, vertical = 4.5.dp)
                    ) {
                        Text(
                            text = strings.inboxListeningOffBadge,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.2.sp),
                            fontWeight = FontWeight.Bold,
                            color = MorandiTeal
                        )
                    }

                    Text(
                        text = strings.inboxListeningOffTitle,
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )

                    Text(
                        text = strings.inboxListeningOffBody,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.8.sp, lineHeight = 19.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
        return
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
                            clockHolder.lastTouchElapsedMs = SystemClock.elapsedRealtime()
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
        Column(modifier = Modifier.fillMaxSize()) {
            // =================================================================
            // 顶部控制抽屉（上划沉浸收起 / 下拉任意位置即刻丝滑呼出）：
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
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
                                                    ExperimentTelemetry.recordCardAction(
                                                        visitId = clockHolder.currentVisitId.ifBlank { null },
                                                        action = "OPEN_RULE_MANAGE",
                                                        extraTag = "FROM_INBOX_PILL"
                                                    )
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
                                    overflow = TextOverflow.Ellipsis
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
                                                ExperimentTelemetry.recordCardAction(
                                                    visitId = clockHolder.currentVisitId.ifBlank { null },
                                                    action = "OPEN_ARCHIVE_VAULT",
                                                    extraTag = "FROM_INBOX_PILL"
                                                )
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
                                        overflow = TextOverflow.Ellipsis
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

                    SegmentedPillRow(
                        options = strings.inboxCategoryTabs,
                        selectedIndex = uiState.selectedCategoryTab,
                        onOptionSelected = { index ->
                            if (index != uiState.selectedCategoryTab) {
                                ExperimentTelemetry.recordCardAction(
                                    visitId = clockHolder.currentVisitId.ifBlank { null },
                                    action = "TAB_SWITCH",
                                    extraTag = "TAB_$index"
                                )
                            }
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

            // =================================================================
            // 全扁平虚拟化会话流 (LazyColumn)：同一时刻仅渲染屏幕视口内的 5~8 张卡片
            // =================================================================
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = if (isFilterBarVisible) 4.dp else 10.dp,
                    bottom = 106.dp
                ),
                verticalArrangement = Arrangement.Top
            ) {
                if (!uiState.isLoading) {
                    // 1. 顶部待 AI 处理新消息紧凑折叠块
                    if (uiState.isAiEnabled && uiState.pendingMessageCount > 0) {
                        item(key = "section_pending_box", contentType = "pending_box") {
                            InboxPendingProcessBox(
                                pendingMessageCount = uiState.pendingMessageCount,
                                isExpanded = isPendingBoxExpanded,
                                onExpandChange = { isPendingBoxExpanded = it },
                                modifier = Modifier.padding(bottom = 12.dp)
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
                    }

                    // 2. 活跃短效验证码流沙金置顶队列（30s 倒计时）
                    items(
                        items = uiState.activeGoldenSessions,
                        key = { "gold|${it.sessionId}" },
                        contentType = { "session_card" }
                    ) { goldenSession ->
                        Box(modifier = Modifier.padding(bottom = 12.dp)) {
                            ZoneSessionCardItem(
                                keyPrefix = "gold",
                                session = goldenSession,
                                zone = InboxCardZone.ACTIVE_GOLDEN
                            )
                        }
                    }

                    // 3. 紧贴金卡正下方的“⏳ 已过期的登录验证”分段无缝虚拟化折叠区
                    if (uiState.isAiEnabled && uiState.expiredGoldenSessions.isNotEmpty()) {
                        val expiredCount = uiState.expiredGoldenSessions.size
                        val showExpiredBody = isExpiredAuthExpanded && expiredCount > 0
                        item(key = "header_expired_auth", contentType = "vault_header") {
                            VirtualizedVaultHeaderCard(
                                summaryLeftText = strings.inboxExpiredAuthTitle,
                                collapsedRightHighlight = "${strings.inboxVaultFoldedPrefix} $expiredCount ${strings.inboxVaultFoldedSuffix}".trim(),
                                expandedRightHighlight = String.format(
                                    java.util.Locale.getDefault(),
                                    strings.inboxVaultCollapseCountTemplate,
                                    expiredCount
                                ),
                                summarySubtitle = null,
                                expandedHintText = String.format(
                                    java.util.Locale.getDefault(),
                                    strings.inboxExpiredAuthExpandedHintTemplate,
                                    expiredCount
                                ),
                                trayTintColor = MorandiOat,
                                accentTextColor = MorandiOatDark,
                                hasExpandedBody = showExpiredBody,
                                onExpandToggle = {
                                    val nextExpanded = !isExpiredAuthExpanded
                                    isExpiredAuthExpanded = nextExpanded
                                    ExperimentTelemetry.recordCardAction(
                                        visitId = clockHolder.currentVisitId.ifBlank { null },
                                        action = if (nextExpanded) "EXPIRED_AUTH_EXPAND" else "EXPIRED_AUTH_COLLAPSE",
                                        batchAffectedCount = expiredCount
                                    )
                                },
                                clearActionLabel = strings.inboxExpiredAuthBtnClear,
                                onClearAction = {
                                    triggerHaptic()
                                    ExperimentTelemetry.recordCardAction(
                                        visitId = clockHolder.currentVisitId.ifBlank { null },
                                        action = "EXPIRED_AUTH_CLEAR_ALL",
                                        batchAffectedCount = expiredCount
                                    )
                                    viewModel.clearAllExpiredGolden()
                                    isExpiredAuthExpanded = false
                                }
                            )
                        }

                        if (showExpiredBody) {
                            itemsIndexed(
                                items = uiState.expiredGoldenSessions,
                                key = { _, it -> "expired_gold|${it.sessionId}" },
                                contentType = { _, _ -> "session_card" }
                            ) { index, expiredSession ->
                                VirtualizedVaultBodySlice(
                                    isFirst = index == 0,
                                    isLast = index == uiState.expiredGoldenSessions.lastIndex,
                                    trayTintColor = MorandiOat
                                ) {
                                    ZoneSessionCardItem(
                                        keyPrefix = "expired_gold",
                                        session = expiredSession,
                                        zone = InboxCardZone.EXPIRED_GOLDEN
                                    )
                                }
                            }
                        }
                    }

                    // 4. 常规核心焦点会话卡片列表（或全空态）
                    if (uiState.activeGoldenSessions.isEmpty() &&
                        uiState.expiredGoldenSessions.isEmpty() &&
                        uiState.focusSessions.isEmpty() &&
                        uiState.foldedNoiseSessions.isEmpty() &&
                        uiState.pendingMessageCount == 0
                    ) {
                        item(key = "section_empty_inbox", contentType = "empty_state") {
                            SecondaryContainer(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 12.dp)
                            ) {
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
                        }
                    } else {
                        items(
                            items = uiState.focusSessions,
                            key = { "eval|${it.sessionId}" },
                            contentType = { "session_card" }
                        ) { session ->
                            Box(modifier = Modifier.padding(bottom = 12.dp)) {
                                ZoneSessionCardItem(
                                    keyPrefix = "eval",
                                    session = session,
                                    zone = InboxCardZone.FOCUS
                                )
                            }
                        }
                    }

                    // 5. 底部“📦 低优与广告收纳舱”（分段无缝包裹，展开后内部卡片同样 100% 虚拟化按需加载）
                    if (uiState.foldedNoiseSessions.isNotEmpty()) {
                        val noiseCount = uiState.foldedNoiseSessions.size
                        val showNoiseBody = isNoiseVaultExpanded && noiseCount > 0
                        item(key = "header_noise_vault", contentType = "vault_header") {
                            VirtualizedVaultHeaderCard(
                                summaryLeftText = strings.inboxVaultTitle,
                                collapsedRightHighlight = "${strings.inboxVaultFoldedPrefix} $noiseCount ${strings.inboxVaultFoldedSuffix}".trim(),
                                expandedRightHighlight = String.format(
                                    java.util.Locale.getDefault(),
                                    strings.inboxVaultCollapseCountTemplate,
                                    noiseCount
                                ),
                                summarySubtitle = safetyPeekNames.ifBlank { null },
                                expandedHintText = String.format(
                                    java.util.Locale.getDefault(),
                                    strings.inboxVaultExpandedHintTemplate,
                                    noiseCount
                                ),
                                trayTintColor = MorandiSlateMuted,
                                accentTextColor = MorandiSlateDark,
                                hasExpandedBody = showNoiseBody,
                                onExpandToggle = {
                                    val nextExpanded = !isNoiseVaultExpanded
                                    isNoiseVaultExpanded = nextExpanded
                                    ExperimentTelemetry.recordCardAction(
                                        visitId = clockHolder.currentVisitId.ifBlank { null },
                                        action = if (nextExpanded) "VAULT_EXPAND" else "VAULT_COLLAPSE",
                                        batchAffectedCount = noiseCount
                                    )
                                },
                                clearActionLabel = strings.inboxVaultBtnClearAll,
                                onClearAction = {
                                    triggerHaptic()
                                    ExperimentTelemetry.recordCardAction(
                                        visitId = clockHolder.currentVisitId.ifBlank { null },
                                        action = "VAULT_CLEAR_ALL",
                                        batchAffectedCount = noiseCount
                                    )
                                    viewModel.clearAllFoldedNoise()
                                    isNoiseVaultExpanded = false
                                }
                            )
                        }

                        if (showNoiseBody) {
                            itemsIndexed(
                                items = uiState.foldedNoiseSessions,
                                key = { _, it -> "noise|${it.sessionId}" },
                                contentType = { _, _ -> "session_card" }
                            ) { index, noiseSession ->
                                VirtualizedVaultBodySlice(
                                    isFirst = index == 0,
                                    isLast = index == uiState.foldedNoiseSessions.lastIndex,
                                    trayTintColor = MorandiSlateMuted
                                ) {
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
            }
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
                        ExperimentTelemetry.recordCardAction(
                            visitId = clockHolder.currentVisitId.ifBlank { null },
                            action = "MUTE_APP_PACKAGE",
                            sessionId = targetSession.sessionId,
                            packageName = targetSession.packageName,
                            extraTag = "MUTED_WHOLE_APP"
                        )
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
                            ExperimentTelemetry.recordCardAction(
                                visitId = clockHolder.currentVisitId.ifBlank { null },
                                action = "SOURCE_RULE",
                                sessionId = targetSession.sessionId,
                                packageName = targetSession.packageName,
                                extraTag = "BLACKLIST_PUSH_ONLY"
                            )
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

/**
 * 适配 `LazyColumn` 扁平虚拟化的分段无缝折叠区头部卡片：
 * - 收起态：四边闭合圆角紧凑卡片，展示安全预览小字与 `已折叠 N 个 ▾`；
 * - 展开态：仅绘制上圆角与上/左/右三边连续边框（底边不封口），隐藏冗余的 `包含：...` 行，
 *   右上角切换为 `收起 (N) ▴`，并在分割线下方呈现左右均衡的紧凑工具行，
 *   与紧随其后的 [VirtualizedVaultBodySlice] 拼合成浑然一体的收纳舱抽屉容器。
 */
@Composable
private fun VirtualizedVaultHeaderCard(
    summaryLeftText: String,
    collapsedRightHighlight: String,
    expandedRightHighlight: String,
    summarySubtitle: String?,
    expandedHintText: String,
    trayTintColor: Color,
    accentTextColor: Color,
    hasExpandedBody: Boolean,
    onExpandToggle: () -> Unit,
    clearActionLabel: String,
    onClearAction: () -> Unit
) {
    val arrowRotation by animateFloatAsState(
        targetValue = if (hasExpandedBody) 180f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "VaultArrowRotation"
    )
    val baseSurface = MaterialTheme.colorScheme.surface
    val isDark = baseSurface.luminance() < 0.5f
    val effectiveAccentText = if (isDark) trayTintColor else accentTextColor
    val cornerRadius = 12.dp

    val containerBg = if (hasExpandedBody) {
        trayTintColor.copy(alpha = if (isDark) 0.07f else 0.055f).compositeOver(baseSurface)
    } else {
        trayTintColor.copy(alpha = if (isDark) 0.09f else 0.075f).compositeOver(baseSurface)
    }
    val borderColor = if (hasExpandedBody) {
        trayTintColor.copy(alpha = if (isDark) 0.32f else 0.42f)
    } else {
        trayTintColor.copy(alpha = if (isDark) 0.30f else 0.38f)
    }
    val shape = if (hasExpandedBody) {
        RoundedCornerShape(topStart = cornerRadius, topEnd = cornerRadius)
    } else {
        RoundedCornerShape(cornerRadius)
    }

    val outerModifier = if (hasExpandedBody) {
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(containerBg)
            .drawWithContent {
                drawContent()
                val strokePx = 1.dp.toPx()
                val half = strokePx / 2f
                val r = cornerRadius.toPx()
                val w = size.width
                val h = size.height
                val path = Path().apply {
                    moveTo(half, h)
                    lineTo(half, r)
                    arcTo(
                        rect = Rect(half, half, 2f * r - half, 2f * r - half),
                        startAngleDegrees = 180f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false
                    )
                    lineTo(w - r, half)
                    arcTo(
                        rect = Rect(w - 2f * r + half, half, w - half, 2f * r - half),
                        startAngleDegrees = 270f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false
                    )
                    lineTo(w - half, h)
                }
                drawPath(path = path, color = borderColor, style = Stroke(width = strokePx))
            }
    } else {
        Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .clip(shape)
            .background(containerBg)
            .border(width = 1.dp, color = borderColor, shape = shape)
    }

    Column(modifier = outerModifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onExpandToggle
                )
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = summaryLeftText,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Spacer(modifier = Modifier.width(10.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (hasExpandedBody) expandedRightHighlight else collapsedRightHighlight,
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                        fontWeight = FontWeight.Bold,
                        color = effectiveAccentText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = effectiveAccentText.copy(alpha = 0.85f),
                        modifier = Modifier
                            .size(16.dp)
                            .rotate(arrowRotation)
                    )
                }
            }

            if (!hasExpandedBody && !summarySubtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = summarySubtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (hasExpandedBody) {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 12.dp),
                thickness = 0.5.dp,
                color = trayTintColor.copy(alpha = 0.24f)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 10.dp, top = 7.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = expandedHintText,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.2.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            trayTintColor
                                .copy(alpha = if (isDark) 0.20f else 0.16f)
                                .compositeOver(baseSurface)
                        )
                        .border(0.8.dp, effectiveAccentText.copy(alpha = 0.34f), RoundedCornerShape(8.dp))
                        .clickable(onClick = onClearAction)
                        .padding(horizontal = 10.dp, vertical = 4.5.dp)
                ) {
                    Text(
                        text = clearActionLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.2.sp),
                        fontWeight = FontWeight.Bold,
                        color = if (isDark) {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.90f)
                        } else {
                            effectiveAccentText
                        },
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * 适配 `LazyColumn` 扁平虚拟化的收纳舱子卡片托盘切片：
 * 在保持每张子卡为独立 `itemsIndexed` 虚拟化项（及精确视口遥测 key）的前提下，
 * 续接微着色背景、左右连续细边框与 `10.dp` 内部缩进，并在末项完成下圆角封口。
 */
@Composable
private fun VirtualizedVaultBodySlice(
    isFirst: Boolean,
    isLast: Boolean,
    trayTintColor: Color,
    content: @Composable () -> Unit
) {
    val baseSurface = MaterialTheme.colorScheme.surface
    val isDark = baseSurface.luminance() < 0.5f
    val cornerRadius = 12.dp
    val containerBg = trayTintColor.copy(alpha = if (isDark) 0.07f else 0.055f).compositeOver(baseSurface)
    val borderColor = trayTintColor.copy(alpha = if (isDark) 0.32f else 0.42f)

    val containerModifier = if (isLast) {
        val bottomShape = RoundedCornerShape(bottomStart = cornerRadius, bottomEnd = cornerRadius)
        Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .clip(bottomShape)
            .background(containerBg)
            .drawWithContent {
                drawContent()
                val strokePx = 1.dp.toPx()
                val half = strokePx / 2f
                val r = cornerRadius.toPx()
                val w = size.width
                val h = size.height
                val path = Path().apply {
                    moveTo(half, 0f)
                    lineTo(half, h - r)
                    arcTo(
                        rect = Rect(half, h - 2f * r + half, 2f * r - half, h - half),
                        startAngleDegrees = 180f,
                        sweepAngleDegrees = -90f,
                        forceMoveTo = false
                    )
                    lineTo(w - r, h - half)
                    arcTo(
                        rect = Rect(w - 2f * r + half, h - 2f * r + half, w - half, h - half),
                        startAngleDegrees = 90f,
                        sweepAngleDegrees = -90f,
                        forceMoveTo = false
                    )
                    lineTo(w - half, 0f)
                }
                drawPath(path = path, color = borderColor, style = Stroke(width = strokePx))
            }
    } else {
        Modifier
            .fillMaxWidth()
            .background(containerBg)
            .drawWithContent {
                drawContent()
                val strokePx = 1.dp.toPx()
                val half = strokePx / 2f
                val w = size.width
                val h = size.height
                drawLine(
                    color = borderColor,
                    start = Offset(half, 0f),
                    end = Offset(half, h),
                    strokeWidth = strokePx
                )
                drawLine(
                    color = borderColor,
                    start = Offset(w - half, 0f),
                    end = Offset(w - half, h),
                    strokeWidth = strokePx
                )
            }
    }

    Box(
        modifier = containerModifier.padding(
            start = 10.dp,
            end = 10.dp,
            top = if (isFirst) 8.dp else 9.dp,
            bottom = if (isLast) 11.dp else 0.dp
        )
    ) {
        content()
    }
}

private const val INBOX_IDLE_CAP_MILLIS = 30_000L
