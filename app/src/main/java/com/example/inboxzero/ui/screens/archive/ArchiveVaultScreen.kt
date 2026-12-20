package com.example.inboxzero.ui.screens.archive

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.core.notificationlistening.service.NotificationIntentCache
import com.example.inboxzero.core.notificationlistening.service.WindowLaunchOutcome
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.model.FeedbackRatingTier
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.experiment.ExperimentTelemetry
import com.example.inboxzero.ui.components.inbox.BoundedSessionMessageViewport
import com.example.inboxzero.ui.components.inbox.InboxFeedbackBar
import com.example.inboxzero.ui.components.inbox.InboxSessionOpenBar
import com.example.inboxzero.ui.components.inbox.InboxUrgencyBadge
import com.example.inboxzero.ui.components.inbox.resolveLocalizedTitle
import com.example.inboxzero.ui.components.shared.notificationapplogo.NotificationAppLogo
import com.example.inboxzero.ui.components.shared.pillrows.SegmentedPillRow
import com.example.inboxzero.ui.theme.AppStrings
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiAmber
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiGold
import com.example.inboxzero.ui.theme.MorandiGoldDeep
import com.example.inboxzero.ui.theme.MorandiGreen
import com.example.inboxzero.ui.theme.MorandiPurple
import com.example.inboxzero.ui.theme.MorandiRed
import com.example.inboxzero.ui.theme.MorandiSlate
import com.example.inboxzero.ui.theme.MorandiTeal
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private data class ArchiveDateGroup(
    val dateKey: String,
    val dateHeader: String,
    val sessions: List<InboxSession>
)

/**
 * 历史归档消息库独立二级全屏页面 (Archive History Vault Screen)
 *
 * 人机工效与渐进式信息披露 (Progressive Disclosure) 设计：
 * 1. 列表按当前排序维度（归档时间 / 接收时间）自动提取「今天 / 昨天 / MM-dd」日期分组头；
 * 2. 折叠态严格保持与首页一致的极简两行结构（标题+时刻+角标 / 一句话摘要），无来源赘字与冗余按钮；
 * 3. 左划卡片露出莫兰迪青绿色「↩ 恢复」抽屉（对称首页左划归档肌肉记忆）；
 * 4. 单击展开后完整呈现历史消息气泡、复制提取码/打开应用胶囊、双时间轴脚注、五档滑块校准与底部「↩ 恢复至看板」主按钮。
 */
