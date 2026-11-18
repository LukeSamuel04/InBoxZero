package com.example.inboxzero.ui.components.inbox

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiTeal

/**
 * 顶部“待 AI 处理新消息”紧凑折叠块 (Inbox Pending Process Box)
 *
 * 注意力保护机制 (Attention Protection)：
 * 1. 所有刚到达且尚未完成 AI 分析的新消息统一静默收纳于此，绝不以大号生肉卡片抢占首屏高优焦点；
 * 2. 左侧通过原地循环流动的莫兰迪胶囊进度条传达“后台正在分析处理”，右侧清晰提示剩余待处理条数（如 "5 messages to be processed"）；
 * 3. 用户可随时点击展开预览或提前归档，再次点击收起。
 */
@Composable
fun InboxPendingProcessBox(
    pendingMessageCount: Int,
    isExpanded: Boolean,
    onExpandChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val strings = LocalAppStrings.current
    val baseSurface = MaterialTheme.colorScheme.surface
    val shape = RoundedCornerShape(12.dp)

    val arrowRotation by animateFloatAsState(
        targetValue = if (isExpanded) 90f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "PendingArrowRotation"
    )

    val containerBg = MorandiTeal.copy(alpha = 0.10f).compositeOver(baseSurface)
    val borderColor = MorandiTeal.copy(alpha = 0.34f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(containerBg)
            .border(width = 1.dp, color = borderColor, shape = shape)
    ) {
        // 顶部单行紧凑热区：左侧原地跑动进度条 <---> 右侧 "X messages to be processed ▸"
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { onExpandChange(!isExpanded) }
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 左侧：原地循环穿梭的莫兰迪流光进度胶囊条
            IndeterminateRunningProgressBar(
                modifier = Modifier
                    .width(68.dp)
                    .height(6.dp)
            )

            Spacer(modifier = Modifier.width(12.dp))

            // 右侧：剩余待处理消息数量提示 + 展开指示箭头
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.formatPendingMessagesCount(pendingMessageCount),
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "▸",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier.rotate(arrowRotation)
                )
            }
        }

        // 展开态：平滑展示队列中的新消息卡片
        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically(
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
            ) + fadeIn(),
            exit = shrinkVertically(
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
            ) + fadeOut()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    thickness = 0.5.dp,
                    color = MorandiTeal.copy(alpha = 0.22f)
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    content()
                }
            }
        }
    }
}

/**
 * 原地循环跑动的胶囊进度条动画组件
 */
@Composable
private fun IndeterminateRunningProgressBar(
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "PendingRunningBar")

    // 滑块位置从 -0.45f 到 1.05f 连续循环穿梭，呈现流畅的“原地跑动推进”感
    val progressPhase by infiniteTransition.animateFloat(
        initialValue = -0.42f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1350, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "BarSlidePhase"
    )

    val trackGlowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.16f,
        targetValue = 0.28f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "TrackGlowAlpha"
    )

    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(MorandiTeal.copy(alpha = trackGlowAlpha))
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val barWidth = size.width * 0.44f
            val startX = size.width * progressPhase
            val clampedStart = startX.coerceAtLeast(0f)
            val clampedEnd = (startX + barWidth).coerceAtMost(size.width)
            val drawWidth = (clampedEnd - clampedStart).coerceAtLeast(0f)

            if (drawWidth > 0.5f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            MorandiTeal.copy(alpha = 0.65f),
                            MorandiBlue,
                            Color.White.copy(alpha = 0.75f).compositeOver(MorandiBlue)
                        ),
                        startX = startX,
                        endX = startX + barWidth
                    ),
                    topLeft = Offset(clampedStart, 0f),
                    size = Size(drawWidth, size.height),
                    cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
                )
            }
        }
    }
}
