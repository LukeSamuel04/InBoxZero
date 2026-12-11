package com.example.inboxzero.ui.components.inbox

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.core.notificationlistening.parser.implementations.EmailParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.SmsParser
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiBlueDark
import com.example.inboxzero.ui.theme.MorandiRed
import com.example.inboxzero.ui.theme.MorandiSlate

/**
 * 卡片展开态第 2 层规则栏的精细语义原型（精准宾语映射，彻底消除指代歧义）
 */
enum class SourceRuleCardArchetype {
    THIRD_PARTY_APP_PUSH,
    PROTECTED_APP_PUSH,
    SMS_PROMO_BRAND,
    DIRECT_CONTACT,
    GROUP_CHAT,
    THIRD_PARTY_DIRECT_CHAT,
    THIRD_PARTY_GROUP_CHAT,
    EMAIL_SENDER,
    COMM_CHANNEL,
    SERVICE_SUB_COLUMN,
    SERVICE_APP_MAIN;

    val showsSessionLevelMuteButton: Boolean
        get() = this != SERVICE_APP_MAIN

    val showsEntireAppMuteButton: Boolean
        get() = when (this) {
            THIRD_PARTY_APP_PUSH,
            SERVICE_SUB_COLUMN,
            SERVICE_APP_MAIN,
            THIRD_PARTY_DIRECT_CHAT,
            THIRD_PARTY_GROUP_CHAT -> true
            PROTECTED_APP_PUSH,
            SMS_PROMO_BRAND,
            DIRECT_CONTACT,
            GROUP_CHAT,
            EMAIL_SENDER,
            COMM_CHANNEL -> false
        }

    val isFromPushCard: Boolean
        get() = this == THIRD_PARTY_APP_PUSH || this == PROTECTED_APP_PUSH
}

/**
 * 纯函数解析任意会话卡片对应的规则栏语义原型（支持纯 JVM 单元测试覆盖全部分支）
 */
fun resolveSourceRuleCardArchetype(session: InboxSession): SourceRuleCardArchetype {
    val isProtectedComm = FeedAndServiceParser.isProtectedCommunicationPackage(session.packageName)
    if (session.messageType == 2) {
        return if (isProtectedComm) {
            SourceRuleCardArchetype.GROUP_CHAT
        } else {
            SourceRuleCardArchetype.THIRD_PARTY_GROUP_CHAT
        }
    }
    if (session.messageType != 3) {
        return if (isProtectedComm) {
            SourceRuleCardArchetype.DIRECT_CONTACT
        } else {
            SourceRuleCardArchetype.THIRD_PARTY_DIRECT_CHAT
        }
    }
    if (EmailParser.isEmailPackage(session.packageName) ||
        session.senderId?.startsWith("MAIL_") == true
    ) {
        return SourceRuleCardArchetype.EMAIL_SENDER
    }
    if (SmsParser.isSmsPromoPushTrack(session.senderId)) {
        return SourceRuleCardArchetype.SMS_PROMO_BRAND
    }
    if (FeedAndServiceParser.isFeedPushTrack(session.senderId)) {
        return if (isProtectedComm) {
            SourceRuleCardArchetype.PROTECTED_APP_PUSH
        } else {
            SourceRuleCardArchetype.THIRD_PARTY_APP_PUSH
        }
    }
    if (isProtectedComm) {
        return SourceRuleCardArchetype.COMM_CHANNEL
    }
    return if (hasDistinctServiceSubColumn(session.senderName, session.appDisplayName)) {
        SourceRuleCardArchetype.SERVICE_SUB_COLUMN
    } else {
        SourceRuleCardArchetype.SERVICE_APP_MAIN
    }
}

internal fun hasDistinctServiceSubColumn(senderName: String, appDisplayName: String): Boolean {
    val cleanSender = senderName.trim()
    if (!cleanSender.contains(" · ")) return false
    val subColumn = cleanSender.substringAfter(" · ", missingDelimiterValue = "").trim()
    if (subColumn.isEmpty()) return false
    return !subColumn.equals(appDisplayName.trim(), ignoreCase = true)
}

