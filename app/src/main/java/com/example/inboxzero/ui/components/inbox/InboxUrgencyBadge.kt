package com.example.inboxzero.ui.components.inbox

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiAmber
import com.example.inboxzero.ui.theme.MorandiGreen
import com.example.inboxzero.ui.theme.MorandiRed
import com.example.inboxzero.ui.theme.MorandiTeal

/**
 * AI 紧急度角标 (支持 3D 清透高光未读态 vs 同色系磨砂雾面已读态)
 */
@Composable
fun InboxUrgencyBadge(
    isAnalyzing: Boolean,
    score: Int,
    modifier: Modifier = Modifier,
    isRead: Boolean = false,
    isDegradedFallback: Boolean = false
) {
    val strings = LocalAppStrings.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    Crossfade(
        targetState = isAnalyzing,
        animationSpec = tween(durationMillis = 300),
        label = "UrgencyBadgeCrossfade",
        modifier = modifier
    ) { analyzing ->
        if (analyzing) {
            val infiniteTransition = rememberInfiniteTransition(label = "AnalyzingPulse")
            val pulseAlpha by infiniteTransition.animateFloat(
                initialValue = 0.35f,
                targetValue = 0.95f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "PulseAlpha"
            )

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .alpha(pulseAlpha)
                    .clip(CircleShape)
                    .background(MorandiTeal.copy(alpha = 0.20f))
                    .border(1.dp, MorandiTeal.copy(alpha = 0.55f), CircleShape)
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = strings.badgeAnalyzingShort,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        } else {
            // 四级色彩对应：>=70 绯红，45..69 琥珀橙，20..44 鼠尾草绿，<20 浅冷灰
            val tierAccentColor = when {
                score >= 70 -> MorandiRed
                score >= 45 -> MorandiAmber
                score >= 20 -> MorandiGreen
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }

            val scoreLabel = if (isDegradedFallback) "~$score" else score.toString()

            if (isRead) {
                // 【已读态】：保留原重要度色相，呈现哑光磨砂胶囊 + 轻巧已读勾号
                val frostedBg = if (score < 20) {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.09f)
                } else {
                    tierAccentColor.copy(alpha = if (isDark) 0.22f else 0.24f)
                }
                val frostedBorder = if (score < 20) {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.18f)
                } else {
                    tierAccentColor.copy(alpha = 0.42f)
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(frostedBg)
                        .border(0.8.dp, frostedBorder, CircleShape)
                        .padding(horizontal = 7.5.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "✓ $scoreLabel",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = if (score >= 70) 11.sp else 10.sp
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                    )
                }
            } else {
                // 【未读态】：饱满实心色阶 + 顶部 3D 微高光描边
                val bgColor = when {
                    score < 20 -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f)
                    score >= 70 -> tierAccentColor.copy(alpha = 0.94f)
                    else -> tierAccentColor.copy(alpha = 0.88f)
                }

                val textColor = when {
                    score < 20 -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                    else -> Color.White
                }

                val rimBrush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (score < 20) 0.25f else 0.60f),
                        tierAccentColor.copy(alpha = 0.35f)
                    )
                )

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(bgColor)
                        .border(0.8.dp, rimBrush, CircleShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = scoreLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = if (score >= 70) 11.5.sp else 10.5.sp
                        ),
                        fontWeight = FontWeight.ExtraBold,
                        color = textColor
                    )
                }
            }
        }
    }
}
