package com.example.inboxzero.ui.components.shared.sliders

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * 通用多档位磁吸变色滑块组件 (Magnetic Stepped Tier Slider)
 *
 * 设计特性：
 * 1. 自动磁吸：支持“按住圆球连续滑动吸附”与“直接点击任意刻度秒跳”双操作；
 * 2. 动态变色：活跃进度条与圆球随当前吸附档位实时平滑切换对应莫兰迪色；
 * 3. 手势隔离：内部完全消费水平触摸事件，绝不向外层卡片的“左滑归档”手势泄漏。
 */
@Composable
fun MagneticTierSlider(
    labels: List<String>,
    tierColors: List<Color>,
    selectedIndex: Int,
    onStepChangedLive: (Int) -> Unit,
    onStepCommitted: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onTouchActiveChange: (Boolean) -> Unit = {}
) {
    val stepCount = labels.size.coerceAtLeast(2)
    val safeIndex = selectedIndex.coerceIn(0, stepCount - 1)
    val activeAccent = tierColors.getOrElse(safeIndex) { MaterialTheme.colorScheme.primary }

    val animatedFraction by animateFloatAsState(
        targetValue = safeIndex.toFloat() / (stepCount - 1).toFloat(),
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "MagneticThumbFraction"
    )

    val animatedColor by animateColorAsState(
        targetValue = activeAccent,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "MagneticTrackColor"
    )

    var widthPx by remember { mutableIntStateOf(1) }
    val currentOnStepLive by rememberUpdatedState(onStepChangedLive)
    val currentOnCommitted by rememberUpdatedState(onStepCommitted)
    val currentOnTouchActive by rememberUpdatedState(onTouchActiveChange)

    val inactiveTrackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f)
    val nodeDotInactiveColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    val surfaceColor = MaterialTheme.colorScheme.surface

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .onSizeChanged { widthPx = it.width.coerceAtLeast(1) }
                .pointerInput(stepCount) {
                    val horizontalInset = 14.dp.toPx()

                    fun xToStep(x: Float): Int {
                        val usableWidth = (widthPx - horizontalInset * 2f).coerceAtLeast(1f)
                        val normalized = ((x - horizontalInset) / usableWidth).coerceIn(0f, 1f)
                        return (normalized * (stepCount - 1)).roundToInt().coerceIn(0, stepCount - 1)
                    }

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        currentOnTouchActive(true)

                        var lastStep = xToStep(down.position.x)
                        currentOnStepLive(lastStep)

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val pointer = event.changes.firstOrNull { it.id == down.id }
                                    ?: event.changes.firstOrNull()
                                    ?: break

                                pointer.consume()
                                if (!pointer.pressed) {
                                    break
                                }

                                val nextStep = xToStep(pointer.position.x)
                                if (nextStep != lastStep) {
                                    lastStep = nextStep
                                    currentOnStepLive(nextStep)
                                }
                            }
                        } finally {
                            currentOnTouchActive(false)
                            currentOnCommitted(lastStep)
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxWidth().height(34.dp)) {
                val insetPx = 14.dp.toPx()
                val usableWidth = (size.width - insetPx * 2f).coerceAtLeast(1f)
                val centerY = size.height / 2f
                val trackHeight = 6.dp.toPx()
                val thumbX = insetPx + usableWidth * animatedFraction

                // 1. 底部全长背景轨道
                drawRoundRect(
                    color = inactiveTrackColor,
                    topLeft = Offset(insetPx, centerY - trackHeight / 2f),
                    size = Size(usableWidth, trackHeight),
                    cornerRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f)
                )

                // 2. 已激活进度轨道（随档位实时变色）
                val activeWidth = (thumbX - insetPx).coerceAtLeast(0f)
                if (activeWidth > 1f) {
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                animatedColor.copy(alpha = 0.65f),
                                animatedColor
                            ),
                            startX = insetPx,
                            endX = thumbX
                        ),
                        topLeft = Offset(insetPx, centerY - trackHeight / 2f),
                        size = Size(activeWidth, trackHeight),
                        cornerRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f)
                    )
                }

                // 3. 五个磁吸锚点小圆点
                for (i in 0 until stepCount) {
                    val nodeX = insetPx + usableWidth * (i.toFloat() / (stepCount - 1).toFloat())
                    val isPassed = i <= safeIndex
                    drawCircle(
                        color = if (isPassed) animatedColor else nodeDotInactiveColor,
                        radius = if (i == safeIndex) 4.dp.toPx() else 3.dp.toPx(),
                        center = Offset(nodeX, centerY)
                    )
                }

                // 4. 磁吸圆球外圈柔和光晕 + 实体高光圆球
                drawCircle(
                    color = animatedColor.copy(alpha = 0.24f),
                    radius = 12.5.dp.toPx(),
                    center = Offset(thumbX, centerY)
                )
                drawCircle(
                    color = surfaceColor,
                    radius = 8.5.dp.toPx(),
                    center = Offset(thumbX, centerY)
                )
                drawCircle(
                    color = animatedColor,
                    radius = 8.5.dp.toPx(),
                    center = Offset(thumbX, centerY),
                    style = Stroke(width = 3.dp.toPx())
                )
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        // 底部对齐的五档文字标签
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            labels.forEachIndexed { index, label ->
                val isSelected = (index == safeIndex)
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = if (isSelected) 11.sp else 10.2.sp
                    ),
                    fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Normal,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f)
                    },
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