/**
 * 卡片展开态第 2 层：无边框微透磨砂来源规则胶囊组（Borderless Frosted Tonal Pills）
 *
 * - 彻底替换系统彩色 Emoji 为单色细线条矢量图标（StarBorder/Star、NotificationsOff、Block）；
 * - 采用半透明微雾底（`onSurface` 6%）融入莫兰迪卡片底色，消除白底黑框违和感；
 * - 动词明确化：`加入白名单` <-> `已在白名单`，全中文对称 5 字词条在常规字号下单行等分整齐排布。
 */
@Composable
fun InboxSourceRuleBar(
    archetype: SourceRuleCardArchetype,
    activeRuleAction: RuleActionType?,
    isHapticEnabled: Boolean,
    onToggleRuleAction: (RuleActionType) -> Unit,
    modifier: Modifier = Modifier,
    isAppPackageMuted: Boolean = false,
    onToggleMuteApp: (() -> Unit)? = null
) {
    val strings = LocalAppStrings.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val isDarkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val whitelistAccent = if (isDarkSurface) MorandiRed else Color(0xFFB55D5D)
    val muteAccent = if (isDarkSurface) MorandiSlate else MorandiBlueDark

    val isWhitelisted = (activeRuleAction == RuleActionType.WHITELIST)
    val isSessionMuted = (activeRuleAction == RuleActionType.BLACKLIST)
    val whitelistLabel = if (isWhitelisted) {
        strings.sourceRuleBtnWhitelisted
    } else {
        strings.sourceRuleBtnWhitelist
    }
    val whitelistIcon = if (isWhitelisted) Icons.Rounded.Star else Icons.Rounded.StarBorder

    val muteSessionBtnText = when (archetype) {
        SourceRuleCardArchetype.DIRECT_CONTACT,
        SourceRuleCardArchetype.THIRD_PARTY_DIRECT_CHAT -> strings.sourceRuleBtnMuteContact
        SourceRuleCardArchetype.GROUP_CHAT,
        SourceRuleCardArchetype.THIRD_PARTY_GROUP_CHAT -> strings.sourceRuleBtnMuteGroup
        SourceRuleCardArchetype.EMAIL_SENDER -> strings.sourceRuleBtnMuteEmailSender
        SourceRuleCardArchetype.SMS_PROMO_BRAND -> strings.sourceRuleBtnMuteSmsBrand
        SourceRuleCardArchetype.THIRD_PARTY_APP_PUSH,
        SourceRuleCardArchetype.PROTECTED_APP_PUSH -> strings.sourceRuleBtnMuteAppPush
        SourceRuleCardArchetype.COMM_CHANNEL -> strings.sourceRuleBtnMuteChannel
        SourceRuleCardArchetype.SERVICE_SUB_COLUMN -> strings.sourceRuleBtnMuteServiceColumn
        SourceRuleCardArchetype.SERVICE_APP_MAIN -> ""
    }

    fun triggerTapHaptic() {
        if (isHapticEnabled) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    val hasSessionMute = archetype.showsSessionLevelMuteButton
    val hasAppMute = archetype.showsEntireAppMuteButton && onToggleMuteApp != null
    val isThreeButtonRow = hasSessionMute && hasAppMute

    val isAppMutedEffective = if (archetype == SourceRuleCardArchetype.SERVICE_APP_MAIN) {
        isAppPackageMuted || isSessionMuted
    } else {
        isAppPackageMuted
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val totalChars = whitelistLabel.length +
            muteSessionBtnText.length +
            strings.sourceRuleBtnMuteApp.length
        val effectiveScaledWidth = maxWidth / density.fontScale.coerceAtLeast(1f)
        val stackThreeButtonsForLargeScale = isThreeButtonRow &&
            (effectiveScaledWidth < 236.dp || totalChars > 34)

        if (!isThreeButtonRow) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SourceRuleTonalPill(
                    icon = whitelistIcon,
                    text = whitelistLabel,
                    isSelected = isWhitelisted,
                    accentColor = whitelistAccent,
                    isDarkSurface = isDarkSurface,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        triggerTapHaptic()
                        onToggleRuleAction(RuleActionType.WHITELIST)
                    }
                )

                if (hasSessionMute) {
                    SourceRuleTonalPill(
                        icon = Icons.Outlined.NotificationsOff,
                        text = muteSessionBtnText,
                        isSelected = isSessionMuted,
                        accentColor = muteAccent,
                        isDarkSurface = isDarkSurface,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            triggerTapHaptic()
                            onToggleRuleAction(RuleActionType.BLACKLIST)
                        }
                    )
                } else if (hasAppMute) {
                    SourceRuleTonalPill(
                        icon = Icons.Outlined.Block,
                        text = strings.sourceRuleBtnMuteApp,
                        isSelected = isAppMutedEffective,
                        accentColor = muteAccent,
                        isDarkSurface = isDarkSurface,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            triggerTapHaptic()
                            onToggleMuteApp?.invoke()
                        }
                    )
                }
            }
        } else if (!stackThreeButtonsForLargeScale) {
            // 三按钮卡（全部 5 字对称词条）：单行 1 : 1 : 1 等分整齐排布
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SourceRuleTonalPill(
                    icon = whitelistIcon,
                    text = whitelistLabel,
                    isSelected = isWhitelisted,
                    accentColor = whitelistAccent,
                    isDarkSurface = isDarkSurface,
                    compact = true,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        triggerTapHaptic()
                        onToggleRuleAction(RuleActionType.WHITELIST)
                    }
                )
                SourceRuleTonalPill(
                    icon = Icons.Outlined.NotificationsOff,
                    text = muteSessionBtnText,
                    isSelected = isSessionMuted,
                    accentColor = muteAccent,
                    isDarkSurface = isDarkSurface,
                    compact = true,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        triggerTapHaptic()
                        onToggleRuleAction(RuleActionType.BLACKLIST)
                    }
                )
                SourceRuleTonalPill(
                    icon = Icons.Outlined.Block,
                    text = strings.sourceRuleBtnMuteApp,
                    isSelected = isAppMutedEffective,
                    accentColor = muteAccent,
                    isDarkSurface = isDarkSurface,
                    compact = true,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        triggerTapHaptic()
                        onToggleMuteApp?.invoke()
                    }
                )
            }
        } else {
            // 特大关怀字号 (1.35x) 或超长翻译兜底：2 + 1 对齐网格
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SourceRuleTonalPill(
                        icon = whitelistIcon,
                        text = whitelistLabel,
                        isSelected = isWhitelisted,
                        accentColor = whitelistAccent,
                        isDarkSurface = isDarkSurface,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            triggerTapHaptic()
                            onToggleRuleAction(RuleActionType.WHITELIST)
                        }
                    )
                    SourceRuleTonalPill(
                        icon = Icons.Outlined.NotificationsOff,
                        text = muteSessionBtnText,
                        isSelected = isSessionMuted,
                        accentColor = muteAccent,
                        isDarkSurface = isDarkSurface,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            triggerTapHaptic()
                            onToggleRuleAction(RuleActionType.BLACKLIST)
                        }
                    )
                }
                SourceRuleTonalPill(
                    icon = Icons.Outlined.Block,
                    text = strings.sourceRuleBtnMuteApp,
                    isSelected = isAppMutedEffective,
                    accentColor = muteAccent,
                    isDarkSurface = isDarkSurface,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        triggerTapHaptic()
                        onToggleMuteApp?.invoke()
                    }
                )
            }
        }
    }
}

