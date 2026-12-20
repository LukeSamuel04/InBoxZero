package com.example.inboxzero.ui.screens.analytics

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.inboxzero.core.analytics.InboxAnalyticsEngine
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.experiment.UsageStatsCollector
import com.example.inboxzero.ui.components.analytics.DailyBarData
import com.example.inboxzero.ui.components.analytics.DonutSliceData
import com.example.inboxzero.ui.components.analytics.InsightAppUsageRankList
import com.example.inboxzero.ui.components.analytics.InsightBarChart
import com.example.inboxzero.ui.components.analytics.InsightDonutChart
import com.example.inboxzero.ui.components.analytics.InsightPairedDualBarChart
import com.example.inboxzero.ui.components.analytics.PairedDailyBarData
import com.example.inboxzero.ui.components.analytics.SegmentedPillRow
import com.example.inboxzero.ui.components.shared.containers.CollapsibleContainer
import com.example.inboxzero.ui.components.shared.containers.SecondaryContainer
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiAmber
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiGreen
import com.example.inboxzero.ui.theme.MorandiPurple
import com.example.inboxzero.ui.theme.MorandiRed
import com.example.inboxzero.ui.theme.MorandiTeal
import com.example.inboxzero.ui.theme.MorandiYellow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * InboxZero 统计与心智洞察主屏幕 (Tab 1: Analytics / Insights Screen)
 *
 * 彻底去重后的极简三卡结构（顺序 B：先通知构成与降噪、再耗时总览与明细、最后每日趋势）：
 * - 卡片 1（仅阶段 B/C，默认收起）：《通知构成与 AI 降噪》—— 合并原顶部 AI 收折率条，消除重复百分比；
 * - 卡片 2（默认展开）：《应用耗时总览与明细》—— `[今日 | 本阶段累计]` 统一控盘 + 蓝(`外部应用`) / 黄(`看板处理`) 总和切换卡 + 同色系水平比例排行；
 * - 卡片 3（默认收起）：《每日耗时趋势 (本阶段)》—— 阶段 B/C 展示分层双独立比例尺的蓝黄并排双柱状图（蓝 `0..100%` / 黄 `0..62%`），阶段 A 退化为单蓝柱。
 */