@Composable
fun ArchiveVaultScreen(
    viewModel: ArchiveVaultViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    val handleBack = {
        focusManager.clearFocus()
        onNavigateBack()
    }
    BackHandler(onBack = handleBack)

    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val uiState by viewModel.uiState.collectAsState()
    val intentCacheVersion by NotificationIntentCache.cacheVersion.collectAsState()

    var revealedRestoreSessionId by rememberSaveable { mutableStateOf<String?>(null) }

    fun triggerHaptic() {
        if (uiState.isHapticEnabled) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    fun handleRestore(session: InboxSession) {
        triggerHaptic()
        if (revealedRestoreSessionId == session.sessionId) {
            revealedRestoreSessionId = null
        }
        ExperimentTelemetry.recordCardAction(
            visitId = null,
            action = "ARCHIVE_RESTORE",
            sessionId = session.sessionId,
            packageName = session.packageName,
            messageCount = session.messages.size
        )
        val title = session.resolveLocalizedTitle(strings)
        viewModel.restoreSessionToInbox(session.sessionId)
        Toast.makeText(
            context,
            strings.archiveToastRestored.replace("%s", title),
            Toast.LENGTH_SHORT
        ).show()
    }

    fun handleCopyCode(code: String) {
        triggerHaptic()
        ExperimentTelemetry.recordCardAction(
            visitId = null,
            action = "ARCHIVE_COPY_CODE"
        )
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("InboxZeroArchivedCode", code))
        Toast.makeText(
            context,
            strings.inboxToastCodeCopied.replace("%s", code),
            Toast.LENGTH_SHORT
        ).show()
    }

    fun handleOpenTargetWindow(session: InboxSession) {
        triggerHaptic()
        val outcome = NotificationIntentCache.launchTargetWindow(context = context, session = session)
        ExperimentTelemetry.recordCardAction(
            visitId = null,
            action = "ARCHIVE_JUMP_WINDOW",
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

    fun handleOpenSourceApp(session: InboxSession) {
        triggerHaptic()
        val launched = NotificationIntentCache.launchAppHome(
            context = context,
            packageName = session.packageName
        )
        ExperimentTelemetry.recordCardAction(
            visitId = null,
            action = "ARCHIVE_JUMP_APP",
            sessionId = session.sessionId,
            packageName = session.packageName,
            messageCount = session.messages.size,
            extraTag = if (launched) "LAUNCHED" else "APP_UNAVAILABLE"
        )
        if (!launched) {
            Toast.makeText(context, strings.inboxToastAppUnavailable, Toast.LENGTH_SHORT).show()
        }
    }

    val sortLabel = when (uiState.sortMode) {
        ArchiveSortMode.BY_ARCHIVED_TIME -> strings.archiveSortByArchived
        ArchiveSortMode.BY_RECEIVED_TIME -> strings.archiveSortByReceived
    }

    val nowMillis = System.currentTimeMillis()
    val dateGroups = remember(uiState.visibleSessions, uiState.sortMode, strings) {
        groupSessionsByDate(
            sessions = uiState.visibleSessions,
            sortMode = uiState.sortMode,
            nowMillis = nowMillis,
            strings = strings
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // =====================================================================
        // 1. 极简单行顶栏：返回键 + 标题与数量胶囊 + 右侧排序切换
        // =====================================================================
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(
                        width = 0.8.dp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f),
                        shape = CircleShape
                    )
                    .clickable(onClick = handleBack)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(modifier = Modifier.width(11.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = strings.archiveVaultTitle,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )

                if (uiState.totalArchivedSessions > 0) {
                    Spacer(modifier = Modifier.width(7.dp))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.09f))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = uiState.totalArchivedSessions.toString(),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            val sortAccent = if (uiState.sortMode == ArchiveSortMode.BY_ARCHIVED_TIME) {
                MorandiTeal
            } else {
                MorandiBlue
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(sortAccent.copy(alpha = 0.12f))
                    .border(0.8.dp, sortAccent.copy(alpha = 0.34f), CircleShape)
                    .clickable {
                        triggerHaptic()
                        revealedRestoreSessionId = null
                        viewModel.toggleSortMode()
                    }
                    .padding(horizontal = 10.5.dp, vertical = 5.5.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.SwapVert,
                    contentDescription = null,
                    tint = sortAccent,
                    modifier = Modifier.size(13.5.dp)
                )
                Spacer(modifier = Modifier.width(3.5.dp))
                Text(
                    text = sortLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.2.sp),
                    fontWeight = FontWeight.Bold,
                    color = sortAccent
                )
            }
        }

        // =====================================================================
        // 2. 轻量搜索框 + 五大应用分类胶囊
        // =====================================================================
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            ArchiveSearchField(
                query = uiState.searchQuery,
                placeholder = strings.archiveSearchPlaceholder,
                onQueryChange = {
                    revealedRestoreSessionId = null
                    viewModel.updateSearchQuery(it)
                },
                onClear = {
                    revealedRestoreSessionId = null
                    viewModel.updateSearchQuery("")
                    focusManager.clearFocus()
                }
            )

            SegmentedPillRow(
                options = strings.inboxCategoryTabs,
                selectedIndex = uiState.selectedCategoryTab,
                onOptionSelected = {
                    revealedRestoreSessionId = null
                    viewModel.selectCategoryTab(it)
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

        Spacer(modifier = Modifier.height(6.dp))

        // =====================================================================
        // 3. 按日分组极简列表 / 空态反馈
        // =====================================================================
        if (!uiState.isLoading && uiState.visibleSessions.isEmpty()) {
            val isFilteredEmpty = uiState.totalArchivedSessions > 0 &&
                (uiState.searchQuery.isNotBlank() || uiState.selectedCategoryTab != 0)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.08f))
                    ) {
                        Icon(
                            imageVector = if (isFilteredEmpty) Icons.Outlined.Search else Icons.Outlined.Inventory2,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.58f),
                            modifier = Modifier.size(25.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (isFilteredEmpty) strings.archiveNoMatchTitle else strings.archiveEmptyTitle,
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f),
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = if (isFilteredEmpty) strings.archiveNoMatchSubtitle else strings.archiveEmptySubtitle,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.2.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.70f),
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(8.5.dp)
            ) {
                dateGroups.forEach { group ->
                    item(key = "header_${group.dateKey}") {
                        Text(
                            text = group.dateHeader,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.2.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
                            modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 1.dp)
                        )
                    }

                    items(
                        items = group.sessions,
                        key = { it.sessionId }
                    ) { session ->
                        val canOpenWindow = remember(session.sessionId, session.messages, intentCacheVersion) {
                            NotificationIntentCache.hasTargetWindowIntent(session)
                        }

                        ArchivedSessionCard(
                            session = session,
                            sortMode = uiState.sortMode,
                            isExpanded = (uiState.expandedSessionId == session.sessionId),
                            isRestoreRevealed = (revealedRestoreSessionId == session.sessionId),
                            isAiEnabled = uiState.isAiEnabled,
                            isHapticEnabled = uiState.isHapticEnabled,
                            canOpenTargetWindow = canOpenWindow,
                            onExpandToggle = {
                                if (revealedRestoreSessionId == session.sessionId) {
                                    revealedRestoreSessionId = null
                                } else {
                                    revealedRestoreSessionId = null
                                    viewModel.toggleSessionExpanded(session.sessionId)
                                }
                            },
                            onRestoreRevealChange = { revealed ->
                                if (revealed) {
                                    triggerHaptic()
                                    revealedRestoreSessionId = session.sessionId
                                } else if (revealedRestoreSessionId == session.sessionId) {
                                    revealedRestoreSessionId = null
                                }
                            },
                            onRestoreClick = { handleRestore(session) },
                            onCopyCode = { code -> handleCopyCode(code) },
                            onOpenTargetWindow = { handleOpenTargetWindow(session) },
                            onOpenSourceApp = { handleOpenSourceApp(session) },
                            onConfirmFeedbackAccurate = {
                                viewModel.confirmSessionFeedbackAccurate(session.sessionId)
                            },
                            onSelectFeedbackTier = { tier ->
                                viewModel.submitSessionTierCorrection(session.sessionId, tier)
                            },
                            onResetFeedback = {
                                viewModel.resetSessionFeedback(session.sessionId)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArchiveSearchField(
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit
) {
    var textFieldValue by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(text = query, selection = TextRange(query.length)))
    }
    LaunchedEffect(query) {
        if (query != textFieldValue.text && textFieldValue.composition == null) {
            textFieldValue = TextFieldValue(text = query, selection = TextRange(query.length))
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(
                width = 0.8.dp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f),
                shape = RoundedCornerShape(12.dp)
            )
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Icon(
            imageVector = Icons.Outlined.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.60f),
            modifier = Modifier.size(16.5.dp)
        )

        Spacer(modifier = Modifier.width(8.dp))

        Box(modifier = Modifier.weight(1f)) {
            if (textFieldValue.text.isEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.8.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = textFieldValue,
                onValueChange = { newValue ->
                    textFieldValue = newValue
                    if (newValue.text != query) {
                        onQueryChange(newValue.text)
                    }
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 12.8.sp,
                    color = MaterialTheme.colorScheme.onSurface
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (textFieldValue.text.isNotEmpty()) {
            Spacer(modifier = Modifier.width(6.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(19.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f))
                    .clickable {
                        textFieldValue = TextFieldValue("")
                        onClear()
                    }
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Clear",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(12.5.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArchivedSessionCard(
    session: InboxSession,
    sortMode: ArchiveSortMode,
    isExpanded: Boolean,
    isRestoreRevealed: Boolean,
    isAiEnabled: Boolean,
    isHapticEnabled: Boolean,
    canOpenTargetWindow: Boolean,
    onExpandToggle: () -> Unit,
    onRestoreRevealChange: (Boolean) -> Unit,
    onRestoreClick: () -> Unit,
    onCopyCode: (String) -> Unit,
    onOpenTargetWindow: () -> Unit,
    onOpenSourceApp: () -> Unit,
    onConfirmFeedbackAccurate: () -> Unit,
    onSelectFeedbackTier: (FeedbackRatingTier) -> Unit,
    onResetFeedback: () -> Unit
) {
    val strings = LocalAppStrings.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current

    val restoreDrawerWidth = 78.dp
    val maxRevealPx = remember(density) { with(density) { restoreDrawerWidth.toPx() } }
    val offsetX = remember { Animatable(0f) }

    var isFeedbackSliderOpen by remember { mutableStateOf(false) }
    var livePreviewTier by remember { mutableStateOf<FeedbackRatingTier?>(null) }
    var optimisticCommittedTier by remember(
        session.sessionId,
        session.feedbackState,
        session.userTargetTier,
        session.urgencyScore,
        session.isTimeSensitive
    ) {
        mutableStateOf<FeedbackRatingTier?>(null)
    }

    LaunchedEffect(isRestoreRevealed) {
        val target = if (isRestoreRevealed) -maxRevealPx else 0f
        if (offsetX.targetValue != target) {
            offsetX.animateTo(
                targetValue = target,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
            )
        }
    }

    LaunchedEffect(isExpanded) {
        if (!isExpanded) {
            isFeedbackSliderOpen = false
            livePreviewTier = null
        }
    }

    val persistedEffectiveTier = remember(
        session.urgencyScore,
        session.isTimeSensitive,
        session.userTargetTier
    ) {
        session.userTargetTier ?: FeedbackRatingTier.fromSessionState(
            score = session.urgencyScore,
            isInstantOrExpiredAuth = session.isTimeSensitive
        )
    }

    val showAiEvaluation = isAiEnabled && session.hasEvaluatedScore
    val activeVisualTier = livePreviewTier ?: optimisticCommittedTier ?: persistedEffectiveTier
    val effectiveScore = (livePreviewTier ?: optimisticCommittedTier)?.canonicalScore
        ?: if (activeVisualTier == FeedbackRatingTier.INSTANT) 100 else session.urgencyScore
    val isGoldInstantStyle = showAiEvaluation && (activeVisualTier == FeedbackRatingTier.INSTANT)

    val baseAccent = when {
        !showAiEvaluation -> MorandiBlue
        isGoldInstantStyle -> MorandiGoldDeep
        effectiveScore >= 70 -> MorandiRed
        effectiveScore >= 45 -> MorandiAmber
        effectiveScore >= 20 -> MorandiGreen
        else -> MorandiSlate
    }

    val stripeColor by animateColorAsState(
        targetValue = baseAccent.copy(alpha = if (isDark) 0.56f else 0.66f),
        label = "ArchiveStripeColor"
    )

    val cardBgColor by animateColorAsState(
        targetValue = if (isGoldInstantStyle) {
            MorandiGold.copy(alpha = if (isDark) 0.14f else 0.16f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        label = "ArchiveCardBg"
    )

    val latestMessage = session.messages.lastOrNull()
    val rawLatestSingleLine = remember(latestMessage) {
        latestMessage?.content
            ?.lineSequence()
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.joinToString(" ")
            .orEmpty()
    }
    val isFoldedNoiseTier = showAiEvaluation &&
        !isGoldInstantStyle &&
        effectiveScore < UserPreferenceSettings.NOISE_VAULT_SCORE_CEILING
    val collapsedBody = when {
        session.isPurePrivacyBlindBox && !rawLatestSingleLine.startsWith("【") -> strings.inboxPrivacyHiddenPrompt
        !showAiEvaluation -> rawLatestSingleLine
        isFoldedNoiseTier -> rawLatestSingleLine
        !session.aiSummary.isNullOrBlank() -> session.aiSummary
        else -> rawLatestSingleLine
    }

    val primaryTimestamp = when (sortMode) {
        ArchiveSortMode.BY_ARCHIVED_TIME -> session.latestArchivedAt ?: session.latestPostTime
        ArchiveSortMode.BY_RECEIVED_TIME -> session.latestPostTime
    }
    val shortClockText = remember(primaryTimestamp) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(primaryTimestamp))
    }

    val nowMillis = System.currentTimeMillis()
    val expandedDualTimeFootnote = remember(
        session.latestArchivedAt,
        session.latestPostTime,
        strings
    ) {
        formatArchiveDualTimeLine(
            archivedAtMillis = session.latestArchivedAt,
            receivedAtMillis = session.latestPostTime,
            nowMillis = nowMillis,
            strings = strings
        )
    }

    val currentEffectiveTier = optimisticCommittedTier ?: persistedEffectiveTier
    val collapsedSummaryMaxLines = if (isGoldInstantStyle || effectiveScore >= 70) 2 else 1
    val cardShape = RoundedCornerShape(14.dp)

    Box(
        modifier = Modifier.fillMaxWidth()
    ) {
        // 底层：左划露出的莫兰迪青绿色「↩ 恢复」抽屉（与首页左划归档对称）
        if (offsetX.value < -2f || isRestoreRevealed) {
            Box(
                contentAlignment = Alignment.CenterEnd,
                modifier = Modifier
                    .matchParentSize()
                    .clip(cardShape)
                    .background(MorandiTeal.copy(alpha = 0.15f))
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .width(restoreDrawerWidth)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp))
                        .background(MorandiTeal)
                        .clickable {
                            onRestoreRevealChange(false)
                            onRestoreClick()
                        }
                ) {
                    Text(
                        text = strings.archiveBtnRestoreShort,
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp),
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }
        }

        // 顶层：极简两行归档会话卡片
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .fillMaxWidth()
                .clip(cardShape)
                .background(cardBgColor)
                .drawBehind {
                    drawRect(
                        color = stripeColor,
                        size = Size(44.dp.toPx(), size.height)
                    )
                }
                .border(
                    width = 0.8.dp,
                    color = baseAccent.copy(alpha = if (isExpanded) 0.36f else 0.18f),
                    shape = cardShape
                )
                .draggable(
                    enabled = !isFeedbackSliderOpen,
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { delta ->
                        coroutineScope.launch {
                            val newOffset = (offsetX.value + delta).coerceIn(-maxRevealPx * 1.08f, 0f)
                            offsetX.snapTo(newOffset)
                        }
                    },
                    onDragStopped = { velocity ->
                        val shouldReveal = offsetX.value < -maxRevealPx * 0.4f || velocity < -600f
                        onRestoreRevealChange(shouldReveal)
                        coroutineScope.launch {
                            offsetX.animateTo(
                                targetValue = if (shouldReveal) -maxRevealPx else 0f,
                                animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                            )
                        }
                    }
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onExpandToggle
                )
        ) {
            // 左侧莫兰迪磨砂色带 + 应用几何剪影图标（色带由 Row.drawBehind 单遍铺满，彻底消除 IntrinsicSize.Min）
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.width(44.dp)
            ) {
                NotificationAppLogo(
                    packageName = session.packageName,
                    tint = Color.White.copy(alpha = 0.92f),
                    size = if (isGoldInstantStyle || effectiveScore >= 70) 20.5.dp else 18.5.dp,
                    forceSecurityShield = isGoldInstantStyle
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 13.dp, vertical = 11.dp)
            ) {
                // 第一行：会话标题 + 条数 + 简短时刻 (HH:mm) ……………… 右侧评分角标
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = session.resolveLocalizedTitle(strings),
                            style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.3.sp),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )

                        if (session.messages.size > 1) {
                            Text(
                                text = " · ${session.messages.size}",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.2.sp),
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                            )
                        }

                        Spacer(modifier = Modifier.width(6.dp))

                        Text(
                            text = shortClockText,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.8.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.52f),
                            maxLines = 1
                        )
                    }

                    if (showAiEvaluation) {
                        Spacer(modifier = Modifier.width(8.dp))
                        InboxUrgencyBadge(
                            isAnalyzing = false,
                            score = effectiveScore,
                            isRead = true,
                            isDegradedFallback = session.isDegradedFallback,
                            showPrivacyWarning = session.showPrivacyWarningBadge &&
                                livePreviewTier == null &&
                                optimisticCommittedTier == null,
                            isInstantActive = false,
                            isInstantExpired = false,
                            isStaticInstantGold = isGoldInstantStyle
                        )
                    } else if (session.showPrivacyWarningBadge) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "⚠️",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                // 第二行：一句话精炼摘要（折叠态到此为止，干干净净）
                Text(
                    text = collapsedBody,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.6.sp,
                        lineHeight = 17.8.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                    maxLines = if (isExpanded) 4 else collapsedSummaryMaxLines,
                    overflow = TextOverflow.Ellipsis
                )

                // =============================================================
                // 展开态（渐进式披露）：完整消息气泡 + 复制/跳转胶囊 + 双时间脚注 + 五档滑块 + 恢复大按钮
                // =============================================================
                AnimatedVisibility(
                    visible = isExpanded,
                    enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                    exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp)
                    ) {
                        HorizontalDivider(
                            thickness = 0.6.dp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f)
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        BoundedSessionMessageViewport(
                            sessionId = session.sessionId,
                            messages = session.messages,
                            isExpanded = isExpanded,
                            accentColor = baseAccent,
                            maxViewportHeight = 232.dp,
                            itemSpacing = 6.dp,
                            endContentPadding = 6.dp
                        ) { msg ->
                            ArchivedMessageBubble(
                                message = msg,
                                isGroupChat = (session.messageType == 2),
                                sessionDisplayTitle = session.groupName ?: session.resolveLocalizedTitle(strings)
                            )
                        }

                        if (showAiEvaluation && !session.extractedCode.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(baseAccent.copy(alpha = 0.12f))
                                        .border(0.8.dp, baseAccent.copy(alpha = 0.32f), CircleShape)
                                        .clickable { onCopyCode(session.extractedCode) }
                                        .padding(horizontal = 10.dp, vertical = 4.5.dp)
                                ) {
                                    Text(
                                        text = "${strings.inboxBtnCopyCode} ${session.extractedCode}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        InboxSessionOpenBar(
                            canOpenTargetWindow = canOpenTargetWindow,
                            accentColor = baseAccent,
                            isHapticEnabled = isHapticEnabled,
                            onOpenTargetWindow = onOpenTargetWindow,
                            onOpenSourceApp = onOpenSourceApp
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MorandiTeal.copy(alpha = 0.16f))
                                .clickable(onClick = onRestoreClick)
                                .padding(vertical = 8.5.dp)
                        ) {
                            Text(
                                text = strings.archiveBtnRestore,
                                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.4.sp),
                                fontWeight = FontWeight.Bold,
                                color = MorandiTeal
                            )
                        }

                        Spacer(modifier = Modifier.height(7.dp))

                        Text(
                            text = expandedDualTimeFootnote,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.56f)
                        )

                        if (showAiEvaluation && !session.isPurePrivacyBlindBox) {
                            Spacer(modifier = Modifier.height(8.dp))
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            InboxFeedbackBar(
                                currentEffectiveTier = currentEffectiveTier,
                                feedbackState = session.feedbackState,
                                userTargetTier = optimisticCommittedTier ?: session.userTargetTier,
                                isHapticEnabled = isHapticEnabled,
                                onConfirmAccurate = {
                                    optimisticCommittedTier = null
                                    onConfirmFeedbackAccurate()
                                },
                                onTierSelected = { selectedTier ->
                                    optimisticCommittedTier = selectedTier
                                    onSelectFeedbackTier(selectedTier)
                                },
                                onResetFeedback = {
                                    optimisticCommittedTier = null
                                    onResetFeedback()
                                },
                                onSliderLockSwipeChange = { locked ->
                                    isFeedbackSliderOpen = locked
                                },
                                onPreviewTierChange = { previewTier ->
                                    livePreviewTier = previewTier
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

private val ARCHIVE_BUBBLE_TIME_FORMATTER = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
}

@Composable
private fun ArchivedMessageBubble(
    message: InboxMessage,
    isGroupChat: Boolean,
    sessionDisplayTitle: String = ""
) {
    val timeText = remember(message.postTime) {
        ARCHIVE_BUBBLE_TIME_FORMATTER.get()!!.format(Date(message.postTime))
    }
    val cleanSender = message.senderName.trim()
    val cleanSessionTitle = sessionDisplayTitle.trim()
    val showSpeakerHeader = isGroupChat &&
        cleanSender.isNotEmpty() &&
        !cleanSender.equals(cleanSessionTitle, ignoreCase = true) &&
        !message.content.trimStart().startsWith(cleanSender)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.055f))
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (showSpeakerHeader) {
                Text(
                    text = cleanSender,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = timeText,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.2.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.58f)
            )
        }

        Spacer(modifier = Modifier.height(2.dp))

        Text(
            text = message.content,
            style = MaterialTheme.typography.bodySmall.copy(
                fontSize = 12.4.sp,
                lineHeight = 17.5.sp
            ),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
        )
    }
}

