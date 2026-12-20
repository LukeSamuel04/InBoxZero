package com.example.inboxzero.ui.components.analytics

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.core.analytics.AppUsageRankItem
import com.example.inboxzero.core.analytics.InboxAnalyticsEngine
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiBlueDark
import com.example.inboxzero.ui.theme.MorandiYellow
import com.example.inboxzero.ui.theme.MorandiYellowDark

/**
 * 统一的双源应用耗时总览与明细排行榜组件
 *
 * - 顶栏：紧凑 `[ 今日 | 本阶段累计 ]` 范围切换胶囊（统管总和与下方排行）；
 * - 总和选择区：
 *   - 双开态（阶段 B / C）：莫兰迪蓝「外部应用」与莫兰迪暖黄「看板处理」并排双色大胶囊，点哪个即切换对应来源的排行与色系；
 *   - 单开态（阶段 A 仅外部 / 仅看板）：通栏单色总和横幅；
 * - 明细区：Top 5 水平比例进度条排行（可展开全部），统一采用当前选中来源的蓝/黄色系，避免多色杂乱。
 */
@Composable
fun InsightAppUsageRankList(
    items: List<AppUsageRankItem>,
    scopeOptions: List<String>,
    selectedScopeIndex: Int,
    onScopeSelected: (Int) -> Unit,
    showDualSourceSelector: Boolean,
    selectedSourceIndex: Int, // 0 = 外部应用 (Blue), 1 = 看板处理 (Yellow)
    onSourceSelected: (Int) -> Unit,
    externalLabel: String,
    externalTotalText: String,
    externalSubText: String,
    boardLabel: String,
    boardTotalText: String,
    boardSubText: String,
    showInboxLinkage: Boolean,
    isExpandedAll: Boolean,
    onToggleExpandAll: () -> Unit,
    emptyHintText: String,
    modifier: Modifier = Modifier,
    defaultVisibleCount: Int = 5
) {
    val strings = LocalAppStrings.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    val isBoardSelected = (selectedSourceIndex == 1)
    val barAccent = if (isBoardSelected) MorandiYellow else MorandiBlue
    val textAccent = if (isBoardSelected) {
        if (isDark) MorandiYellow else MorandiYellowDark
    } else {
        if (isDark) MorandiBlue else MorandiBlueDark
    }

    val maxSeconds = remember(items) {
        (items.maxOfOrNull { it.foregroundSeconds } ?: 1.0).coerceAtLeast(1.0)
    }
    val displayedItems = remember(items, isExpandedAll, defaultVisibleCount) {
        if (isExpandedAll || items.size <= defaultVisibleCount) {
            items
        } else {
            items.take(defaultVisibleCount)
        }
    }
    val remainingCount = (items.size - defaultVisibleCount).coerceAtLeast(0)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            ),
        verticalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        // 1. 紧凑时间范围切换胶囊（今日 / 本阶段累计）
        SegmentedPillRow(
            options = scopeOptions,
            selectedIndex = selectedScopeIndex,
            onOptionSelected = onScopeSelected
        )

        // 2. 双色总和选择卡（蓝=外部应用，黄=看板处理）或单源通栏总和横幅
        if (showDualSourceSelector) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                SourceTotalSelectorCard(
                    label = externalLabel,
                    totalText = externalTotalText,
                    subText = externalSubText,
                    dotColor = MorandiBlue,
                    fillColor = MorandiBlue,
                    borderColor = MorandiBlue,
                    valueColor = if (isDark) MorandiBlue else MorandiBlueDark,
                    isSelected = (selectedSourceIndex == 0),
                    isDark = isDark,
                    onClick = { onSourceSelected(0) },
                    modifier = Modifier.weight(1f)
                )

                SourceTotalSelectorCard(
                    label = boardLabel,
                    totalText = boardTotalText,
                    subText = boardSubText,
                    dotColor = if (isDark) MorandiYellow else MorandiYellowDark,
                    fillColor = MorandiYellow,
                    borderColor = if (isDark) MorandiYellow else MorandiYellowDark,
                    valueColor = if (isDark) MorandiYellow else MorandiYellowDark,
                    isSelected = (selectedSourceIndex == 1),
                    isDark = isDark,
                    onClick = { onSourceSelected(1) },
                    modifier = Modifier.weight(1f)
                )
            }
        } else {
            val singleLabel = if (isBoardSelected) boardLabel else externalLabel
            val singleTotal = if (isBoardSelected) boardTotalText else externalTotalText
            val singleSub = if (isBoardSelected) boardSubText else externalSubText
            val singleFill = if (isBoardSelected) MorandiYellow else MorandiBlue
            val singleBorder = if (isBoardSelected) {
                if (isDark) MorandiYellow else MorandiYellowDark
            } else {
                MorandiBlue
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .background(singleFill.copy(alpha = if (isDark) 0.16f else 0.13f))
                    .border(1.dp, singleBorder.copy(alpha = 0.45f), RoundedCornerShape(11.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(7.5.dp)
                                .clip(CircleShape)
                                .background(singleBorder)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = singleLabel,
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
                        )
                    }
                    Text(
                        text = singleSub,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.8.sp,
                            fontFeatureSettings = "tnum"
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Text(
                    text = singleTotal,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = textAccent,
                    maxLines = 1
                )
            }
        }

        // 3. 水平比例进度条明细排行
        if (items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 20.dp, horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = emptyHintText,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.3.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    textAlign = TextAlign.Center
                )
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                displayedItems.forEachIndexed { index, item ->
                    AppUsageRankRow(
                        item = item,
                        rankIndex = index,
                        maxSeconds = maxSeconds,
                        barAccentColor = barAccent,
                        dotAccentColor = if (isBoardSelected) {
                            if (isDark) MorandiYellow else MorandiYellowDark
                        } else {
                            MorandiBlue
                        },
                        showInboxLinkage = showInboxLinkage
                    )
                }
            }

            if (remainingCount > 0) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.08f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onToggleExpandAll
                        )
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isExpandedAll) {
                            strings.insightAppRankCollapse
                        } else {
                            String.format(strings.insightAppRankExpandMore, remainingCount)
                        },
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                        fontWeight = FontWeight.SemiBold,
                        color = textAccent
                    )
                }
            }
        }
    }
}