@Composable
private fun SourceRuleTonalPill(
    icon: ImageVector,
    text: String,
    isSelected: Boolean,
    accentColor: Color,
    isDarkSurface: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val shape = RoundedCornerShape(10.dp)

    val bgColor = if (isSelected) {
        accentColor.copy(alpha = if (isDarkSurface) 0.24f else 0.16f)
    } else {
        onSurface.copy(alpha = if (isDarkSurface) 0.09f else 0.058f)
    }
    val contentColor = if (isSelected) {
        accentColor
    } else {
        onSurface.copy(alpha = 0.78f)
    }

    val baseMod = modifier
        .heightIn(min = 35.dp)
        .clip(shape)
        .background(bgColor)
        .let { m ->
            if (isSelected) {
                m.border(0.85.dp, accentColor.copy(alpha = 0.48f), shape)
            } else {
                m
            }
        }
        .clickable(onClick = onClick)
        .padding(horizontal = if (compact) 6.dp else 10.dp, vertical = 6.dp)

    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = baseMod
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor.copy(alpha = if (isSelected) 0.96f else 0.80f),
            modifier = Modifier.size(if (compact) 13.5.dp else 14.5.dp)
        )
        Spacer(modifier = Modifier.width(if (compact) 3.5.dp else 5.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = if (compact) 11.4.sp else 12.sp
            ),
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