private fun groupSessionsByDate(
    sessions: List<InboxSession>,
    sortMode: ArchiveSortMode,
    nowMillis: Long,
    strings: AppStrings
): List<ArchiveDateGroup> {
    if (sessions.isEmpty()) return emptyList()

    val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }
    val yesterdayCal = (nowCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    val keyFormatter = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
    val sameYearHeaderFormatter = SimpleDateFormat("MM-dd", Locale.getDefault())
    val crossYearHeaderFormatter = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

    val groupedMap = LinkedHashMap<String, Pair<String, MutableList<InboxSession>>>()

    for (session in sessions) {
        val ts = when (sortMode) {
            ArchiveSortMode.BY_ARCHIVED_TIME -> session.latestArchivedAt ?: session.latestPostTime
            ArchiveSortMode.BY_RECEIVED_TIME -> session.latestPostTime
        }
        val date = Date(ts)
        val dateKey = keyFormatter.format(date)

        val bucket = groupedMap.getOrPut(dateKey) {
            val targetCal = Calendar.getInstance().apply { timeInMillis = ts }
            val header = when {
                nowCal.get(Calendar.YEAR) == targetCal.get(Calendar.YEAR) &&
                    nowCal.get(Calendar.DAY_OF_YEAR) == targetCal.get(Calendar.DAY_OF_YEAR) -> {
                    strings.archiveTimeTodayPrefix
                }

                yesterdayCal.get(Calendar.YEAR) == targetCal.get(Calendar.YEAR) &&
                    yesterdayCal.get(Calendar.DAY_OF_YEAR) == targetCal.get(Calendar.DAY_OF_YEAR) -> {
                    strings.archiveTimeYesterdayPrefix
                }

                nowCal.get(Calendar.YEAR) == targetCal.get(Calendar.YEAR) -> {
                    sameYearHeaderFormatter.format(date)
                }

                else -> {
                    crossYearHeaderFormatter.format(date)
                }
            }
            header to mutableListOf()
        }
        bucket.second.add(session)
    }

    return groupedMap.map { (key, pair) ->
        ArchiveDateGroup(
            dateKey = key,
            dateHeader = pair.first,
            sessions = pair.second
        )
    }
}

