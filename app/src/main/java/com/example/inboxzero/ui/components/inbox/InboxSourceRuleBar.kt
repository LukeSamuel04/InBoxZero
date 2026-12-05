package com.example.inboxzero.ui.components.inbox

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
 * 卡片展开态底部的常驻规则一键切换栏 (Inbox Source Rule Bar)
 *
 * 双粒度人机工效设计：
 * - 单聊 / 群聊 (`messageType == 1 / 2`)：保持极简 `[★ 白名单]` 与 `[🔕 静默]`；
 * - 单向通知 (`messageType == 3`)：
 *   - 区分「推送通知轨 (`🔕 静默推送`)」与「服务履约轨 (`🔕 静默此项`)」，仅静默该单向会话本身，绝不误伤同软件的真账单/真打车；
 *   - 对非核心通讯软件额外提供 `[🚫 静默应用]`，供用户一键静音整款软件的所有通知。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InboxSourceRuleBar(
    messageType: Int,
    activeRuleAction: RuleActionType?,
    isHapticEnabled: Boolean,
    onToggleRuleAction: (RuleActionType) -> Unit,
    modifier: Modifier = Modifier,
    isFeedPushTrack: Boolean = false,
    showMuteEntireAppOption: Boolean = false,
    isAppPackageMuted: Boolean = false,
    onToggleMuteApp: (() -> Unit)? = null
) {
    val strings = LocalAppStrings.current
    val haptic = LocalHapticFeedback.current

    val promptText = when {
        messageType == 2 -> strings.sourceRuleLabelGroup
        messageType == 3 && isFeedPushTrack -> strings.sourceRuleLabelPushTrack
        messageType == 3 -> strings.sourceRuleLabelChannel
        else -> strings.sourceRuleLabelContact
    }

    val muteSessionBtnText = when {
        messageType == 3 && isFeedPushTrack -> strings.sourceRuleBtnMutePush
        messageType == 3 -> strings.sourceRuleBtnMuteChannelItem
        else -> strings.sourceRuleBtnBlacklist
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
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.width(6.dp))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.weight(1f)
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
                text = muteSessionBtnText,
                isSelected = (activeRuleAction == RuleActionType.BLACKLIST),
                accentColor = MorandiSlate,
                onClick = {
                    triggerTapHaptic()
                    onToggleRuleAction(RuleActionType.BLACKLIST)
                }
            )

            if (messageType == 3 && showMuteEntireAppOption && onToggleMuteApp != null) {
                SourceRuleCompactPill(
                    text = strings.sourceRuleBtnMuteApp,
                    isSelected = isAppPackageMuted,
                    accentColor = MorandiSlate,
                    onClick = {
                        triggerTapHaptic()
                        onToggleMuteApp()
                    }
                )
            }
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
            .padding(horizontal = 8.8.dp, vertical = 3.5.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.6.sp),
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color = textColor,
            maxLines = 1
        )
    }
}
