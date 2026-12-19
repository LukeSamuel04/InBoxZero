package com.example.inboxzero.ui.screens.analytics

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.core.analytics.InboxAnalyticsEngine
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.ui.components.analytics.DailyBarData
import com.example.inboxzero.ui.components.analytics.DonutSliceData
import com.example.inboxzero.ui.components.analytics.InsightBarChart
import com.example.inboxzero.ui.components.analytics.InsightDonutChart
import com.example.inboxzero.ui.components.analytics.SegmentedPillRow
import com.example.inboxzero.ui.components.analytics.StatSummaryRow
import com.example.inboxzero.ui.components.shared.containers.CollapsibleContainer
import com.example.inboxzero.ui.components.shared.containers.SecondaryContainer
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiAmber
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiGreen
import com.example.inboxzero.ui.theme.MorandiPurple
import com.example.inboxzero.ui.theme.MorandiRed
import com.example.inboxzero.ui.theme.MorandiTeal
import kotlin.math.roundToInt

/**
 * InboxZero 统计与心智洞察主屏幕 (Tab 1: Analytics / Insights Screen)
 *
 * 全量接入本地真实数据库与毫秒级看板审阅遥测：
 * - 顶部双卡：数据库精确杂音折叠率 + 反事实对照净节省专注时长 ($\hat{T}_{\text{baseline}} - T_{\text{actual}}$)；
 * - 中部环形图：按紧急度 / 按来源平台 / 按物理实测查看耗时三维切换；
 * - 底部柱状图：滚动近 7 天真实处理耗时趋势（最右柱锚定「今日」，虚线锚定活跃日均值）。
 */
