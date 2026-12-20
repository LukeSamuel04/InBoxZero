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
import com.example.inboxzero.ui.theme.MorandiGold
import com.example.inboxzero.ui.theme.MorandiGoldDeep
import com.example.inboxzero.ui.theme.MorandiGoldHighlight
import com.example.inboxzero.ui.theme.MorandiGreen
import com.example.inboxzero.ui.theme.MorandiOat
import com.example.inboxzero.ui.theme.MorandiOatDark
import com.example.inboxzero.ui.theme.MorandiRed
import com.example.inboxzero.ui.theme.MorandiSlateDark
import com.example.inboxzero.ui.theme.MorandiSlateMuted
import com.example.inboxzero.ui.theme.MorandiTeal
import java.util.Locale

/**
 * 将强时效剩余秒数格式化为 `M:SS`（例如 `2:59` → `0:01`）
 */
internal fun formatInstantCountdownMmSs(remainingSeconds: Int): String {
    val safeSeconds = remainingSeconds.coerceAtLeast(1)
    val minutes = safeSeconds / 60
    val seconds = safeSeconds % 60
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}

/**
 * AI 紧急度与强时效倒计时角标
 * - 常规卡片：支持 3D 清透高光未读态 vs 同色系磨砂雾面已读态；
 * - 强时效金色卡片：动态展示 `⏳ 2:59` → `⏳ 0:01` 倒计时（已读态展示磨砂金 `✓ 2:59`），过期降级后展示 `已过期`。
 */
@Composable
fun InboxUrgencyBadge(
    isAnalyzing: Boolean,
    score: Int,
    modifier: Modifier = Modifier,
    isRead: Boolean = false,
    isDegradedFallback: Boolean = false,
    showPrivacyWarning: Boolean = false,
    isInstantActive: Boolean = false,
    isInstantExpired: Boolean = false,
    isStaticInstantGold: Boolean = false,
    remainingSeconds: Int? = null
) {
    val strings = LocalAppStrings.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    if (isStaticInstantGold) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .clip(CircleShape)
                .background(MorandiGold.copy(alpha = if (isDark) 0.24f else 0.28f))
                .border(0.9.dp, MorandiGoldDeep.copy(alpha = 0.50f), CircleShape)
                .padding(horizontal = 8.dp, vertical = 2.dp)
        ) {
            Text(
                text = if (isRead) "✓ 100" else "100",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.80f)
            )
        }
        return
    }

    if (isInstantActive && remainingSeconds != null) {
        val formattedCountdown = formatInstantCountdownMmSs(remainingSeconds)
        if (isRead) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = modifier
                    .clip(CircleShape)
                    .background(MorandiGold.copy(alpha = if (isDark) 0.24f else 0.28f))
                    .border(0.9.dp, MorandiGoldDeep.copy(alpha = 0.48f), CircleShape)
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "✓ $formattedCountdown",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 11.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.76f)
                )
            }
        } else {
            val goldRim = Brush.verticalGradient(
                colors = listOf(
                    MorandiGoldHighlight.copy(alpha = 0.90f),
                    MorandiGold.copy(alpha = 0.55f)
                )
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = modifier
                    .clip(CircleShape)
                    .background(MorandiGoldDeep)
                    .border(0.9.dp, goldRim, CircleShape)
                    .padding(horizontal = 8.5.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "⏳ $formattedCountdown",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 11.2.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White
                )
            }
        }
        return
    }

    if (isInstantExpired) {
        val expiredBorderColor = (if (isDark) MorandiOat else MorandiOatDark).copy(alpha = 0.34f)
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .clip(CircleShape)
                .background(MorandiOat.copy(alpha = if (isDark) 0.22f else 0.24f))
                .border(0.75.dp, expiredBorderColor, CircleShape)
                .padding(horizontal = 7.5.dp, vertical = 2.dp)
        ) {
            Text(
                text = strings.badgeInstantExpired,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                fontWeight = FontWeight.SemiBold,
                color = if (isDark) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f) else MorandiOatDark
            )
        }
        return
    }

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
            val tierAccentColor = when {
                score >= 70 -> MorandiRed
                score >= 45 -> MorandiAmber
                score >= 20 -> MorandiGreen
                else -> MorandiSlateMuted
            }

            val scoreLabel = when {
                showPrivacyWarning -> "⚠️"
                isDegradedFallback -> "~$score"
                else -> score.toString()
            }

            if (isRead) {
                val frostedBg = if (score < 20) {
                    MorandiSlateMuted.copy(alpha = 0.14f)
                } else {
                    tierAccentColor.copy(alpha = if (isDark) 0.22f else 0.24f)
                }
                val frostedBorder = if (score < 20) {
                    MorandiSlateMuted.copy(alpha = 0.30f)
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
                val bgColor = when {
                    score < 20 -> MorandiSlateMuted.copy(alpha = if (isDark) 0.22f else 0.25f)
                    score >= 70 -> tierAccentColor.copy(alpha = 0.94f)
                    else -> tierAccentColor.copy(alpha = 0.88f)
                }

                val textColor = when {
                    score < 20 -> if (isDark) {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.80f)
                    } else {
                        MorandiSlateDark
                    }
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