@Composable
private fun SourceTotalSelectorCard(
    label: String,
    totalText: String,
    subText: String,
    dotColor: Color,
    fillColor: Color,
    borderColor: Color,
    valueColor: Color,
    isSelected: Boolean,
    isDark: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor by animateColorAsState(
        targetValue = if (isSelected) {
            fillColor.copy(alpha = if (isDark) 0.19f else 0.16f)
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.05f)
        },
        animationSpec = tween(220),
        label = "SourceCardBg"
    )
    val strokeColor by animateColorAsState(
        targetValue = if (isSelected) {
            borderColor.copy(alpha = 0.68f)
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.14f)
        },
        animationSpec = tween(220),
        label = "SourceCardBorder"
    )
    val effectiveValueColor by animateColorAsState(
        targetValue = if (isSelected) {
            valueColor
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
        },
        animationSpec = tween(220),
        label = "SourceCardVal"
    )

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .background(bgColor)
            .border(
                width = if (isSelected) 1.3.dp else 0.8.dp,
                color = strokeColor,
                shape = RoundedCornerShape(11.dp)
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 11.dp, vertical = 9.5.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) dotColor else dotColor.copy(alpha = 0.50f))
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.8.sp),
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.90f)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Text(
            text = totalText,
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = 19.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFeatureSettings = "tnum"
            ),
            color = effectiveValueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Text(
            text = subText,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.6.sp,
                fontFeatureSettings = "tnum"
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AppUsageRankRow(
    item: AppUsageRankItem,
    rankIndex: Int,
    maxSeconds: Double,
    barAccentColor: Color,
    dotAccentColor: Color,
    showInboxLinkage: Boolean
) {
    val strings = LocalAppStrings.current
    val trackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.09f)
    val targetRatio = (item.foregroundSeconds / maxSeconds).toFloat().coerceIn(0.03f, 1.0f)
    val animatedRatio by animateFloatAsState(
        targetValue = targetRatio,
        animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
        label = "AppRankBar_$rankIndex"
    )
    val animatedBarColor by animateColorAsState(
        targetValue = barAccentColor.copy(alpha = 0.88f),
        animationSpec = tween(250),
        label = "AppRankColor_$rankIndex"
    )

    val durationText = InboxAnalyticsEngine.formatDurationSmart(item.foregroundSeconds)
    val percentText = InboxAnalyticsEngine.formatPercentSmart(item.sharePercent)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.5.dp)
                        .clip(CircleShape)
                        .background(dotAccentColor)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = item.appDisplayName,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.4.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Text(
                text = "$durationText · $percentText",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.1.sp,
                    fontFeatureSettings = "tnum"
                ),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                maxLines = 1
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(trackColor)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animatedRatio)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(animatedBarColor)
            )
        }

        if (showInboxLinkage && (item.notificationCount > 0 || item.inboxJumpCount > 0)) {
            Text(
                text = String.format(
                    strings.insightAppRankLinkageSub,
                    item.notificationCount,
                    item.inboxJumpCount
                ),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.8.sp,
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.70f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 15.5.dp)
            )
        }
    }
}
