package com.example.inboxzero.ui.components.inbox

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.data.model.FeedbackRatingTier
import com.example.inboxzero.data.model.UserFeedbackState
import com.example.inboxzero.ui.components.shared.sliders.MagneticTierSlider
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiAmber
import com.example.inboxzero.ui.theme.MorandiGoldDeep
import com.example.inboxzero.ui.theme.MorandiGreen
import com.example.inboxzero.ui.theme.MorandiRed
import com.example.inboxzero.ui.theme.MorandiSlate

/**
 * 卡片展开态第 3 层（最底部）：无外框幽灵微反馈底栏 + 圆形单色矢量勾/叉贴图（Inline RLHF Ghost Footer）
 *
 * 设计参考 Claude / ChatGPT / Linear AI 内联反馈范式：
 * 1. 默认态完全去除外框与底板，不干扰上方业务操作；左侧轻柔文字提示，右侧仅一对 29dp 微透圆形矢量图标 `[✓]` 与 `[✕]`；
 * 2. 点击 `[✓]` 亮起莫兰迪绿圆勾；点击 `[✕]` 原地平滑展开微透磨砂五档磁吸滑块。
 */
@Composable
fun InboxFeedbackBar(
    currentEffectiveTier: FeedbackRatingTier,
    feedbackState: UserFeedbackState,
    userTargetTier: FeedbackRatingTier?,
    isHapticEnabled: Boolean,
    onConfirmAccurate: () -> Unit,
    onTierSelected: (FeedbackRatingTier) -> Unit,
    onResetFeedback: () -> Unit,
    onSliderLockSwipeChange: (Boolean) -> Unit,
    onPreviewTierChange: (FeedbackRatingTier?) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val haptic = LocalHapticFeedback.current
    val isDarkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    val tierPalette = remember {
        listOf(
            MorandiSlate,          // 0: 杂音 (10)
            MorandiGreen,          // 1: 低 (30)
            MorandiAmber,          // 2: 中 (55)
            MorandiRed,            // 3: 高 (85)
            Color(0xFFE5B224)      // 4: 即时 (100 流光金)
        )
    }

    var isSliderOpen by remember { mutableStateOf(false) }
    var activeSliderIndex by remember(currentEffectiveTier, userTargetTier) {
        mutableIntStateOf((userTargetTier ?: currentEffectiveTier).level)
    }

    LaunchedEffect(isSliderOpen) {
        onSliderLockSwipeChange(isSliderOpen)
        if (!isSliderOpen) {
            onPreviewTierChange(null)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onSliderLockSwipeChange(false)
            onPreviewTierChange(null)
        }
    }

    fun performStepHaptic() {
        if (isHapticEnabled) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    AnimatedContent(
        targetState = isSliderOpen,
        transitionSpec = {
            fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) togetherWith
                fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium))
        },
        label = "FeedbackBarModeSwitch",
        modifier = modifier.fillMaxWidth()
    ) { sliderExpanded ->
        if (!sliderExpanded) {
            // =================================================================
            // 阶段一：无外框幽灵底栏 (AI 评分准确吗？               (✓)  (✕))
            // =================================================================
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    when (feedbackState) {
                        UserFeedbackState.NONE -> {
                            Text(
                                text = strings.feedbackPromptLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.66f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        UserFeedbackState.ACCURATE -> {
                            Text(
                                text = strings.feedbackStatusAccurate,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                                fontWeight = FontWeight.SemiBold,
                                color = MorandiGreen,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        UserFeedbackState.CORRECTED -> {
                            val target = userTargetTier ?: currentEffectiveTier
                            val tierLabel = strings.feedbackTierLabels.getOrElse(target.level) { "" }
                            val dotColor = tierPalette.getOrElse(target.level) { MorandiAmber }

                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "${strings.feedbackStatusCorrectedPrefix}$tierLabel",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (feedbackState == UserFeedbackState.CORRECTED) {
                        FeedbackGhostIconButton(
                            icon = Icons.Rounded.Refresh,
                            isSelected = false,
                            accentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            isDarkSurface = isDarkSurface,
                            onClick = {
                                performStepHaptic()
                                onResetFeedback()
                            }
                        )
                    } else {
                        val isAccurateSelected = (feedbackState == UserFeedbackState.ACCURATE)
                        FeedbackGhostIconButton(
                            icon = Icons.Rounded.Check,
                            isSelected = isAccurateSelected,
                            accentColor = MorandiGreen,
                            isDarkSurface = isDarkSurface,
                            onClick = {
                                performStepHaptic()
                                if (isAccurateSelected) {
                                    onResetFeedback()
                                } else {
                                    onConfirmAccurate()
                                }
                            }
                        )
                    }

                    val isCorrected = (feedbackState == UserFeedbackState.CORRECTED)
                    val editAccent = if (isCorrected) {
                        tierPalette.getOrElse((userTargetTier ?: currentEffectiveTier).level) { MorandiAmber }
                    } else {
                        MorandiRed
                    }
                    FeedbackGhostIconButton(
                        icon = if (isCorrected) Icons.Rounded.Tune else Icons.Rounded.Close,
                        isSelected = isCorrected,
                        accentColor = editAccent,
                        isDarkSurface = isDarkSurface,
                        onClick = {
                            performStepHaptic()
                            activeSliderIndex = (userTargetTier ?: currentEffectiveTier).level
                            isSliderOpen = true
                        }
                    )
                }
            }
        } else {
            // =================================================================
            // 阶段二：微透磨砂五档磁吸校准面板（杂音 ── 低 ── 中 ── 高 ── 即时）
            // =================================================================
            val activeColor = tierPalette.getOrElse(activeSliderIndex) { MorandiAmber }
            val activeLabel = strings.feedbackTierLabels.getOrElse(activeSliderIndex) { "" }
            val onSurface = MaterialTheme.colorScheme.onSurface
            val panelShape = RoundedCornerShape(11.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(panelShape)
                    .background(onSurface.copy(alpha = if (isDarkSurface) 0.09f else 0.055f))
                    .border(
                        width = 0.8.dp,
                        color = activeColor.copy(alpha = 0.36f),
                        shape = panelShape
                    )
                    .padding(horizontal = 11.dp, vertical = 9.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.5.dp)
                                .clip(CircleShape)
                                .background(
                                    if (activeSliderIndex == 4) MorandiGoldDeep else activeColor
                                )
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "${strings.feedbackSliderHintPrefix}$activeLabel",
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.8.sp),
                            fontWeight = FontWeight.Bold,
                            color = onSurface.copy(alpha = 0.90f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = strings.feedbackHoldWhileOpenHint,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.2.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.66f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (feedbackState != UserFeedbackState.NONE) {
                            FeedbackGhostIconButton(
                                icon = Icons.Rounded.Refresh,
                                isSelected = false,
                                accentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                isDarkSurface = isDarkSurface,
                                sizeDp = 26,
                                onClick = {
                                    performStepHaptic()
                                    onPreviewTierChange(null)
                                    onResetFeedback()
                                    isSliderOpen = false
                                }
                            )
                        }

                        FeedbackGhostIconButton(
                            icon = Icons.Rounded.Close,
                            isSelected = false,
                            accentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            isDarkSurface = isDarkSurface,
                            sizeDp = 26,
                            onClick = {
                                onPreviewTierChange(null)
                                isSliderOpen = false
                            }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                MagneticTierSlider(
                    labels = strings.feedbackTierLabels,
                    tierColors = tierPalette,
                    selectedIndex = activeSliderIndex,
                    onStepChangedLive = { stepIndex ->
                        if (stepIndex != activeSliderIndex) {
                            activeSliderIndex = stepIndex
                            performStepHaptic()
                        }
                        FeedbackRatingTier.fromLevel(stepIndex)?.let { onPreviewTierChange(it) }
                    },
                    onStepCommitted = { committedIndex ->
                        activeSliderIndex = committedIndex
                        onPreviewTierChange(null)
                        FeedbackRatingTier.fromLevel(committedIndex)?.let { selectedTier ->
                            onTierSelected(selectedTier)
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun FeedbackGhostIconButton(
    icon: ImageVector,
    isSelected: Boolean,
    accentColor: Color,
    isDarkSurface: Boolean,
    onClick: () -> Unit,
    sizeDp: Int = 29
) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val bgColor = if (isSelected) {
        accentColor.copy(alpha = if (isDarkSurface) 0.24f else 0.18f)
    } else {
        onSurface.copy(alpha = if (isDarkSurface) 0.09f else 0.058f)
    }
    val iconColor = if (isSelected) {
        accentColor
    } else {
        onSurface.copy(alpha = 0.66f)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(bgColor)
            .let { m ->
                if (isSelected) {
                    m.border(0.85.dp, accentColor.copy(alpha = 0.50f), CircleShape)
                } else {
                    m
                }
            }
            .clickable(onClick = onClick)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size((sizeDp * 0.54f).dp)
        )
    }
}
