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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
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
 * 卡片展开态底部规则栏的精细语义原型（6 类卡片精准宾语映射，彻底消除“静默此项”指代歧义）：
 * - 非受保护通讯底座的第三方 / 系统工具 App 卡片统一保留 `[🚫 静默此App]`（带风险警告确认弹窗）：
 *   1. [THIRD_PARTY_APP_PUSH]：第三方 App 推送卡 -> `[🔕 静默此App推送]` + `[🚫 静默此App]`
 *   2. [SERVICE_SUB_COLUMN]：带明确子栏目的第三方服务卡（如 `负一屏 · 蓝色预警`、`系统管家服务 · 电量提醒`）-> `[🔕 静默此栏目]` + `[🚫 静默此App]`
 *   3. [SERVICE_APP_MAIN]：无子栏目的第三方服务主卡（如 `携程旅行`、`招商银行`）-> 仅 `[🚫 静默此App]`
 *   4. [THIRD_PARTY_DIRECT_CHAT] / [THIRD_PARTY_GROUP_CHAT]：非核心通讯第三方 App 内私信/群聊 -> `[🔕 静默此联系人/群聊]` + `[🚫 静默此App]`
 * - 受保护核心通讯底座 App（微信 / QQ / 钉钉 / 企微 / 短信 / 电话 / 邮箱）禁显整包静默，仅展示精准单按钮：
 *   5. [PROTECTED_APP_PUSH]：如 `QQ的推送通知` -> 仅 `[🔕 静默此App推送]`
 *   6. [SMS_PROMO_BRAND]：如 `浙江体彩的推送短信` -> 仅 `[🔕 静默此品牌短信]`
 *   7. [DIRECT_CONTACT] / [GROUP_CHAT]：单聊 / 群聊 -> 仅 `[🔕 静默此联系人]` / `[🔕 静默此群聊]`
 *   8. [EMAIL_SENDER]：电子邮件卡 -> 仅 `[🔕 静默此发件人]`
 *   9. [COMM_CHANNEL]：公众号 / 播报频道 / 服务号 -> 仅 `[🔕 静默此频道]`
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
 * 卡片展开态底部的常驻规则一键切换栏 (Inbox Source Rule Bar)
 */
@OptIn(ExperimentalLayoutApi::class)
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
    val isDarkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val whitelistAccent = if (isDarkSurface) MorandiRed else Color(0xFFB55D5D)
    val muteAccent = if (isDarkSurface) MorandiSlate else MorandiBlueDark

    val promptText = when (archetype) {
        SourceRuleCardArchetype.DIRECT_CONTACT,
        SourceRuleCardArchetype.THIRD_PARTY_DIRECT_CHAT -> strings.sourceRuleLabelContact
        SourceRuleCardArchetype.GROUP_CHAT,
        SourceRuleCardArchetype.THIRD_PARTY_GROUP_CHAT -> strings.sourceRuleLabelGroup
        SourceRuleCardArchetype.EMAIL_SENDER -> strings.sourceRuleLabelEmailSender
        SourceRuleCardArchetype.SMS_PROMO_BRAND,
        SourceRuleCardArchetype.THIRD_PARTY_APP_PUSH,
        SourceRuleCardArchetype.PROTECTED_APP_PUSH -> strings.sourceRuleLabelPushTrack
        SourceRuleCardArchetype.COMM_CHANNEL -> strings.sourceRuleLabelChannel
        SourceRuleCardArchetype.SERVICE_SUB_COLUMN -> strings.sourceRuleLabelServiceColumn
        SourceRuleCardArchetype.SERVICE_APP_MAIN -> strings.sourceRuleLabelApp
    }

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

    val isDualMuteRow = archetype.showsSessionLevelMuteButton && archetype.showsEntireAppMuteButton

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = promptText,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = if (isDualMuteRow) 10.5.sp else 11.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.74f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.width(if (isDualMuteRow) 4.dp else 6.dp))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(if (isDualMuteRow) 4.5.dp else 6.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.weight(1f)
        ) {
            SourceRuleCompactPill(
                text = strings.sourceRuleBtnWhitelist,
                isSelected = (activeRuleAction == RuleActionType.WHITELIST),
                accentColor = whitelistAccent,
                compact = isDualMuteRow,
                onClick = {
                    triggerTapHaptic()
                    onToggleRuleAction(RuleActionType.WHITELIST)
                }
            )

            if (archetype.showsSessionLevelMuteButton) {
                SourceRuleCompactPill(
                    text = muteSessionBtnText,
                    isSelected = (activeRuleAction == RuleActionType.BLACKLIST),
                    accentColor = muteAccent,
                    compact = isDualMuteRow,
                    onClick = {
                        triggerTapHaptic()
                        onToggleRuleAction(RuleActionType.BLACKLIST)
                    }
                )
            }

            if (archetype.showsEntireAppMuteButton && onToggleMuteApp != null) {
                val isAppMutedEffective = if (archetype == SourceRuleCardArchetype.SERVICE_APP_MAIN) {
                    isAppPackageMuted || activeRuleAction == RuleActionType.BLACKLIST
                } else {
                    isAppPackageMuted
                }
                SourceRuleCompactPill(
                    text = strings.sourceRuleBtnMuteApp,
                    isSelected = isAppMutedEffective,
                    accentColor = muteAccent,
                    compact = isDualMuteRow,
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
    onClick: () -> Unit,
    compact: Boolean = false
) {
    val bgColor = if (isSelected) {
        accentColor.copy(alpha = 0.18f)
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
            .padding(horizontal = if (compact) 6.6.dp else 8.8.dp, vertical = 3.5.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = if (compact) 10.1.sp else 10.6.sp),
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color = textColor,
            maxLines = 1
        )
    }
}
