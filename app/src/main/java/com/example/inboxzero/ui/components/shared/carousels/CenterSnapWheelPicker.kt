package com.example.inboxzero.ui.components.shared.carousels

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 居中磁吸缩放胶囊拨盘单项数据模型
 */
data class WheelPickerOption(
    val id: String,
    val title: String,
    val icon: ImageVector,
    val accentColor: Color
)

/**
 * 全站公用实心莫兰迪居中缩放胶囊滚轮 (Solid-Accent Scaling Capsule Wheel Picker)
 *
 * 视觉与物理层次：
 * 1. 强烈体积缩放参照：左右候补项保留独立迷你胶囊实体轮廓并缩至 `0.72x`、顺着滚轮弧线微沉 `4.5dp`；滑入正中央时实时膨胀至 `1.00x` 并向上浮起；
 * 2. 强排他色彩反转：正中央激活胶囊点亮为温润饱满的实心莫兰迪色底 + 纯白图标粗体字 + 柔和悬浮阴影（与顶部 AI 开关质感呼应），未选中迷你胶囊保持素色浅灰底灰字；
 * 3. 惯性磁吸 + 点击直达 + 外层滑页隔离：支持惯性多格飞掠与点击两侧迷你胶囊居中，完全吸收边界剩余水平手势防止误切主页面。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CenterSnapWheelPicker(
    options: List<WheelPickerOption>,
    selectedIndex: Int,
    onOptionSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    edgeFadeColor: Color = Color.Transparent,
    isHapticEnabled: Boolean = true,
    pillWidth: Dp = 122.dp,
    pillHeight: Dp = 38.dp,
    itemSpacing: Dp = 4.dp
) {
    if (options.isEmpty()) return

    val safeSelectedIndex = selectedIndex.coerceIn(0, options.lastIndex)
    val coroutineScope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val currentSelectedIndex by rememberUpdatedState(safeSelectedIndex)
    val currentOnSelected by rememberUpdatedState(onOptionSelected)
    val currentHapticEnabled by rememberUpdatedState(isHapticEnabled)

    val optionIds = remember(options) { options.map { it.id } }
    val pagerState = key(optionIds) {
        rememberPagerState(
            initialPage = safeSelectedIndex,
            pageCount = { options.size }
        )
    }
    var tapScrollJob by remember(pagerState) { mutableStateOf<Job?>(null) }

    LaunchedEffect(pagerState, safeSelectedIndex) {
        if (tapScrollJob?.isActive != true &&
            !pagerState.isScrollInProgress &&
            pagerState.currentPage != safeSelectedIndex
        ) {
            pagerState.animateScrollToPage(safeSelectedIndex)
        }
    }

    var hasInitializedHaptic by remember(pagerState) { mutableStateOf(false) }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect {
                if (hasInitializedHaptic) {
                    if (currentHapticEnabled) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                } else {
                    hasInitializedHaptic = true
                }
            }
    }

    // 统一静止态结算：规避 PagerState.settledPage 漏发与闭包旧值冻结问题，只要滚轮静止必强制对齐外部状态
    LaunchedEffect(pagerState, options.size) {
        snapshotFlow { pagerState.isScrollInProgress to pagerState.currentPage }
            .collect { (scrolling, centerPage) ->
                if (!scrolling) {
                    val bounded = centerPage.coerceIn(0, options.lastIndex)
                    if (bounded != currentSelectedIndex) {
                        currentOnSelected(bounded)
                    }
                }
            }
    }

    // 吸收滚轮左右边界剩余水平手势，防止误触发外层 MainScaffold 横滑切页
    val horizontalLockNestedScroll = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset = Offset(x = available.x, y = 0f)

            override suspend fun onPostFling(
                consumed: Velocity,
                available: Velocity
            ): Velocity = Velocity(x = available.x, y = 0f)
        }
    }

    val centerOption = options.getOrElse(pagerState.currentPage.coerceIn(0, options.lastIndex)) {
        options.first()
    }
    val animatedCenterAccent by animateColorAsState(
        targetValue = lerp(centerOption.accentColor, Color.Black, 0.14f),
        animationSpec = tween(durationMillis = 200),
        label = "WheelDotAccent"
    )

    val inactiveSurfaceColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f)
    val inactiveBorderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.20f)
    val inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
    val activeContentColor = Color.White

    val flingBehavior = PagerDefaults.flingBehavior(
        state = pagerState,
        pagerSnapDistance = PagerSnapDistance.atMost(options.size),
        snapAnimationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        )
    )

    val arcDipMaxPx = with(density) { 4.5.dp.toPx() }
    val trackHeight = pillHeight + 10.dp

    Column(
        modifier = modifier
            .fillMaxWidth()
            .nestedScroll(horizontalLockNestedScroll),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        BoxWithConstraints(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
        ) {
            val sidePadding = ((maxWidth - pillWidth) / 2).coerceAtLeast(0.dp)

            HorizontalPager(
                state = pagerState,
                pageSize = PageSize.Fixed(pillWidth),
                contentPadding = PaddingValues(horizontal = sidePadding),
                pageSpacing = itemSpacing,
                flingBehavior = flingBehavior,
                beyondViewportPageCount = 3,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(trackHeight)
            ) { pageIndex ->
                val item = options[pageIndex]
                val rawOffset = (pagerState.currentPage - pageIndex) + pagerState.currentPageOffsetFraction
                val absDistance = abs(rawOffset).coerceIn(0f, 1.4f)
                val linearFocus = (1f - absDistance.coerceIn(0f, 1f))
                // Smoothstep 平滑插值，使靠近中心时饱满膨胀，退居两侧时干脆缩为迷你胶囊
                val easedFocus = linearFocus * linearFocus * (3f - 2f * linearFocus)

                val scale = 0.72f + 0.28f * easedFocus
                val itemAlpha = 0.62f + 0.38f * easedFocus
                val arcDipY = (1f - easedFocus) * arcDipMaxPx

                val richSolidAccent = lerp(item.accentColor, Color.Black, 0.14f)
                val pillBgColor = lerp(
                    start = inactiveSurfaceColor,
                    stop = richSolidAccent,
                    fraction = easedFocus
                )
                val pillBorderColor = lerp(
                    start = inactiveBorderColor,
                    stop = richSolidAccent,
                    fraction = easedFocus
                )
                val contentColor = lerp(
                    start = inactiveContentColor,
                    stop = activeContentColor,
                    fraction = easedFocus
                )
                val isCentered = easedFocus > 0.6f

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(pillWidth)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            alpha = itemAlpha
                            translationY = arcDipY
                        }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .width(pillWidth)
                            .height(pillHeight)
                            .then(
                                if (isCentered) {
                                    Modifier.shadow(
                                        elevation = 3.dp,
                                        shape = CircleShape,
                                        ambientColor = richSolidAccent.copy(alpha = 0.35f),
                                        spotColor = richSolidAccent.copy(alpha = 0.35f)
                                    )
                                } else {
                                    Modifier
                                }
                            )
                            .clip(CircleShape)
                            .background(pillBgColor)
                            .border(
                                width = 1.dp,
                                color = pillBorderColor,
                                shape = CircleShape
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {
                                    tapScrollJob?.cancel()
                                    tapScrollJob = coroutineScope.launch {
                                        pagerState.animateScrollToPage(
                                            page = pageIndex,
                                            animationSpec = spring(
                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                stiffness = Spring.StiffnessMediumLow
                                            )
                                        )
                                        val bounded = pageIndex.coerceIn(0, options.lastIndex)
                                        if (bounded != currentSelectedIndex) {
                                            currentOnSelected(bounded)
                                        }
                                    }
                                }
                            )
                            .padding(horizontal = 12.dp)
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.title,
                            tint = contentColor,
                            modifier = Modifier.size(15.5.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp),
                            fontWeight = if (isCentered) FontWeight.Bold else FontWeight.Medium,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // 左右边缘窄幅渐隐羽化，既保留两侧迷你小胶囊完整可辨识度，又柔化切边
            if (edgeFadeColor != Color.Transparent) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .width(14.dp)
                        .height(trackHeight)
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(edgeFadeColor, Color.Transparent)
                            )
                        )
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(14.dp)
                        .height(trackHeight)
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, edgeFadeColor)
                            )
                        )
                )
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        // 正中央实心胶囊下方 4dp 同色定位圆点
        Box(
            modifier = Modifier
                .size(4.dp)
                .clip(CircleShape)
                .background(animatedCenterAccent.copy(alpha = 0.85f))
        )
    }
}
