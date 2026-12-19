package com.example.inboxzero.ui.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.ui.components.settings.SettingItemDivider
import com.example.inboxzero.ui.components.settings.SettingSwitchItem
import com.example.inboxzero.ui.theme.AppStrings
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiGreen
import com.example.inboxzero.ui.theme.MorandiPurple
import com.example.inboxzero.ui.theme.MorandiTeal

/**
 * 纯前端实验阶段预设映射器 (Frontend A/B/C Study Stage Preset Mapper)
 *
 * 架构边界：
 * - 后端（Repository / Service / Database / Exporter）仅认知三项正交能力布尔开关，零实验阶段枚举耦合；
 * - 前端 UI 层将受试者实验三阶段映射为对三项底层正交开关的原子预设组合：
 *   1. [STAGE_A] -> `(usageTracking=true,  messageListening=false, aiEnabled=false)`
 *   2. [STAGE_B] -> `(usageTracking=true,  messageListening=true,  aiEnabled=false)`
 *   3. [STAGE_C] -> `(usageTracking=true,  messageListening=true,  aiEnabled=true)`
 */
enum class StudyStagePreset(
    val usageTracking: Boolean,
    val messageListening: Boolean,
    val aiEnabled: Boolean
) {
    STAGE_A(usageTracking = true, messageListening = false, aiEnabled = false),
    STAGE_B(usageTracking = true, messageListening = true, aiEnabled = false),
    STAGE_C(usageTracking = true, messageListening = true, aiEnabled = true);

    fun resolveTitle(strings: AppStrings): String = when (this) {
        STAGE_A -> strings.stageTitleA
        STAGE_B -> strings.stageTitleB
        STAGE_C -> strings.stageTitleC
    }

    fun resolveSubtitle(strings: AppStrings): String = when (this) {
        STAGE_A -> strings.stageSubA
        STAGE_B -> strings.stageSubB
        STAGE_C -> strings.stageSubC
    }

    fun resolveBadge(strings: AppStrings): String = when (this) {
        STAGE_A -> strings.stageBadgeA
        STAGE_B -> strings.stageBadgeB
        STAGE_C -> strings.stageBadgeC
    }

    fun accentColor(): Color = when (this) {
        STAGE_A -> MorandiTeal
        STAGE_B -> MorandiBlue
        STAGE_C -> MorandiGreen
    }

    companion object {
        /**
         * 根据当前三项正交开关反查所处预设阶段；若属于开发者自定义自由组合（如 `(false, true, true)`），返回 `null`。
         */
        fun fromSwitches(
            usageTracking: Boolean,
            messageListening: Boolean,
            aiEnabled: Boolean
        ): StudyStagePreset? {
            val effectiveAi = messageListening && aiEnabled
            return entries.firstOrNull { preset ->
                preset.usageTracking == usageTracking &&
                    preset.messageListening == messageListening &&
                    preset.aiEnabled == effectiveAi
            }
        }
    }
}

/**
 * 设置页「实验阶段与功能模式」折叠面板内容：
 * - 普通受试者态 (`isDeveloperMode == false`)：仅暴露 A / B / C 三档清晰阶段卡片，物理锁定单开关以防误关操作记录；
 * - 开发者模式 (`isDeveloperMode == true`)：额外在下方展开 3 个独立正交底层开关，支持任意组合联调与日常自用。
 */
@Composable
fun StudyStagePresetPanel(
    isUsageTrackingEnabled: Boolean,
    isMessageListeningEnabled: Boolean,
    isAiEngineEnabled: Boolean,
    isDeveloperMode: Boolean,
    onSelectStagePreset: (StudyStagePreset) -> Unit,
    onRawUsageTrackingChange: (Boolean) -> Unit,
    onRawMessageListeningChange: (Boolean) -> Unit,
    onRawAiEngineChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val activePreset = StudyStagePreset.fromSwitches(
        usageTracking = isUsageTrackingEnabled,
        messageListening = isMessageListeningEnabled,
        aiEnabled = isAiEngineEnabled
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        StudyStagePreset.entries.forEach { preset ->
            val isSelected = (activePreset == preset)
            val accent = preset.accentColor()
            val containerBg = if (isSelected) {
                accent.copy(alpha = 0.11f)
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.045f)
            }
            val borderColor = if (isSelected) {
                accent.copy(alpha = 0.52f)
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.14f)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(containerBg)
                    .border(
                        width = if (isSelected) 1.2.dp else 0.8.dp,
                        color = borderColor,
                        shape = RoundedCornerShape(12.dp)
                    )
                    .clickable {
                        if (!isSelected) {
                            onSelectStagePreset(preset)
                        }
                    }
                    .padding(horizontal = 13.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = preset.resolveTitle(strings),
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp),
                        fontWeight = FontWeight.Bold,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
                        }
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = preset.resolveSubtitle(strings),
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.8.sp, lineHeight = 16.5.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                            alpha = if (isSelected) 0.88f else 0.75f
                        )
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .size(23.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.20f))
                            .border(1.dp, accent.copy(alpha = 0.58f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(14.5.dp)
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(21.dp)
                            .clip(CircleShape)
                            .border(
                                width = 1.2.dp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.30f),
                                shape = CircleShape
                            )
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = isDeveloperMode,
            enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
            exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
            ) {
                SettingItemDivider()
                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = strings.devRawSwitchesHeader,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.8.sp),
                    fontWeight = FontWeight.Bold,
                    color = MorandiPurple,
                    modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp)
                )

                SettingSwitchItem(
                    title = strings.switchUsageTrackingTitle,
                    subtitle = strings.switchUsageTrackingSub,
                    isChecked = isUsageTrackingEnabled,
                    onCheckedChange = onRawUsageTrackingChange
                )

                SettingItemDivider()

                SettingSwitchItem(
                    title = strings.switchMessageListeningTitle,
                    subtitle = strings.switchMessageListeningSub,
                    isChecked = isMessageListeningEnabled,
                    onCheckedChange = onRawMessageListeningChange
                )

                SettingItemDivider()

                SettingSwitchItem(
                    title = strings.switchAiAnalysisTitle,
                    subtitle = strings.switchAiAnalysisSub,
                    isChecked = isAiEngineEnabled,
                    onCheckedChange = onRawAiEngineChange,
                    enabled = isMessageListeningEnabled,
                    usePrimarySwitch = true,
                    thumbIcon = Icons.Filled.AutoAwesome
                )
            }
        }
    }
}
