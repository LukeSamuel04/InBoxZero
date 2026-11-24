package com.example.inboxzero.ui.components.settings.cloud

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.data.model.CloudAccountTier
import com.example.inboxzero.data.model.CloudApiProfile
import com.example.inboxzero.data.model.CloudProviderType
import com.example.inboxzero.ui.components.settings.resolveHealthVisuals
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiAmber
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiGreen
import com.example.inboxzero.ui.theme.MorandiRed

/**
 * 单张已保存线上云端 API 配置卡片 (Saved Cloud Profile Card)
 *
 * 职责：
 * - 清晰呈现服务商、模型名称、脱敏掩码密钥 (`AIza••••yjcA`) 与当前活性圆点；
 * - 点击卡片主体可立即设为当前激活的云端配置；右侧提供独立的编辑与移除入口。
 */
@Composable
fun SavedCloudProfileCard(
    profile: CloudApiProfile,
    isActive: Boolean,
    onSelectAsActive: () -> Unit,
    onEditClick: () -> Unit,
    onDeleteClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val surfaceColor = MaterialTheme.colorScheme.surface
    val cardBg = if (isActive) {
        lerp(surfaceColor, MorandiBlue, 0.06f)
    } else {
        surfaceColor
    }
    val borderColor = if (isActive) {
        MorandiBlue.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.14f)
    }

    val (healthDotColor, healthShortText, _) = resolveHealthVisuals(
        status = profile.healthStatus,
        latencyMs = profile.lastLatencyMs
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(cardBg)
            .border(
                width = if (isActive) 1.2.dp else 0.8.dp,
                color = borderColor,
                shape = RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onSelectAsActive)
            .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp)
    ) {
        // 1. 左侧服务商莫兰迪图标锚点
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MorandiBlue.copy(alpha = 0.13f))
        ) {
            Icon(
                imageVector = if (profile.provider == CloudProviderType.GEMINI) {
                    Icons.Outlined.AutoAwesome
                } else {
                    Icons.Outlined.CloudQueue
                },
                contentDescription = profile.provider.shortBrandName,
                tint = MorandiBlue,
                modifier = Modifier.size(19.dp)
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        // 2. 中部双行信息（服务商·模型 + 使用中徽章 / 脱敏密钥 + 活性圆点）
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = profile.displayTitle,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )

                if (isActive) {
                    Spacer(modifier = Modifier.width(7.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(MorandiGreen.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = strings.cloudBadgeInUse,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            fontWeight = FontWeight.Bold,
                            color = MorandiGreen
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Key: ${profile.maskedApiKey}",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.2.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    maxLines = 1
                )

                val tierTag = when (profile.accountTier) {
                    CloudAccountTier.PAID_COMMERCIAL -> strings.cloudTierBadgePaid to MorandiBlue
                    CloudAccountTier.FREE_RESTRICTED -> strings.cloudTierBadgeFree to MorandiAmber
                    CloudAccountTier.STANDARD_UNVERIFIED -> null
                }
                tierTag?.let { (tagText, tagColor) ->
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "· $tagText",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.8.sp),
                        fontWeight = FontWeight.SemiBold,
                        color = tagColor,
                        maxLines = 1
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(healthDotColor)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = healthShortText,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.80f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // 3. 右侧编辑与删除轻量操作图标
        Row(
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onEditClick,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Edit,
                    contentDescription = "Edit",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    modifier = Modifier.size(17.dp)
                )
            }

            IconButton(
                onClick = onDeleteClick,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "Delete",
                    tint = MorandiRed,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
