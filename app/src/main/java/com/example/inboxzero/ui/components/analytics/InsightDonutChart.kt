package com.example.inboxzero.ui.components.analytics

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 环形图单个扇区的数据契约
 */
data class DonutSliceData(
    val id: String,
    val label: String,
    val value: Float,
    val formattedValue: String,
    val color: Color
)

/**
 * InboxZero 莫兰迪交互式环形饼图 (Insight Donut Chart)
 *
 * 鲁棒性增强：
 * - 当总数值为 `0`（空库或尚未产生审阅时长）时，渲染柔和的整圈莫兰迪浅灰底环与友好空态说明，杜绝除以 0；
 * - 当存在非零数据时，仅对 `value > 0` 的活跃扇区分配圆弧与分隔间隙，0% 类别不在画布上留下伪窄线。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InsightDonutChart(
    slices: List<DonutSliceData>,
    centerDefaultTitle: String,
    centerDefaultValue: String,
    selectedSliceIndex: Int?,
    onSliceSelected: (Int?) -> Unit,
    emptyHintText: String? = null,
    modifier: Modifier = Modifier,
    chartSize: Dp = 200.dp,
    baseStrokeWidth: Dp = 26.dp
) {
    val rawTotal = remember(slices) { slices.sumOf { it.value.toDouble().coerceAtLeast(0.0) }.toFloat() }
    val hasPositiveData = rawTotal > 0.0001f
    val safeTotal = if (hasPositiveData) rawTotal else 1f
    val nonZeroCount = remember(slices) { slices.count { it.value > 0.0001f } }

    val sweepProgress = remember { Animatable(0f) }
    LaunchedEffect(slices, hasPositiveData) {
        sweepProgress.snapTo(0f)
        sweepProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 550, easing = FastOutSlowInEasing)
        )
    }

    val gapAngle = if (nonZeroCount > 1) 4f else 0f
    val sliceAngles = remember(slices, safeTotal, gapAngle, hasPositiveData) {
        if (!hasPositiveData) {
            slices.map { 0f to 0f }
        } else {
            var currentStart = -90f
            slices.map { slice ->
                if (slice.value <= 0.0001f) {
                    currentStart to 0f
                } else {
                    val rawSweep = (slice.value / safeTotal) * 360f
                    val actualSweep = (rawSweep - gapAngle).coerceAtLeast(1.5f)
                    val range = currentStart to actualSweep
                    currentStart += rawSweep
                    range
                }
            }
        }
    }

    val emptyTrackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.10f)

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // --- 1. 上半部分：圆环画布 + 中心镂空动态文字 ---
        Box(
            modifier = Modifier.size(chartSize + 24.dp),
            contentAlignment = Alignment.Center
        ) {
            val strokeWidths = slices.indices.map { index ->
                val isSelected = (selectedSliceIndex == index)
                animateDpAsState(
                    targetValue = if (isSelected) baseStrokeWidth + 7.dp else baseStrokeWidth,
                    animationSpec = tween(250),
                    label = "DonutStroke_$index"
                ).value
            }

            val alphas = slices.indices.map { index ->
                val isAlphaDimmed = (selectedSliceIndex != null && selectedSliceIndex != index)
                animateFloatAsState(
                    targetValue = if (isAlphaDimmed) 0.35f else 1f,
                    animationSpec = tween(250),
                    label = "DonutAlpha_$index"
                ).value
            }

            Canvas(
                modifier = Modifier
                    .size(chartSize)
                    .pointerInput(slices, selectedSliceIndex, hasPositiveData) {
                        detectTapGestures { tapOffset ->
                            if (!hasPositiveData) {
                                onSliceSelected(null)
                                return@detectTapGestures
                            }
                            val centerX = size.width / 2f
                            val centerY = size.height / 2f
                            val dx = tapOffset.x - centerX
                            val dy = tapOffset.y - centerY
                            val distance = hypot(dx, dy)

                            val minDim = min(size.width, size.height).toFloat()
                            val outerRadius = minDim / 2f + 16.dp.toPx()
                            val innerRadius = minDim / 2f - baseStrokeWidth.toPx() - 16.dp.toPx()

                            if (distance in innerRadius..outerRadius) {
                                var touchAngle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                                if (touchAngle < -90f) touchAngle += 360f

                                val hitIndex = sliceAngles.indexOfFirst { (start, sweep) ->
                                    sweep > 0f && touchAngle >= start && touchAngle <= (start + sweep + gapAngle)
                                }

                                if (hitIndex != -1) {
                                    onSliceSelected(if (selectedSliceIndex == hitIndex) null else hitIndex)
                                }
                            } else {
                                onSliceSelected(null)
                            }
                        }
                    }
            ) {
                val canvasSize = size.minDimension
                if (!hasPositiveData) {
                    val strokePx = baseStrokeWidth.toPx()
                    val diameter = canvasSize - strokePx
                    val offset = strokePx / 2f
                    drawArc(
                        color = emptyTrackColor,
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(offset, offset),
                        size = Size(diameter, diameter),
                        style = Stroke(width = strokePx, cap = StrokeCap.Butt)
                    )
                } else {
                    slices.forEachIndexed { index, slice ->
                        val (startAngle, sweepAngle) = sliceAngles[index]
                        if (sweepAngle > 0f) {
                            val currentStrokePx = strokeWidths[index].toPx()
                            val diameter = canvasSize - currentStrokePx
                            val topLeftOffset = currentStrokePx / 2f

                            drawArc(
                                color = slice.color.copy(alpha = alphas[index]),
                                startAngle = startAngle,
                                sweepAngle = sweepAngle * sweepProgress.value,
                                useCenter = false,
                                topLeft = Offset(topLeftOffset, topLeftOffset),
                                size = Size(diameter, diameter),
                                style = Stroke(width = currentStrokePx, cap = StrokeCap.Butt)
                            )
                        }
                    }
                }
            }

            val activeSlice = selectedSliceIndex?.let { slices.getOrNull(it) }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 36.dp)
            ) {
                Text(
                    text = activeSlice?.label ?: centerDefaultTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = activeSlice?.formattedValue ?: centerDefaultValue,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = activeSlice?.color ?: MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        if (!hasPositiveData && !emptyHintText.isNullOrBlank()) {
            Text(
                text = emptyHintText,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
        }

        // --- 2. 下半部分：自适应流式换行图例 ---
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            slices.forEachIndexed { index, slice ->
                val isSelected = (selectedSliceIndex == index)
                val percentage = if (hasPositiveData) {
                    ((slice.value / safeTotal) * 100f).roundToInt()
                } else {
                    0
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(
                            if (isSelected) slice.color.copy(alpha = 0.16f)
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.06f)
                        )
                        .border(
                            width = 1.dp,
                            color = if (isSelected) slice.color else Color.Transparent,
                            shape = CircleShape
                        )
                        .clickable(
                            enabled = hasPositiveData && slice.value > 0f,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                onSliceSelected(if (isSelected) null else index)
                            }
                        )
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(slice.color)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "${slice.label} $percentage%",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