private fun formatArchiveDualTimeLine(
    archivedAtMillis: Long?,
    receivedAtMillis: Long,
    nowMillis: Long,
    strings: AppStrings
): String {
    val receivedStr = formatCompactTimestamp(receivedAtMillis, nowMillis, strings)
    if (archivedAtMillis == null || archivedAtMillis <= 0L) {
        return strings.archiveTimeReceivedOnlyTemplate.replace("%s", receivedStr)
    }
    val archivedStr = formatCompactTimestamp(archivedAtMillis, nowMillis, strings)
    return String.format(Locale.getDefault(), strings.archiveTimeMetaTemplate, archivedStr, receivedStr)
}

private fun formatCompactTimestamp(
    targetMillis: Long,
    nowMillis: Long,
    strings: AppStrings
): String {
    val diffMs = nowMillis - targetMillis
    if (diffMs in 0L..59_999L) {
        return strings.archiveTimeJustNow
    }

    val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }
    val targetCal = Calendar.getInstance().apply { timeInMillis = targetMillis }
    val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(targetMillis))

    val isSameDay = nowCal.get(Calendar.YEAR) == targetCal.get(Calendar.YEAR) &&
        nowCal.get(Calendar.DAY_OF_YEAR) == targetCal.get(Calendar.DAY_OF_YEAR)
    if (isSameDay) {
        return "${strings.archiveTimeTodayPrefix} $timeFmt"
    }

    val yesterdayCal = (nowCal.clone() as Calendar).apply {
        add(Calendar.DAY_OF_YEAR, -1)
    }
    val isYesterday = yesterdayCal.get(Calendar.YEAR) == targetCal.get(Calendar.YEAR) &&
        yesterdayCal.get(Calendar.DAY_OF_YEAR) == targetCal.get(Calendar.DAY_OF_YEAR)
    if (isYesterday) {
        return "${strings.archiveTimeYesterdayPrefix} $timeFmt"
    }

    return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(targetMillis))
}