@Composable
fun AnalyticsScreen(
    viewModel: AnalyticsViewModel,
    isAnalyticsVisible: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val strings = LocalAppStrings.current

    val snapshot by viewModel.analyticsState.collectAsState()
    val isUsageTrackingEnabled by viewModel.isUsageTrackingEnabled.collectAsState()
    val isMessageListeningEnabled by viewModel.isMessageListeningEnabled.collectAsState()
    val isAiEngineEnabled by viewModel.isAiEngineEnabled.collectAsState()
    val hasUsageStatsPermission by viewModel.hasUsageStatsPermission.collectAsState()

    val effectiveAiEnabled = isMessageListeningEnabled && isAiEngineEnabled

    LaunchedEffect(isAnalyticsVisible, isUsageTrackingEnabled) {
        if (isAnalyticsVisible) {
            viewModel.onAnalyticsPageVisible()
        }
    }

    DisposableEffect(lifecycleOwner, isAnalyticsVisible) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && isAnalyticsVisible) {
                viewModel.onAnalyticsPageVisible()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (!isUsageTrackingEnabled && !isMessageListeningEnabled) {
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
                            text = strings.insightListeningOffBadge,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.2.sp),
                            fontWeight = FontWeight.Bold,
                            color = MorandiTeal
                        )
                    }

                    Text(
                        text = strings.insightListeningOffTitle,
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )

                    Text(
                        text = strings.insightListeningOffBody,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.8.sp, lineHeight = 19.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
        return
    }

    val bothSourcesEnabled = isUsageTrackingEnabled && isMessageListeningEnabled

    // 应用耗时总览与明细默认展开，其余模块默认收起
    var isDonutExpanded by rememberSaveable { mutableStateOf(false) }
    var isAppRankExpanded by rememberSaveable { mutableStateOf(true) }
    var isBarExpanded by rememberSaveable { mutableStateOf(false) }

    var appRankScopeIndex by rememberSaveable { mutableIntStateOf(0) } // 0=今日, 1=本阶段累计
    var appRankSourceIndex by rememberSaveable { mutableIntStateOf(0) } // 0=外部应用(蓝), 1=看板处理(黄)
    var isAppRankShowAll by rememberSaveable { mutableStateOf(false) }

    var selectedCountTabIndex by rememberSaveable { mutableIntStateOf(0) } // 0=按紧急度, 1=按通知来源
    var selectedSliceIndex by remember { mutableStateOf<Int?>(null) }

    var selectedBarIndex by remember { mutableStateOf<Int?>(6) }

    val effectiveSourceIndex = when {
        bothSourcesEnabled -> appRankSourceIndex.coerceIn(0, 1)
        isUsageTrackingEnabled -> 0
        else -> 1
    }

    val stageStartLabel = remember(snapshot.effectiveWindowStartMs) {
        if (snapshot.effectiveWindowStartMs > 0L) {
            SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                .format(Date(snapshot.effectiveWindowStartMs))
        } else {
            "—"
        }
    }

    // -------------------------------------------------------------------------
    // 卡片 1 数据准备：蓝/黄双源总和 + 对应水平比例排行榜
    // -------------------------------------------------------------------------
    val isTodayScope = (appRankScopeIndex == 0)
    val externalTotalSec = if (isTodayScope) snapshot.todayExternalAppSeconds else snapshot.stageTotalExternalAppSeconds
    val boardTotalSec = if (isTodayScope) snapshot.todayInboxBoardSeconds else snapshot.stageInboxBoardSeconds
    val externalActiveCount = if (isTodayScope) snapshot.todayActiveAppCount else snapshot.stageActiveAppCount
    val boardVisitCount = if (isTodayScope) snapshot.todayInboxVisitCount else snapshot.stageInboxVisitCount
    val boardArchivedCount = if (isTodayScope) snapshot.todayArchivedSessionCount else snapshot.stageArchivedSessionCount

    val currentAppRankItems = when {
        effectiveSourceIndex == 0 && isTodayScope -> snapshot.todayAppRankList
        effectiveSourceIndex == 0 && !isTodayScope -> snapshot.stageAppRankList
        effectiveSourceIndex == 1 && isTodayScope -> snapshot.todayBoardAppRankList
        else -> snapshot.stageBoardAppRankList
    }

    val card1LeftSummary = if (bothSourcesEnabled) {
        String.format(
            strings.insightDualBarSummaryLeft,
            InboxAnalyticsEngine.formatDurationSmart(externalTotalSec),
            InboxAnalyticsEngine.formatDurationSmart(boardTotalSec)
        )
    } else if (isTodayScope) {
        String.format(strings.insightAppRankSummaryLeftToday, currentAppRankItems.size)
    } else {
        String.format(strings.insightAppRankSummaryLeftStage, currentAppRankItems.size)
    }

    val card1RightHighlight = currentAppRankItems.firstOrNull()?.let { top ->
        "${top.appDisplayName} ${InboxAnalyticsEngine.formatDurationSmart(top.foregroundSeconds)}"
    } ?: strings.insightAppRankSummaryRightEmpty

    val externalLabel = if (bothSourcesEnabled) {
        strings.insightSourceExternalLabel
    } else {
        strings.insightStageAPhoneTotalLabel
    }
    val externalSubText = if (bothSourcesEnabled) {
        String.format(strings.insightExternalActiveSub, externalActiveCount)
    } else {
        String.format(
            strings.insightStageAPhoneSub,
            externalActiveCount,
            InboxAnalyticsEngine.formatDurationSmart(snapshot.stageDailyAvgExternalAppSeconds)
        )
    }
    val boardSubText = String.format(
        strings.insightBoardVisitsSub,
        boardVisitCount,
        boardArchivedCount
    )

    // -------------------------------------------------------------------------
    // 卡片 2 数据准备：双色并排分层比例尺每日趋势（阶段 B/C）或单蓝柱（阶段 A）
    // -------------------------------------------------------------------------
    val pairedDailyBars = remember(snapshot.dailyTrend, strings) {
        snapshot.dailyTrend.map { point ->
            val label = if (point.isToday) {
                strings.insightTodayShort
            } else {
                strings.weekDaysShort.getOrElse(point.dayOfWeekIndex) { "" }
            }
            PairedDailyBarData(
                dayLabel = label,
                isBeforeStageStart = point.isBeforeStageStart,
                externalValue = point.externalAppSeconds.toFloat(),
                externalTopText = InboxAnalyticsEngine.formatDurationSmart(
                    point.externalAppSeconds,
                    compactHours = true
                ),
                externalDetailText = InboxAnalyticsEngine.formatDurationSmart(point.externalAppSeconds),
                boardValue = point.inboxBoardSeconds.toFloat(),
                boardTopText = InboxAnalyticsEngine.formatDurationSmart(
                    point.inboxBoardSeconds,
                    compactHours = true
                ),
                boardDetailText = InboxAnalyticsEngine.formatDurationSmart(point.inboxBoardSeconds)
            )
        }
    }

    val selectedDayIdx = (selectedBarIndex ?: 6).coerceIn(0, (pairedDailyBars.size - 1).coerceAtLeast(0))
    val selectedDayBar = pairedDailyBars.getOrNull(selectedDayIdx)
    val selectedDayCalloutText = if (selectedDayBar == null) {
        ""
    } else if (selectedDayBar.isBeforeStageStart) {
        String.format(strings.insightDualPreStageHint, selectedDayBar.dayLabel)
    } else {
        String.format(
            strings.insightDualSelectedDayTemplate,
            selectedDayBar.dayLabel,
            selectedDayBar.externalDetailText,
            selectedDayBar.boardDetailText
        )
    }

    val singleDailyBars = remember(snapshot.dailyTrend, isUsageTrackingEnabled, strings) {
        snapshot.dailyTrend.map { point ->
            val label = if (point.isToday) {
                strings.insightTodayShort
            } else {
                strings.weekDaysShort.getOrElse(point.dayOfWeekIndex) { "" }
            }
            if (point.isBeforeStageStart) {
                DailyBarData(dayLabel = label, value = 0f, topValueText = "—")
            } else {
                val sec = if (isUsageTrackingEnabled) point.externalAppSeconds else point.inboxBoardSeconds
                DailyBarData(
                    dayLabel = label,
                    value = sec.toFloat(),
                    topValueText = InboxAnalyticsEngine.formatDurationSmart(sec, compactHours = true)
                )
            }
        }
    }

    val barLeftSummary = if (bothSourcesEnabled) {
        String.format(
            strings.insightDualBarSummaryLeft,
            InboxAnalyticsEngine.formatDurationSmart(snapshot.stageTotalExternalAppSeconds),
            InboxAnalyticsEngine.formatDurationSmart(snapshot.stageInboxBoardSeconds)
        )
    } else {
        val total = if (isUsageTrackingEnabled) snapshot.stageTotalExternalAppSeconds else snapshot.stageInboxBoardSeconds
        String.format(strings.insightBarSummaryLeftStage, InboxAnalyticsEngine.formatDurationSmart(total))
    }

    val barRightHighlight = if (bothSourcesEnabled) {
        String.format(
            strings.insightDualBarSummaryRight,
            InboxAnalyticsEngine.formatDurationSmart(snapshot.stageDailyAvgExternalAppSeconds),
            InboxAnalyticsEngine.formatDurationSmart(snapshot.stageDailyAvgInboxBoardSeconds)
        )
    } else {
        val avg = if (isUsageTrackingEnabled) snapshot.stageDailyAvgExternalAppSeconds else snapshot.stageDailyAvgInboxBoardSeconds
        val tod = if (isUsageTrackingEnabled) snapshot.todayExternalAppSeconds else snapshot.todayInboxBoardSeconds
        String.format(
            strings.insightBarSummaryRight,
            InboxAnalyticsEngine.formatDurationSmart(avg),
            InboxAnalyticsEngine.formatDurationSmart(tod)
        )
    }

    // -------------------------------------------------------------------------
    // 卡片 3 数据准备：纯通知数量构成环形图（无重复耗时 tab）
    // -------------------------------------------------------------------------
    val effectiveCountDimension = if (effectiveAiEnabled) {
        selectedCountTabIndex.coerceIn(0, 1)
    } else {
        1
    }
    LaunchedEffect(effectiveAiEnabled) {
        if (!effectiveAiEnabled) {
            selectedCountTabIndex = 1
            selectedSliceIndex = null
        }
    }

    val uCount = strings.insightUnitCount
    val countSlices = remember(effectiveCountDimension, snapshot, strings) {
        if (effectiveCountDimension == 0) {
            val dist = snapshot.urgencyDistribution
            val total = dist.totalCount.coerceAtLeast(1)
            val highPct = ((dist.highCount * 100.0) / total).roundToInt()
            val medPct = ((dist.mediumCount * 100.0) / total).roundToInt()
            val lowPct = ((dist.lowCount * 100.0) / total).roundToInt()

            listOf(
                DonutSliceData(
                    id = "high",
                    label = strings.sliceHighUrgency,
                    value = dist.highCount.toFloat(),
                    formattedValue = "${dist.highCount} $uCount ($highPct%)",
                    color = MorandiRed
                ),
                DonutSliceData(
                    id = "med",
                    label = strings.sliceMedUrgency,
                    value = dist.mediumCount.toFloat(),
                    formattedValue = "${dist.mediumCount} $uCount ($medPct%)",
                    color = MorandiAmber
                ),
                DonutSliceData(
                    id = "low",
                    label = strings.sliceLowUrgency,
                    value = dist.lowCount.toFloat(),
                    formattedValue = "${dist.lowCount} $uCount ($lowPct%)",
                    color = MorandiGreen
                )
            )
        } else {
            val total = snapshot.totalEvaluatedCount.coerceAtLeast(1)
            val chatCnt = snapshot.countByCategory[AppCategory.CHAT] ?: 0
            val workCnt = snapshot.countByCategory[AppCategory.WORK] ?: 0
            val serviceCnt = snapshot.countByCategory[AppCategory.SERVICE] ?: 0
            val feedCnt = snapshot.countByCategory[AppCategory.FEED] ?: 0

            listOf(
                DonutSliceData(
                    id = "chat",
                    label = strings.slicePlatformWeChat,
                    value = chatCnt.toFloat(),
                    formattedValue = "$chatCnt $uCount (${((chatCnt * 100.0) / total).roundToInt()}%)",
                    color = MorandiGreen
                ),
                DonutSliceData(
                    id = "work",
                    label = strings.slicePlatformMail,
                    value = workCnt.toFloat(),
                    formattedValue = "$workCnt $uCount (${((workCnt * 100.0) / total).roundToInt()}%)",
                    color = MorandiBlue
                ),
                DonutSliceData(
                    id = "service",
                    label = strings.slicePlatformSystem,
                    value = serviceCnt.toFloat(),
                    formattedValue = "$serviceCnt $uCount (${((serviceCnt * 100.0) / total).roundToInt()}%)",
                    color = MorandiAmber
                ),
                DonutSliceData(
                    id = "feed",
                    label = strings.slicePlatformSocial,
                    value = feedCnt.toFloat(),
                    formattedValue = "$feedCnt $uCount (${((feedCnt * 100.0) / total).roundToInt()}%)",
                    color = MorandiPurple
                )
            )
        }
    }

    val activeCategoryTypes = snapshot.countByCategory.values.count { it > 0 }
    val compositionCardTitle = if (effectiveAiEnabled) {
        strings.insightSectionCompositionAi
    } else {
        strings.insightSectionComposition
    }
    val foldRateFormatted = InboxAnalyticsEngine.formatPercentSmart(snapshot.foldRatePercent)
    val foldSubtitle = if (snapshot.autoDismissedShadeCount > 0) {
        String.format(
            strings.insightFoldRateSubWithDismiss,
            snapshot.foldedNoiseCount,
            snapshot.autoDismissedShadeCount
        )
    } else {
        String.format(strings.insightFoldRateSub, snapshot.foldedNoiseCount)
    }

    val donutLeftSummary = if (effectiveAiEnabled) {
        String.format(strings.insightAiFoldSummaryLeft, snapshot.totalEvaluatedCount)
    } else {
        String.format(
            strings.insightStageBCountSummaryLeft,
            snapshot.totalEvaluatedCount,
            activeCategoryTypes
        )
    }

    val donutRightHighlight = if (effectiveAiEnabled) {
        String.format(strings.insightAiFoldSummaryRight, foldRateFormatted)
    } else {
        val topSlice = countSlices.maxByOrNull { it.value }
        val topPct = if (snapshot.totalEvaluatedCount > 0 && topSlice != null && topSlice.value > 0f) {
            "${((topSlice.value / snapshot.totalEvaluatedCount) * 100f).roundToInt()}%"
        } else "0%"
        String.format(
            strings.insightCountDonutSummaryRight.getOrElse(1) { "%1\$s %2\$s" },
            topSlice?.label ?: strings.slicePlatformWeChat,
            topPct
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 0. 顶部 1 行统计窗口锚点（口径 A）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "● ",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = MorandiTeal
            )
            Text(
                text = String.format(
                    strings.insightStageScopeTemplate,
                    stageStartLabel,
                    snapshot.stageDaySpanCount
                ),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 11.8.sp,
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // 权限兜底提示卡
        if (isUsageTrackingEnabled && !hasUsageStatsPermission) {
            UsagePermissionBannerCard(
                badge = strings.insightUsagePermBadge,
                title = strings.insightUsagePermTitle,
                body = strings.insightUsagePermBody,
                actionText = strings.insightUsagePermBtn,
                onActionClick = {
                    runCatching {
                        context.startActivity(UsageStatsCollector.buildUsageAccessSettingsIntent(context))
                    }
                }
            )
        }

        // 卡片 1（仅 B/C 阶段，默认收起）：通知构成与 AI 降噪（合并原独立 AI 收折卡，消除重复百分比）
        if (isMessageListeningEnabled) {
            CollapsibleContainer(
                title = compositionCardTitle,
                summaryLeftText = donutLeftSummary,
                summaryRightHighlight = donutRightHighlight,
                isExpanded = isDonutExpanded,
                onExpandChange = { isDonutExpanded = it }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (effectiveAiEnabled) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MorandiGreen.copy(alpha = 0.14f))
                                .border(0.8.dp, MorandiGreen.copy(alpha = 0.42f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 12.dp, vertical = 8.5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(MorandiGreen)
                            )
                            Text(
                                text = foldSubtitle,
                                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = foldRateFormatted,
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontSize = 13.5.sp,
                                    fontFeatureSettings = "tnum"
                                ),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        SegmentedPillRow(
                            options = strings.insightCountTabOptions,
                            selectedIndex = selectedCountTabIndex.coerceIn(0, 1),
                            onOptionSelected = {
                                selectedCountTabIndex = it
                                selectedSliceIndex = null
                            }
                        )
                    }

                    InsightDonutChart(
                        slices = countSlices,
                        centerDefaultTitle = if (effectiveAiEnabled) {
                            strings.insightCenterTitleCount
                        } else {
                            strings.insightCenterTitleAggregated
                        },
                        centerDefaultValue = if (effectiveCountDimension == 0) {
                            "${snapshot.urgencyDistribution.totalCount} $uCount"
                        } else {
                            "${snapshot.totalEvaluatedCount} $uCount"
                        },
                        selectedSliceIndex = selectedSliceIndex,
                        onSliceSelected = { selectedSliceIndex = it },
                        emptyHintText = strings.insightEmptyHint,
                        chartSize = 185.dp
                    )
                }
            }
        }

        // 卡片 2（默认展开）：应用耗时总览与明细（蓝=外部应用 / 黄=看板处理）
        CollapsibleContainer(
            title = strings.insightSectionAppRank,
            summaryLeftText = card1LeftSummary,
            summaryRightHighlight = card1RightHighlight,
            isExpanded = isAppRankExpanded,
            onExpandChange = { isAppRankExpanded = it }
        ) {
            InsightAppUsageRankList(
                items = currentAppRankItems,
                scopeOptions = strings.insightAppRankScopeOptions,
                selectedScopeIndex = appRankScopeIndex,
                onScopeSelected = {
                    appRankScopeIndex = it
                    isAppRankShowAll = false
                },
                showDualSourceSelector = bothSourcesEnabled,
                selectedSourceIndex = effectiveSourceIndex,
                onSourceSelected = {
                    appRankSourceIndex = it
                    isAppRankShowAll = false
                },
                externalLabel = externalLabel,
                externalTotalText = InboxAnalyticsEngine.formatDurationSmart(externalTotalSec),
                externalSubText = externalSubText,
                boardLabel = strings.insightSourceBoardLabel,
                boardTotalText = InboxAnalyticsEngine.formatDurationSmart(boardTotalSec),
                boardSubText = boardSubText,
                showInboxLinkage = isMessageListeningEnabled,
                isExpandedAll = isAppRankShowAll,
                onToggleExpandAll = { isAppRankShowAll = !isAppRankShowAll },
                emptyHintText = if (effectiveSourceIndex == 1) {
                    strings.insightBoardRankEmptyHint
                } else {
                    strings.insightAppRankEmptyHint
                }
            )
        }

        // 卡片 3（默认收起）：每日耗时趋势（B/C 蓝黄并排分层双比例尺柱状图，A 单蓝柱）
        CollapsibleContainer(
            title = strings.insightSectionDailyTrend,
            summaryLeftText = barLeftSummary,
            summaryRightHighlight = barRightHighlight,
            isExpanded = isBarExpanded,
            onExpandChange = { isBarExpanded = it }
        ) {
            if (bothSourcesEnabled) {
                InsightPairedDualBarChart(
                    bars = pairedDailyBars,
                    selectedBarIndex = selectedBarIndex,
                    onBarSelected = { selectedBarIndex = it },
                    externalLegendLabel = strings.insightDualLegendExternal,
                    boardLegendLabel = strings.insightDualLegendBoard,
                    selectedDayCalloutText = selectedDayCalloutText,
                    externalAvgLabel = if (snapshot.stageDailyAvgExternalAppSeconds > 0.4) {
                        "${strings.insightDualAvgExternalPrefix} ${InboxAnalyticsEngine.formatDurationSmart(snapshot.stageDailyAvgExternalAppSeconds)}"
                    } else null,
                    boardAvgLabel = if (snapshot.stageDailyAvgInboxBoardSeconds > 0.4) {
                        "${strings.insightDualAvgBoardPrefix} ${InboxAnalyticsEngine.formatDurationSmart(snapshot.stageDailyAvgInboxBoardSeconds)}"
                    } else null,
                    externalAverageValue = if (snapshot.stageDailyAvgExternalAppSeconds > 0.4) {
                        snapshot.stageDailyAvgExternalAppSeconds.toFloat()
                    } else null,
                    boardAverageValue = if (snapshot.stageDailyAvgInboxBoardSeconds > 0.4) {
                        snapshot.stageDailyAvgInboxBoardSeconds.toFloat()
                    } else null
                )
            } else {
                val singleAvg = if (isUsageTrackingEnabled) {
                    snapshot.stageDailyAvgExternalAppSeconds
                } else {
                    snapshot.stageDailyAvgInboxBoardSeconds
                }
                val barColor = if (isUsageTrackingEnabled) MorandiBlue else MorandiYellow
                InsightBarChart(
                    bars = singleDailyBars,
                    selectedBarIndex = selectedBarIndex,
                    onBarSelected = { selectedBarIndex = it },
                    averageValue = if (singleAvg > 0.4) singleAvg.toFloat() else null,
                    averageLabel = "${strings.insightBarAvgPrefix} ${InboxAnalyticsEngine.formatDurationSmart(singleAvg)}",
                    activeBarColor = barColor,
                    inactiveBarColor = barColor.copy(alpha = 0.50f)
                )
            }
        }

        Spacer(modifier = Modifier.height(96.dp))
    }
}

@Composable
private fun UsagePermissionBannerCard(
    badge: String,
    title: String,
    body: String,
    actionText: String,
    onActionClick: () -> Unit
) {
    SecondaryContainer(
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(MorandiAmber.copy(alpha = 0.16f))
                        .border(0.8.dp, MorandiAmber.copy(alpha = 0.45f), CircleShape)
                        .padding(horizontal = 10.dp, vertical = 3.5.dp)
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        fontWeight = FontWeight.Bold,
                        color = MorandiAmber
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(MorandiAmber)
                        .clickable(onClick = onActionClick)
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = actionText,
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }

            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.5.sp),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.2.sp, lineHeight = 18.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
