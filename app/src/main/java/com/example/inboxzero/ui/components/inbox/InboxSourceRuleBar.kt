package com.example.inboxzero.ui.components.inbox

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiRed
import com.example.inboxzero.ui.theme.MorandiSlate

/**
 * 卡片展开态底部的联系人/群组常驻规则一键切换栏 (Inbox Source Rule Bar)
 *
 * 与上方的 [InboxFeedbackBar]（校准单条通知分值）上下对齐：
 * - 左侧按 `messageType` 自适应极简 4 字提示（该联系人 / 该群组 / 该来源）；
 * - 右侧提供 `[★ 白名单]` 与 `[🔕 静默]` 两个微胶囊，一键高亮或拉黑，再次点击即可取消。
 */
@Composable
fun InboxSourceRuleBar(
    messageType: Int,
    activeRuleAction: RuleActionType?,
    isHapticEnabled: Boolean,
    onToggleRuleAction: (RuleActionType) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val haptic = LocalHapticFeedback.current

    val promptText = when (messageType) {
        2 -> strings.sourceRuleLabelGroup
        3 -> strings.sourceRuleLabelChannel
        else -> strings.sourceRuleLabelContact
    }

    fun triggerTapHaptic() {
        if (isHapticEnabled) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = promptText,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )

        Spacer(modifier = Modifier.width(8.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SourceRuleCompactPill(
                text = strings.sourceRuleBtnWhitelist,
                isSelected = (activeRuleAction == RuleActionType.WHITELIST),
                accentColor = MorandiRed,
                onClick = {
                    triggerTapHaptic()
                    onToggleRuleAction(RuleActionType.WHITELIST)
                }
            )

            SourceRuleCompactPill(
                text = strings.sourceRuleBtnBlacklist,
                isSelected = (activeRuleAction == RuleActionType.BLACKLIST),
                accentColor = MorandiSlate,
                onClick = {
                    triggerTapHaptic()
                    onToggleRuleAction(RuleActionType.BLACKLIST)
                }
            )
        }
    }
}

@Composable
private fun SourceRuleCompactPill(
    text: String,
    isSelected: Boolean,
    accentColor: Color,
    onClick: () -> Unit
) {
    val bgColor = if (isSelected) {
        accentColor.copy(alpha = 0.20f)
    } else {
        MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
    }
    val borderColor = if (isSelected) {
        accentColor.copy(alpha = 0.72f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.24f)
    }
    val textColor = if (isSelected) {
        accentColor
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(CircleShape)
            .background(bgColor)
            .border(0.8.dp, borderColor, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.5.dp, vertical = 3.5.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.8.sp),
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color = textColor,
            maxLines = 1
        )
    }
}