@Composable
fun AnalyticsScreen(
    viewModel: AnalyticsViewModel,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val snapshot by viewModel.analyticsState.collectAsState()
    val isMessageListeningEnabled by viewModel.isMessageListeningEnabled.collectAsState()
    val isAiEngineEnabled by viewModel.isAiEngineEnabled.collectAsState()

    if (!isMessageListeningEnabled) {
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

    var isTopMetricsExpanded by rememberSaveable { mutableStateOf(true) }
    var isDonutExpanded by rememberSaveable { mutableStateOf(true) }
    var isBarExpanded by rememberSaveable { mutableStateOf(false) }

    var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
    var selectedSliceIndex by remember { mutableStateOf<Int?>(null) }
    var selectedBarIndex by remember { mutableStateOf<Int?>(6) }

    val visibleTabOptions = remember(isAiEngineEnabled, strings.insightTabOptions) {
        if (isAiEngineEnabled) {
            strings.insightTabOptions
        } else {
            strings.insightTabOptions.drop(1)
        }
    }
    LaunchedEffect(isAiEngineEnabled) {
        if (!isAiEngineEnabled && selectedTabIndex > 1) {
            selectedTabIndex = 0
            selectedSliceIndex = null
        }
    }
    val safeUiTabIndex = selectedTabIndex.coerceIn(0, (visibleTabOptions.size - 1).coerceAtLeast(0))
    // 真实数据维度索引：0 = 按紧急度（仅 AI 开启可见），1 = 按来源平台，2 = 按耗时分布
    val activeDataDimension = if (isAiEngineEnabled) safeUiTabIndex else safeUiTabIndex + 1

    val uCount = strings.insightUnitCount

    // 1. 组装中部三维环形图动态扇区数据
    val currentSlices = remember(activeDataDimension, snapshot, strings) {
        when (activeDataDimension) {
            // Tab 0：按紧急度分布（已保护过期验证码归入高优核心）
            0 -> {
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
            }

            // Tab 1：按四大语义分类分布（聊天 / 办公 / 服务 / 动态）
            1 -> {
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

            // Tab 2：按看板物理实测审阅耗时分布（单位保留浮点秒以保障圆弧比例高精度，文本自适应 s/m）
            else -> {
                val totalSec = snapshot.totalHandlingSeconds.coerceAtLeast(0.001)
                val chatSec = snapshot.handlingSecondsByCategory[AppCategory.CHAT] ?: 0.0
                val workSec = snapshot.handlingSecondsByCategory[AppCategory.WORK] ?: 0.0
                val serviceSec = snapshot.handlingSecondsByCategory[AppCategory.SERVICE] ?: 0.0
                val feedSec = snapshot.handlingSecondsByCategory[AppCategory.FEED] ?: 0.0

                fun fmtSlice(sec: Double): String {
                    val pct = if (snapshot.totalHandlingSeconds > 0.4) {
                        ((sec / totalSec) * 100.0).roundToInt()
                    } else 0
                    return "${InboxAnalyticsEngine.formatDurationSmart(sec)} ($pct%)"
                }

                listOf(
                    DonutSliceData(
                        id = "t_chat",
                        label = strings.slicePlatformWeChat,
                        value = chatSec.toFloat(),
                        formattedValue = fmtSlice(chatSec),
                        color = MorandiGreen
                    ),
                    DonutSliceData(
                        id = "t_work",
                        label = strings.slicePlatformMail,
                        value = workSec.toFloat(),
                        formattedValue = fmtSlice(workSec),
                        color = MorandiBlue
                    ),
                    DonutSliceData(
                        id = "t_service",
                        label = strings.slicePlatformSystem,
                        value = serviceSec.toFloat(),
                        formattedValue = fmtSlice(serviceSec),
                        color = MorandiAmber
                    ),
                    DonutSliceData(
                        id = "t_feed",
                        label = strings.slicePlatformSocial,
                        value = feedSec.toFloat(),
                        formattedValue = fmtSlice(feedSec),
                        color = MorandiPurple
                    )
                )
            }
        }
    }

    // 2. 动态生成折叠容器顶栏左右摘要文案（彻底消除静态写死文案）
    val totalHandlingFormatted = InboxAnalyticsEngine.formatDurationSmart(snapshot.totalHandlingSeconds)

    val donutLeftSummary = when (activeDataDimension) {
        0 -> String.format(
            strings.insightDonutSummaryLeft.getOrElse(0) { "%d" },
            snapshot.urgencyDistribution.totalCount
        )
        1 -> {
            val activeCategoryTypes = snapshot.countByCategory.values.count { it > 0 }
            String.format(
                strings.insightDonutSummaryLeft.getOrElse(1) { "%d" },
                activeCategoryTypes
            )
        }
        else -> String.format(
            strings.insightDonutSummaryLeft.getOrElse(2) { "%s" },
            totalHandlingFormatted
        )
    }

    val donutRightHighlight = when (activeDataDimension) {
        0 -> {
            val scoredTotal = snapshot.urgencyDistribution.totalCount
            val lowPctText = if (scoredTotal > 0) {
                "${((snapshot.urgencyDistribution.lowCount * 100.0) / scoredTotal).roundToInt()}%"
            } else "0%"
            String.format(strings.insightDonutSummaryRight.getOrElse(0) { "%s" }, lowPctText)
        }
        1 -> {
            val topSlice = currentSlices.maxByOrNull { it.value }
            val topPct = if (snapshot.totalEvaluatedCount > 0 && topSlice != null && topSlice.value > 0f) {
                "${((topSlice.value / snapshot.totalEvaluatedCount) * 100f).roundToInt()}%"
            } else "0%"
            String.format(
                strings.insightDonutSummaryRight.getOrElse(1) { "%1\$s %2\$s" },
                topSlice?.label ?: strings.slicePlatformWeChat,
                topPct
            )
        }
        else -> {
            val topTimeSlice = currentSlices.maxByOrNull { it.value }
            val topPct = if (snapshot.totalHandlingSeconds > 0.4 && topTimeSlice != null && topTimeSlice.value > 0f) {
                "${((topTimeSlice.value / snapshot.totalHandlingSeconds) * 100.0).roundToInt()}%"
            } else "0%"
            String.format(
                strings.insightDonutSummaryRight.getOrElse(2) { "%1\$s %2\$s" },
                topTimeSlice?.label ?: strings.slicePlatformWeChat,
                topPct
            )
        }
    }

    // 3. 组装滚动近 7 天柱状图与日均基线
    val dailyBars = remember(snapshot.dailyTrend, strings) {
        snapshot.dailyTrend.map { point ->
            val label = if (point.isToday) {
                strings.insightTodayShort
            } else {
                strings.weekDaysShort.getOrElse(point.dayOfWeekIndex) { "" }
            }
            DailyBarData(
                dayLabel = label,
                value = point.handlingSeconds.toFloat(),
                topValueText = InboxAnalyticsEngine.formatDurationSmart(point.handlingSeconds)
            )
        }
    }

    val todayHandlingFormatted = snapshot.dailyTrend.lastOrNull()?.let {
        InboxAnalyticsEngine.formatDurationSmart(it.handlingSeconds)
    } ?: "0s"
    val avgHandlingFormatted = InboxAnalyticsEngine.formatDurationSmart(snapshot.activeDayAverageSeconds)

    val barLeftSummary = String.format(strings.insightBarSummaryLeft, totalHandlingFormatted)
    val barRightHighlight = String.format(
        strings.insightBarSummaryRight,
        avgHandlingFormatted,
        todayHandlingFormatted
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // 模块一：顶部心智减负双指标卡 (BASE METRICS —— 仅 AI 语义分级开启时展示)
        if (isAiEngineEnabled) {
            StatSummaryRow(
                sectionTitle = strings.insightSectionBaseMetrics,
                leftTitle = strings.insightFoldRateTitle,
                leftValue = InboxAnalyticsEngine.formatPercentSmart(snapshot.foldRatePercent),
                leftSubtitle = String.format(strings.insightFoldRateSub, snapshot.foldedNoiseCount),
                rightTitle = strings.insightTimeSavedTitle,
                rightValue = InboxAnalyticsEngine.formatDurationSmart(
                    seconds = snapshot.totalTimeSavedSeconds,
                    showPlusPrefix = snapshot.totalTimeSavedSeconds >= 0.5
                ),
                rightSubtitle = String.format(strings.insightTimeSavedSub, snapshot.avoidedInterruptionsCount),
                isExpanded = isTopMetricsExpanded,
                onExpandChange = { isTopMetricsExpanded = it }
            )
        }

        // 模块二：中部多维构成环形图
        CollapsibleContainer(
            title = strings.insightSectionComposition,
            summaryLeftText = donutLeftSummary,
            summaryRightHighlight = donutRightHighlight,
            isExpanded = isDonutExpanded,
            onExpandChange = { isDonutExpanded = it }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                SegmentedPillRow(
                    options = visibleTabOptions,
                    selectedIndex = safeUiTabIndex,
                    onOptionSelected = {
                        selectedTabIndex = it
                        selectedSliceIndex = null
                    }
                )

                InsightDonutChart(
                    slices = currentSlices,
                    centerDefaultTitle = when {
                        activeDataDimension == 2 -> strings.insightCenterTitleTime
                        !isAiEngineEnabled -> strings.insightCenterTitleAggregated
                        else -> strings.insightCenterTitleCount
                    },
                    centerDefaultValue = when (activeDataDimension) {
                        2 -> totalHandlingFormatted
                        0 -> "${snapshot.urgencyDistribution.totalCount} $uCount"
                        else -> "${snapshot.totalEvaluatedCount} $uCount"
                    },
                    selectedSliceIndex = selectedSliceIndex,
                    onSliceSelected = { selectedSliceIndex = it },
                    emptyHintText = strings.insightEmptyHint,
                    chartSize = 185.dp
                )
            }
        }

        // 模块三：底部每日趋势柱状图
        CollapsibleContainer(
            title = strings.insightSectionDailyTrend,
            summaryLeftText = barLeftSummary,
            summaryRightHighlight = barRightHighlight,
            isExpanded = isBarExpanded,
            onExpandChange = { isBarExpanded = it }
        ) {
            InsightBarChart(
                bars = dailyBars,
                selectedBarIndex = selectedBarIndex,
                onBarSelected = { selectedBarIndex = it },
                averageValue = if (snapshot.activeDayAverageSeconds > 0.4) {
                    snapshot.activeDayAverageSeconds.toFloat()
                } else null,
                averageLabel = "${strings.insightBarAvgPrefix} $avgHandlingFormatted"
            )
        }

        Spacer(modifier = Modifier.height(96.dp))
    }
}
