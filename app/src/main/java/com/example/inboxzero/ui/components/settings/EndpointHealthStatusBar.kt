package com.example.inboxzero.ui.components.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.data.model.CloudAccountTier
import com.example.inboxzero.data.model.EndpointHealthStatus
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiAmber
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiGreen
import com.example.inboxzero.ui.theme.MorandiRed

/**
 * 算力端点活性状态灯横栏组件 (Endpoint Health Status Bar)
 *
 * 供设置主页线上 API 面板与二级管理控制台复用，以统一的莫兰迪呼吸圆点与延迟文本呈现服务存活状态。
 */
@Composable
fun EndpointHealthStatusBar(
    status: EndpointHealthStatus,
    latencyMs: Long?,
    accountTier: CloudAccountTier = CloudAccountTier.STANDARD_UNVERIFIED,
    onRecheckClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val isChecking = (status == EndpointHealthStatus.CHECKING)

    val (dotColor, labelText, textColor) = resolveHealthVisuals(
        status = status,
        latencyMs = latencyMs
    )
    val tierBadge = when (accountTier) {
        CloudAccountTier.PAID_COMMERCIAL -> strings.cloudTierBadgePaid to MorandiBlue
        CloudAccountTier.FREE_RESTRICTED -> strings.cloudTierBadgeFree to MorandiAmber
        CloudAccountTier.STANDARD_UNVERIFIED -> null
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(dotColor.copy(alpha = 0.18f))
            ) {
                Box(
                    modifier = Modifier
                        .size(6.5.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }

            Spacer(modifier = Modifier.width(7.dp))

            Text(
                text = labelText,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.4.sp),
                fontWeight = FontWeight.Medium,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )

            if (tierBadge != null && !isChecking) {
                val (badgeLabel, badgeColor) = tierBadge
                Spacer(modifier = Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(badgeColor.copy(alpha = 0.15f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        fontWeight = FontWeight.Bold,
                        color = badgeColor,
                        maxLines = 1
                    )
                }
            }
        }

        if (onRecheckClick != null) {
            Spacer(modifier = Modifier.width(8.dp))
            SettingMiniChip(
                text = if (isChecking) strings.aiBtnRefreshingModels else strings.aiBtnCheckHealth,
                accentColor = MorandiBlue,
                enabled = !isChecking,
                onClick = onRecheckClick
            )
        }
    }
}

@Composable
internal fun resolveHealthVisuals(
    status: EndpointHealthStatus,
    latencyMs: Long?
): Triple<Color, String, Color> {
    val strings = LocalAppStrings.current
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)

    return when (status) {
        EndpointHealthStatus.ONLINE -> {
            val label = if (latencyMs != null) {
                String.format(strings.aiHealthStatusOnline, latencyMs)
            } else {
                strings.aiHealthStatusOnlineNoLatency
            }
            Triple(MorandiGreen, label, MorandiGreen)
        }
        EndpointHealthStatus.CHECKING -> {
            Triple(MorandiBlue, strings.aiHealthStatusChecking, MaterialTheme.colorScheme.primary)
        }
        EndpointHealthStatus.RATE_LIMITED -> {
            Triple(MorandiAmber, strings.aiHealthStatusRateLimited, MorandiAmber)
        }
        EndpointHealthStatus.INSUFFICIENT_BALANCE -> {
            Triple(MorandiRed, strings.aiHealthStatusInsufficientBalance, MorandiRed)
        }
        EndpointHealthStatus.MODEL_UNAVAILABLE -> {
            Triple(MorandiRed, strings.aiHealthStatusModelUnavailable, MorandiRed)
        }
        EndpointHealthStatus.OFFLINE -> {
            Triple(MorandiRed, strings.aiHealthStatusOffline, MorandiRed)
        }
        EndpointHealthStatus.IDLE -> {
            Triple(mutedColor, strings.aiHealthStatusIdle, mutedColor)
        }
    }
}

/**
 * 设置页通用小巧胶囊动作按钮
 */
@Composable
fun SettingMiniChip(
    text: String,
    accentColor: Color,
    filled: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (filled) {
        accentColor.copy(alpha = 0.16f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val border = accentColor.copy(alpha = if (filled) 0.55f else 0.38f)

    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.50f)
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(width = 0.8.dp, color = border, shape = RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
