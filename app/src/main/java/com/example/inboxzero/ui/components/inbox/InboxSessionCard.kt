package com.example.inboxzero.ui.components.inbox

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.core.ai.config.InstantCardConstants
import com.example.inboxzero.core.notificationlistening.parser.implementations.EmailParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.SmsParser
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.FeedbackRatingTier
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.model.UserFeedbackState
import com.example.inboxzero.ui.components.shared.notificationapplogo.NotificationAppLogo
import com.example.inboxzero.ui.theme.AppStrings
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiAmber
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiGold
import com.example.inboxzero.ui.theme.MorandiGoldDeep
import com.example.inboxzero.ui.theme.MorandiGoldHighlight
import com.example.inboxzero.ui.theme.MorandiGreen
import com.example.inboxzero.ui.theme.MorandiOat
import com.example.inboxzero.ui.theme.MorandiOatDark
import com.example.inboxzero.ui.theme.MorandiPurple
import com.example.inboxzero.ui.theme.MorandiRed
import com.example.inboxzero.ui.theme.MorandiSlateDark
import com.example.inboxzero.ui.theme.MorandiSlateMuted
import com.example.inboxzero.ui.theme.MorandiTeal
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * UI 层软件性质四分类枚举 (用于顶部筛选栏过滤，不污染 data/model)
 */
enum class UiAppCategory(val tabIndex: Int, val color: Color) {
    CHAT(1, MorandiGreen),     // 聊天
    WORK(2, MorandiBlue),      // 办公
    SERVICE(3, MorandiAmber),  // 服务
    FEED(4, MorandiPurple)     // 动态
}

fun InboxSession.resolveUiCategory(): UiAppCategory {
    return when (appCategory) {
        AppCategory.CHAT -> UiAppCategory.CHAT
        AppCategory.WORK -> UiAppCategory.WORK
        AppCategory.SERVICE -> UiAppCategory.SERVICE
        AppCategory.FEED -> UiAppCategory.FEED
    }
}

val InboxSession.uiDisplayTitle: String
    get() = when {
        messageType == 2 && !groupName.isNullOrBlank() -> groupName
        messageType == 3 && !groupName.isNullOrBlank() && groupName != senderName -> "$senderName · $groupName"
        else -> senderName
    }

fun InboxSession.resolveLocalizedTitle(strings: AppStrings): String {
    if (FeedAndServiceParser.isFeedPushTrack(senderId)) {
        return strings.feedPushCardTitleTemplate.replace("%s", appDisplayName)
    }
    if (SmsParser.isSmsPromoPushTrack(senderId)) {
        val brand = senderName.removeSuffix(SmsParser.SMS_PROMO_SUFFIX_ZH).ifBlank { senderName }
        return strings.smsPromoCardTitleTemplate.replace("%s", brand)
    }
    return uiDisplayTitle
}

/**
 * 看板会话核心卡片
 *
 * 支持五级语义编码：
 * - 【强时效金色置顶级】：验证码 / 登录确认专属莫兰迪暖流沙金 + 实时倒计时流沙条 + 一键复制码/跳转应用自动转磨砂金已读；
 * - 【常规四级】：高优绯红 (>=70) / 中等琥珀橙 (45..69) / 中低鼠尾草绿 (20..44) / 噪音冷灰 (<20)；
 * - 【材质双态】：未读呈 3D 悬浮镜面高光，已读呈压平磨砂雾面（保留原色相）。
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun InboxSessionCard(
    session: InboxSession,
    threshold: Int,
    isExpanded: Boolean,
    isArchiveRevealed: Boolean,
    onExpandToggle: () -> Unit,
    onDoubleTapReadAndExpand: () -> Unit,
    onArchiveRevealChange: (Boolean) -> Unit,
    onArchiveConfirmed: (sessionId: String) -> Unit,
    modifier: Modifier = Modifier,
    isBaselineMode: Boolean = false,
    isHapticEnabled: Boolean = true,
    canOpenTargetWindow: Boolean = false,
    onOpenTargetWindow: (() -> Unit)? = null,
    onOpenSourceApp: (() -> Unit)? = null,
    onCopyInstantCode: ((code: String) -> Unit)? = null,
    onConfirmFeedbackAccurate: (() -> Unit)? = null,
    onSelectFeedbackTier: ((tier: FeedbackRatingTier) -> Unit)? = null,
    onResetFeedback: (() -> Unit)? = null,
    activeSourceRuleAction: RuleActionType? = null,
    directSourceRuleAction: RuleActionType? = activeSourceRuleAction,
    isAppPackageMuted: Boolean = false,
    onToggleSourceRule: ((RuleActionType) -> Unit)? = null,
    onToggleMuteApp: (() -> Unit)? = null
) {
    val strings = LocalAppStrings.current
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current

    var isFeedbackSliderOpen by remember { mutableStateOf(false) }
    var livePreviewTier by remember { mutableStateOf<FeedbackRatingTier?>(null) }

    LaunchedEffect(isExpanded) {
        if (!isExpanded) {
            isFeedbackSliderOpen = false
            livePreviewTier = null
        }
    }

    val isPinnedManualInstant = isExpanded &&
        session.feedbackState == UserFeedbackState.CORRECTED &&
        session.userTargetTier == FeedbackRatingTier.INSTANT

    val isGoldenActive = !isBaselineMode && when {
        livePreviewTier != null -> (livePreviewTier == FeedbackRatingTier.INSTANT)
        else -> session.isInstantActive
    }

    val isVisualInstantExpired = !isBaselineMode && when {
        livePreviewTier != null -> false
        else -> session.isInstantExpired
    }

    // 强时效金色卡片专属本地帧级倒计时（若用户在展开态刚手动拨到“即时”档，暂停保持满额预览，合上卡片瞬间正式开跑）
    var remainingMillis by remember(session.expireAtMillis, isGoldenActive, isPinnedManualInstant) {
        val initial = when {
            !isGoldenActive -> 0L
            isPinnedManualInstant || livePreviewTier == FeedbackRatingTier.INSTANT -> InstantCardConstants.DEFAULT_TTL_MILLIS
            session.expireAtMillis != null -> (session.expireAtMillis - System.currentTimeMillis()).coerceAtLeast(0L)
            else -> InstantCardConstants.DEFAULT_TTL_MILLIS
        }
        mutableLongStateOf(initial)
    }

    LaunchedEffect(isGoldenActive, session.expireAtMillis, isPinnedManualInstant, livePreviewTier) {
        if (!isGoldenActive || isPinnedManualInstant || livePreviewTier == FeedbackRatingTier.INSTANT) {
            return@LaunchedEffect
        }
        val expireAt = session.expireAtMillis ?: return@LaunchedEffect
        while (isGoldenActive) {
            val left = (expireAt - System.currentTimeMillis()).coerceAtLeast(0L)
            remainingMillis = left
            if (left <= 0L) break
            delay(100L)
        }
    }

    val maxDisplaySeconds = remember {
        ((InstantCardConstants.DEFAULT_TTL_MILLIS / 1000L).toInt() - 1).coerceAtLeast(1)
    }
    val remainingSeconds = if (isGoldenActive) {
        ((remainingMillis + 999L) / 1000L).toInt().coerceIn(1, maxDisplaySeconds)
    } else null

    val countdownFraction = if (isGoldenActive) {
        (remainingMillis.toFloat() / InstantCardConstants.DEFAULT_TTL_MILLIS.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val archiveButtonWidthDp = 76.dp
    val maxRevealPx = with(density) { archiveButtonWidthDp.toPx() }
    val offsetX = remember { Animatable(0f) }

    LaunchedEffect(isArchiveRevealed) {
        val target = if (isArchiveRevealed) -maxRevealPx else 0f
        offsetX.animateTo(
            targetValue = target,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
        )
    }

    // =========================================================================
    // 1. 色相计算（支持滑块拖动期间实时颜色预览，卡片保持原位不跳走）
    // =========================================================================
    val score = livePreviewTier?.canonicalScore ?: session.urgencyScore
    val baseSurface = MaterialTheme.colorScheme.surface
    val isDarkTheme = baseSurface.luminance() < 0.5f

    val tierHueColor = remember(
        score,
        session.isAnalyzing,
        isBaselineMode,
        isGoldenActive,
        isVisualInstantExpired
    ) {
        when {
            isBaselineMode -> MorandiTeal
            isGoldenActive -> MorandiGold
            isVisualInstantExpired -> MorandiOat
            session.isAnalyzing -> MorandiTeal
            score >= 70 -> MorandiRed
            score >= 45 -> MorandiAmber
            score >= 20 -> MorandiGreen
            else -> MorandiSlateMuted
        }
    }

    val (targetRibbonColor, targetCardBg) = remember(
        score,
        session.isRead,
        session.isAnalyzing,
        isBaselineMode,
        isGoldenActive,
        isVisualInstantExpired,
        baseSurface
    ) {
        when {
            isBaselineMode -> Pair(
                MorandiTeal.copy(alpha = if (session.isRead) 0.36f else 0.58f),
                baseSurface
            )
            // 第零级（特权置顶）：短效验证码 / 登录确认 -> 璀璨日光流金（已读转为柔和磨砂香槟金）
            isGoldenActive -> Pair(
                if (session.isRead) MorandiGold.copy(alpha = 0.72f) else Color(0xFFE5B224),
                MorandiGold.copy(alpha = if (session.isRead) 0.14f else 0.22f).compositeOver(baseSurface)
            )
            // 已过期的验证卡片（位于专属过期折叠栏内）：暖燕麦亚麻微雾态，温柔退火不抢焦点
            isVisualInstantExpired -> Pair(
                MorandiOat.copy(alpha = if (session.isRead) 0.52f else 0.78f),
                MorandiOat.copy(alpha = if (session.isRead) 0.09f else 0.14f).compositeOver(baseSurface)
            )
            session.isAnalyzing -> Pair(
                MorandiTeal.copy(alpha = 0.85f),
                MorandiTeal.copy(alpha = 0.14f).compositeOver(baseSurface)
            )
            score >= 70 -> Pair(
                MorandiRed.copy(alpha = if (session.isRead) 0.68f else 0.92f),
                MorandiRed.copy(alpha = if (session.isRead) 0.19f else 0.25f).compositeOver(baseSurface)
            )
            score >= 45 -> Pair(
                MorandiAmber.copy(alpha = if (session.isRead) 0.68f else 0.94f),
                MorandiAmber.copy(alpha = if (session.isRead) 0.15f else 0.21f).compositeOver(baseSurface)
            )
            score >= 20 -> Pair(
                MorandiGreen.copy(alpha = if (session.isRead) 0.62f else 0.86f),
                MorandiGreen.copy(alpha = if (session.isRead) 0.14f else 0.19f).compositeOver(baseSurface)
            )
            else -> Pair(
                MorandiSlateMuted.copy(alpha = if (session.isRead) 0.52f else 0.78f),
                MorandiSlateMuted.copy(alpha = if (session.isRead) 0.09f else 0.14f).compositeOver(baseSurface)
            )
        }
    }

    val ribbonColor by animateColorAsState(targetValue = targetRibbonColor, label = "RibbonColor")
    val cardBgColor by animateColorAsState(targetValue = targetCardBg, label = "CardBgColor")

    // =========================================================================
    // 2. 3D 立体未读光效 <---> 磨砂雾面已读质感 动画参数
    // =========================================================================
    val frostedProgress by animateFloatAsState(
        targetValue = if (session.isRead) 1f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "FrostedMatteProgress"
    )

    val isMutedVaultCard = isVisualInstantExpired || (!isBaselineMode && !isGoldenActive && score < 20)

    val targetElevation = when {
        session.isRead || isBaselineMode -> 0.dp
        isGoldenActive -> 6.dp
        isMutedVaultCard -> 0.8.dp
        score >= 70 -> 5.5.dp
        score >= 45 -> 4.dp
        score >= 20 -> 2.5.dp
        else -> 1.5.dp
    }
    val cardElevation by animateDpAsState(
        targetValue = targetElevation,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "Card3DElevation"
    )

    val shadowTint = remember(tierHueColor, isDarkTheme) {
        if (isDarkTheme) {
            Color.Black.copy(alpha = 0.55f)
        } else {
            Color.Black.copy(alpha = 0.22f).compositeOver(tierHueColor.copy(alpha = 0.58f))
        }
    }

    // =========================================================================
    // 3. 物理高度与字号阶梯
    // =========================================================================
    val verticalPad = when {
        isBaselineMode -> 13.dp
        isGoldenActive -> 16.dp
        isVisualInstantExpired -> 9.dp
        score >= 70 -> 18.dp
        score >= 45 -> 13.dp
        else -> 9.dp
    }

    val titleFontSize = when {
        isBaselineMode -> 14.2.sp
        isGoldenActive -> 15.5.sp
        isVisualInstantExpired -> 13.2.sp
        score >= 70 -> 15.5.sp
        score >= 45 -> 14.2.sp
        else -> 13.2.sp
    }

    val summaryFontSize = when {
        isBaselineMode -> 12.5.sp
        isGoldenActive -> 13.2.sp
        isVisualInstantExpired -> 11.8.sp
        score >= 70 -> 13.2.sp
        score >= 45 -> 12.5.sp
        else -> 11.8.sp
    }

    val collapsedMaxLines = if (!isBaselineMode && !isVisualInstantExpired && (isGoldenActive || score >= 70)) 2 else 1

    val latestRawText = remember(
        session.sessionId,
        session.messages.size,
        session.latestPostTime,
        session.packageName,
        session.senderId
    ) {
        val lastMsg = session.messages.lastOrNull()
        if (lastMsg != null) {
            val marker = session.senderId.orEmpty()
            val isEmailThread = EmailParser.isEmailPackage(session.packageName) ||
                marker.startsWith(EmailParser.MAIL_ROOT_MARKER_PREFIX) ||
                marker.startsWith(EmailParser.MAIL_REPLY_MARKER_PREFIX)
            val nonEmptyLines = lastMsg.content
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val latestTurnText = if (isEmailThread) {
                nonEmptyLines.lastOrNull() ?: lastMsg.content.trim()
            } else {
                nonEmptyLines.joinToString(" ").ifEmpty { lastMsg.content.trim() }
            }
            formatAttachmentPrefix(lastMsg.attachmentType, latestTurnText) + latestTurnText
        } else {
            ""
        }
    }

    // 折叠收纳舱内的低优与商业推广卡片无需展示 AI 概括，直接呈现最新一条通知的原始清洗内容
    val isFoldedNoiseTier = !isBaselineMode && !isGoldenActive && !isVisualInstantExpired && score < threshold
    val baseSummary = if (
        !isFoldedNoiseTier &&
        !session.isAnalyzing &&
        !session.aiSummary.isNullOrBlank() &&
        !isBaselineMode
    ) {
        session.aiSummary
    } else {
        latestRawText
    }
    val summaryDisplay = when {
        session.isAnalyzing -> baseSummary
        !isFoldedNoiseTier && (
            session.isPurePrivacyBlindBox ||
                (session.hasUnreadPrivacyRedaction && session.isLatestMessagePrivacyRedacted)
            ) -> strings.inboxPrivacyHiddenPrompt
        !isFoldedNoiseTier && session.hasUnreadPrivacyRedaction ->
            "$baseSummary${strings.inboxPrivacyHiddenSuffix}"
        isFoldedNoiseTier && session.isPurePrivacyBlindBox && !latestRawText.startsWith("【") ->
            strings.inboxPrivacyHiddenPrompt
        else -> baseSummary
    }

    val cardShape = RoundedCornerShape(14.dp)

    val ribbonBrush = remember(ribbonColor, frostedProgress, isDarkTheme, isGoldenActive) {
        val gloss = 1f - frostedProgress
        if (isGoldenActive && gloss > 0.5f) {
            Brush.verticalGradient(
                colors = listOf(
                    MorandiGoldHighlight.copy(alpha = 0.75f).compositeOver(ribbonColor),
                    ribbonColor,
                    MorandiGoldDeep.copy(alpha = 0.85f).compositeOver(ribbonColor)
                )
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = (if (isDarkTheme) 0.16f else 0.32f) * gloss)
                        .compositeOver(ribbonColor),
                    ribbonColor,
                    Color.Black.copy(alpha = 0.09f * gloss).compositeOver(ribbonColor)
                )
            )
        }
    }

    Box(
        modifier = modifier.fillMaxWidth()
    ) {
        if (offsetX.value < -2f || isArchiveRevealed) {
            Box(
                contentAlignment = Alignment.CenterEnd,
                modifier = Modifier
                    .matchParentSize()
                    .clip(cardShape)
                    .background(MorandiRed.copy(alpha = 0.16f))
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .width(archiveButtonWidthDp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp))
                        .background(MorandiRed)
                        .clickable {
                            onArchiveRevealChange(false)
                            onArchiveConfirmed(session.sessionId)
                        }
                ) {
                    Text(
                        text = strings.inboxBtnArchive,
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .fillMaxWidth()
                .shadow(
                    elevation = cardElevation,
                    shape = cardShape,
                    clip = true,
                    ambientColor = shadowTint,
                    spotColor = shadowTint
                )
                .background(cardBgColor)
                .drawWithCache {
                    val cornerPx = 14.dp.toPx()
                    val glossStrength = (1f - frostedProgress).coerceIn(0f, 1f)
                    val frostStrength = frostedProgress.coerceIn(0f, 1f)

                    val unreadSurfaceSheen = Brush.linearGradient(
                        0.0f to Color.White.copy(alpha = (if (isDarkTheme) 0.13f else 0.46f) * glossStrength),
                        0.42f to Color.White.copy(alpha = (if (isDarkTheme) 0.03f else 0.12f) * glossStrength),
                        1.0f to tierHueColor.copy(alpha = 0.09f * glossStrength),
                        start = Offset.Zero,
                        end = Offset(size.width * 0.85f, size.height)
                    )

                    val unread3DBevelBorder = if (isMutedVaultCard) {
                        Brush.linearGradient(
                            0.0f to Color.White.copy(alpha = (if (isDarkTheme) 0.28f else 0.72f) * glossStrength)
                                .compositeOver(tierHueColor.copy(alpha = 0.42f)),
                            0.5f to tierHueColor.copy(alpha = if (isDarkTheme) 0.36f else 0.44f),
                            1.0f to tierHueColor.copy(alpha = if (isDarkTheme) 0.44f else 0.52f),
                            start = Offset.Zero,
                            end = Offset(size.width, size.height)
                        )
                    } else {
                        Brush.linearGradient(
                            0.0f to Color.White.copy(alpha = (if (isDarkTheme) 0.52f else 0.96f) * glossStrength)
                                .compositeOver(tierHueColor.copy(alpha = 0.60f)),
                            0.45f to tierHueColor.copy(alpha = 0.50f),
                            1.0f to Color.Black.copy(alpha = 0.16f * glossStrength)
                                .compositeOver(tierHueColor.copy(alpha = 0.72f)),
                            start = Offset.Zero,
                            end = Offset(size.width, size.height)
                        )
                    }

                    val frostedDiffuserVeil = Brush.linearGradient(
                        colors = listOf(
                            baseSurface.copy(alpha = (if (isDarkTheme) 0.34f else 0.42f) * frostStrength),
                            baseSurface.copy(alpha = (if (isDarkTheme) 0.26f else 0.32f) * frostStrength),
                            baseSurface.copy(alpha = (if (isDarkTheme) 0.36f else 0.44f) * frostStrength)
                        ),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height)
                    )

                    val frostedMatteBorder = tierHueColor.copy(alpha = 0.34f * frostStrength)
                    val frostedInnerHalo = Color.White.copy(
                        alpha = (if (isDarkTheme) 0.07f else 0.52f) * frostStrength
                    )
                    val bevelStrokePx = when {
                        isGoldenActive -> 1.55.dp.toPx()
                        isMutedVaultCard -> 1.0.dp.toPx()
                        else -> 1.4.dp.toPx()
                    }
                    val matteStrokePx = 1.dp.toPx()

                    onDrawWithContent {
                        if (glossStrength > 0.01f) {
                            drawRect(brush = unreadSurfaceSheen)
                        }

                        drawContent()

                        if (glossStrength > 0.01f) {
                            drawRoundRect(
                                brush = unread3DBevelBorder,
                                cornerRadius = CornerRadius(cornerPx, cornerPx),
                                style = Stroke(width = bevelStrokePx)
                            )
                        }

                        if (frostStrength > 0.01f) {
                            val effectiveFrostFactor = if (isExpanded) 0.25f else 1.0f
                            drawRect(
                                brush = frostedDiffuserVeil,
                                alpha = effectiveFrostFactor
                            )

                            drawRoundRect(
                                color = frostedInnerHalo,
                                topLeft = Offset(matteStrokePx, matteStrokePx),
                                size = size.copy(
                                    width = (size.width - matteStrokePx * 2).coerceAtLeast(0f),
                                    height = (size.height - matteStrokePx * 2).coerceAtLeast(0f)
                                ),
                                cornerRadius = CornerRadius(cornerPx - matteStrokePx, cornerPx - matteStrokePx),
                                style = Stroke(width = 1.1.dp.toPx())
                            )
                            drawRoundRect(
                                color = frostedMatteBorder,
                                cornerRadius = CornerRadius(cornerPx, cornerPx),
                                style = Stroke(width = matteStrokePx)
                            )
                        }
                    }
                }
                .drawBehind {
                    drawRect(
                        brush = ribbonBrush,
                        size = Size(46.dp.toPx(), size.height)
                    )
                }
                .draggable(
                    enabled = !isFeedbackSliderOpen,
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { delta ->
                        coroutineScope.launch {
                            val newOffset = (offsetX.value + delta).coerceIn(-maxRevealPx * 1.08f, 0f)
                            offsetX.snapTo(newOffset)
                        }
                    },
                    onDragStopped = { velocity ->
                        val shouldReveal = offsetX.value < -maxRevealPx * 0.4f || velocity < -600f
                        onArchiveRevealChange(shouldReveal)
                        coroutineScope.launch {
                            offsetX.animateTo(
                                targetValue = if (shouldReveal) -maxRevealPx else 0f,
                                animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                            )
                        }
                    }
                )
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.width(46.dp)
            ) {
                NotificationAppLogo(
                    packageName = session.packageName,
                    tint = Color.White.copy(alpha = if (session.isRead) 0.86f else 1.0f),
                    size = if (!isBaselineMode && (isGoldenActive || score >= 70)) 22.dp else 19.dp,
                    forceSecurityShield = isGoldenActive || isVisualInstantExpired
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                if (isArchiveRevealed) {
                                    onArchiveRevealChange(false)
                                } else {
                                    onExpandToggle()
                                }
                            },
                            onDoubleClick = {
                                if (isArchiveRevealed) {
                                    onArchiveRevealChange(false)
                                }
                                onDoubleTapReadAndExpand()
                            }
                        )
                        .padding(horizontal = 14.dp, vertical = verticalPad)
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
                            Text(
                                text = session.resolveLocalizedTitle(strings),
                                style = MaterialTheme.typography.titleSmall.copy(fontSize = titleFontSize),
                                fontWeight = if (session.isRead) FontWeight.Medium else FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface.copy(
                                    alpha = if (session.isRead) 0.78f else 1.0f
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )

                            if (!isBaselineMode && activeSourceRuleAction != null) {
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (activeSourceRuleAction == RuleActionType.WHITELIST) "★" else "🔕",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                    fontWeight = FontWeight.Bold,
                                    color = if (activeSourceRuleAction == RuleActionType.WHITELIST) {
                                        MorandiRed
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                                    }
                                )
                            }

                            if (session.isMentioned && !session.isRead) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(MorandiRed.copy(alpha = 0.24f))
                                        .padding(horizontal = 4.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        text = "@",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MorandiRed
                                    )
                                }
                            }

                            if (!session.isRead && session.unreadCount > 1) {
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "· ${session.unreadCount}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isExpanded || isBaselineMode) {
                                Text(
                                    text = "${session.appDisplayName} · ${formatPostTimeMillis(session.latestPostTime)}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }

                            if (!isBaselineMode) {
                                InboxUrgencyBadge(
                                    isAnalyzing = session.isAnalyzing,
                                    score = score,
                                    isRead = session.isRead,
                                    isDegradedFallback = session.isDegradedFallback && livePreviewTier == null,
                                    showPrivacyWarning = session.showPrivacyWarningBadge && livePreviewTier == null,
                                    isInstantActive = isGoldenActive,
                                    isInstantExpired = isVisualInstantExpired,
                                    remainingSeconds = remainingSeconds
                                )
                            } else if (session.showPrivacyWarningBadge) {
                                Text(
                                    text = "⚠️",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(if (!isBaselineMode && (isGoldenActive || score >= 70)) 6.dp else 4.dp))

                    Text(
                        text = summaryDisplay,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = summaryFontSize,
                            lineHeight = (summaryFontSize.value + 4.5f).sp
                        ),
                        color = when {
                            session.isRead -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.74f)
                            isBaselineMode -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
                            isGoldenActive || score >= 45 -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f)
                            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                        },
                        maxLines = if (isExpanded) 4 else collapsedMaxLines,
                        overflow = TextOverflow.Ellipsis
                    )

                    // =========================================================
                    // 快捷提码与验证跳转胶囊：
                    // 1. 活跃金卡：展示 [📋 复制验证码] + 双态跳转（若窗口可用展示 [↗ 打开对应窗口] + [打开对应应用]，否则展示 [↗ 打开对应应用]）；
                    // 2. 常规长效码卡片（如顺丰/驿站取件码）或过期验证卡片：展示常驻 [📋 复制 XXX] 按钮，不设倒计时。
                    // =========================================================
                    val code = session.extractedCode
                    if (isGoldenActive) {
                        Spacer(modifier = Modifier.height(9.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (!code.isNullOrBlank() && onCopyInstantCode != null) {
                                GoldenQuickChip(
                                    text = "${strings.inboxBtnCopyCode} $code",
                                    isPrimary = !session.isRead,
                                    accentColor = MorandiGoldDeep,
                                    onClick = { onCopyInstantCode(code) }
                                )
                            }

                            if (canOpenTargetWindow && onOpenTargetWindow != null) {
                                GoldenQuickChip(
                                    text = strings.inboxBtnOpenTargetWindow,
                                    isPrimary = code.isNullOrBlank() && !session.isRead,
                                    accentColor = MorandiGoldDeep,
                                    showLaunchIcon = true,
                                    onClick = onOpenTargetWindow
                                )
                                if (onOpenSourceApp != null) {
                                    GoldenQuickChip(
                                        text = strings.inboxBtnOpenSourceAppPlain,
                                        isPrimary = false,
                                        accentColor = MorandiGoldDeep,
                                        onClick = onOpenSourceApp
                                    )
                                }
                            } else if (onOpenSourceApp != null) {
                                GoldenQuickChip(
                                    text = strings.inboxBtnOpenSourceApp,
                                    isPrimary = code.isNullOrBlank() && !session.isRead,
                                    accentColor = MorandiGoldDeep,
                                    showLaunchIcon = true,
                                    onClick = onOpenSourceApp
                                )
                            }
                        }
                    } else if (!code.isNullOrBlank() && onCopyInstantCode != null && !isBaselineMode) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            GoldenQuickChip(
                                text = "${strings.inboxBtnCopyCode} $code",
                                isPrimary = false,
                                accentColor = if (isVisualInstantExpired || session.isInstantExpired) {
                                    if (isDarkTheme) MorandiOat else MorandiOatDark
                                } else {
                                    tierHueColor
                                },
                                onClick = { onCopyInstantCode(code) }
                            )
                        }
                    }
                }

                // 强时效金色卡片底部流沙衰减进度条
                if (isGoldenActive) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.8.dp)
                            .background(MorandiGold.copy(alpha = 0.16f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(countdownFraction)
                                .fillMaxHeight()
                                .background(
                                    Brush.horizontalGradient(
                                        colors = listOf(MorandiGoldDeep, MorandiGold, MorandiGoldHighlight)
                                    )
                                )
                        )
                    }
                }

                AnimatedVisibility(
                    visible = isExpanded,
                    enter = expandVertically(
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                    ) + fadeIn(),
                    exit = shrinkVertically(
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                    ) + fadeOut()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
                    ) {
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f)
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        // 8 行固定上限内部滚动视窗（短会话紧凑贴合，长水群锁高约 192dp + 滑到顶才露出 X/Total 点击加载更早记录）
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.82f))
                                .drawBehind {
                                    val barWidthPx = 2.5.dp.toPx()
                                    val startPadPx = 10.dp.toPx()
                                    val vertPadPx = 8.dp.toPx()
                                    val barHeightPx = (size.height - vertPadPx * 2f).coerceAtLeast(barWidthPx)
                                    drawRoundRect(
                                        color = ribbonColor,
                                        topLeft = Offset(startPadPx, vertPadPx),
                                        size = Size(barWidthPx, barHeightPx),
                                        cornerRadius = CornerRadius(barWidthPx / 2f, barWidthPx / 2f)
                                    )
                                }
                                .padding(start = 20.5.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)
                        ) {
                            BoundedSessionMessageViewport(
                                sessionId = session.sessionId,
                                messages = session.messages,
                                isExpanded = isExpanded,
                                accentColor = ribbonColor,
                                maxViewportHeight = 192.dp,
                                itemSpacing = 6.dp,
                                endContentPadding = 6.dp
                            ) { msg ->
                                RawMessageRow(
                                    message = msg,
                                    isGroupChat = (session.messageType == 2),
                                    sessionDisplayTitle = session.groupName ?: session.uiDisplayTitle
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        val showRuleRow = !isBaselineMode && onToggleSourceRule != null
                        val showFeedbackRow = !isBaselineMode &&
                            !session.isAnalyzing &&
                            !session.isPurePrivacyBlindBox &&
                            onConfirmFeedbackAccurate != null &&
                            onSelectFeedbackTier != null &&
                            onResetFeedback != null

                        // 第 1 层（主行动）：无硬框同色相柔调跳转按钮
                        if (onOpenSourceApp != null) {
                            InboxSessionOpenBar(
                                canOpenTargetWindow = canOpenTargetWindow,
                                accentColor = tierHueColor,
                                isHapticEnabled = isHapticEnabled,
                                onOpenTargetWindow = onOpenTargetWindow,
                                onOpenSourceApp = onOpenSourceApp
                            )
                        }

                        // 第 2 层（来源规则）：无边框微透磨砂胶囊 + 单色矢量图标
                        if (showRuleRow) {
                            if (onOpenSourceApp != null) {
                                Spacer(modifier = Modifier.height(8.dp))
                            }
                            val ruleArchetype = resolveSourceRuleCardArchetype(session)
                            InboxSourceRuleBar(
                                archetype = ruleArchetype,
                                activeRuleAction = if (session.messageType == 3 || ruleArchetype.showsEntireAppMuteButton) {
                                    directSourceRuleAction
                                } else {
                                    activeSourceRuleAction
                                },
                                isHapticEnabled = isHapticEnabled,
                                onToggleRuleAction = onToggleSourceRule!!,
                                isAppPackageMuted = isAppPackageMuted,
                                onToggleMuteApp = onToggleMuteApp
                            )
                        }

                        // 第 3 层（最底部微反馈）：极淡分隔线 + 无外框幽灵勾叉矢量底栏
                        if (showFeedbackRow) {
                            if (onOpenSourceApp != null || showRuleRow) {
                                Spacer(modifier = Modifier.height(9.dp))
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                            }
                            InboxFeedbackBar(
                                currentEffectiveTier = FeedbackRatingTier.fromSessionState(
                                    score = session.urgencyScore,
                                    isInstantOrExpiredAuth = session.isInstantActive || session.isInstantExpired
                                ),
                                feedbackState = session.feedbackState,
                                userTargetTier = session.userTargetTier,
                                isHapticEnabled = isHapticEnabled,
                                onConfirmAccurate = onConfirmFeedbackAccurate!!,
                                onTierSelected = onSelectFeedbackTier!!,
                                onResetFeedback = onResetFeedback!!,
                                onSliderLockSwipeChange = { locked ->
                                    isFeedbackSliderOpen = locked
                                },
                                onPreviewTierChange = { preview ->
                                    livePreviewTier = preview
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 卡片展开态第 1 层：无描边莫兰迪同色相柔调主跳转按钮组（Filled Tonal Primary）
 * - 去除刺眼白底与生硬黑灰描边，采用与卡片色相浑然一体的柔和深一度色块填充 + 单色矢量箭头；
 * - 当原通知窗口句柄可用 (`canOpenTargetWindow == true`) 时：左主色填充「打开对应窗口」，右微透磨砂「打开应用」；
 * - 当原通知窗口句柄不可用时：单颗全宽居中柔调主按钮「打开对应应用」。
 */
@Composable
fun InboxSessionOpenBar(
    canOpenTargetWindow: Boolean,
    accentColor: Color,
    isHapticEnabled: Boolean,
    onOpenTargetWindow: (() -> Unit)?,
    onOpenSourceApp: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val haptic = LocalHapticFeedback.current

    fun triggerTapHaptic() {
        if (isHapticEnabled) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    if (canOpenTargetWindow && onOpenTargetWindow != null) {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SessionOpenActionPill(
                text = strings.inboxBtnOpenTargetWindow,
                isPrimary = true,
                showLaunchIcon = true,
                accentColor = accentColor,
                modifier = Modifier.weight(1.15f),
                onClick = {
                    triggerTapHaptic()
                    onOpenTargetWindow()
                }
            )
            SessionOpenActionPill(
                text = strings.inboxBtnOpenSourceAppPlain,
                isPrimary = false,
                showLaunchIcon = false,
                accentColor = accentColor,
                modifier = Modifier.weight(0.85f),
                onClick = {
                    triggerTapHaptic()
                    onOpenSourceApp()
                }
            )
        }
    } else {
        SessionOpenActionPill(
            text = strings.inboxBtnOpenSourceApp,
            isPrimary = true,
            showLaunchIcon = true,
            accentColor = accentColor,
            modifier = modifier.fillMaxWidth(),
            onClick = {
                triggerTapHaptic()
                onOpenSourceApp()
            }
        )
    }
}

@Composable
private fun SessionOpenActionPill(
    text: String,
    isPrimary: Boolean,
    showLaunchIcon: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val isDarkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val shape = RoundedCornerShape(11.dp)

    val bgColor = if (isPrimary) {
        accentColor.copy(alpha = if (isDarkSurface) 0.28f else 0.21f)
    } else {
        onSurface.copy(alpha = if (isDarkSurface) 0.10f else 0.062f)
    }
    val contentColor = if (isPrimary) {
        accentColor.copy(alpha = if (isDarkSurface) 0.55f else 0.42f)
            .compositeOver(onSurface.copy(alpha = 0.92f))
    } else {
        onSurface.copy(alpha = 0.80f)
    }

    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .heightIn(min = 38.dp)
            .clip(shape)
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        if (showLaunchIcon) {
            Icon(
                imageVector = Icons.Rounded.NorthEast,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = if (isPrimary) 13.sp else 12.5.sp
            ),
            fontWeight = if (isPrimary) FontWeight.Bold else FontWeight.SemiBold,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun GoldenQuickChip(
    text: String,
    isPrimary: Boolean,
    accentColor: Color = MorandiGoldDeep,
    showLaunchIcon: Boolean = false,
    onClick: () -> Unit
) {
    val bg = if (isPrimary) {
        accentColor.copy(alpha = 0.90f)
    } else {
        MaterialTheme.colorScheme.surface.copy(alpha = 0.84f)
    }
    val border = if (isPrimary) {
        Color.White.copy(alpha = 0.45f)
    } else {
        accentColor.copy(alpha = 0.48f)
    }
    val contentColor = if (isPrimary) {
        Color.White
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .border(0.8.dp, border, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 4.5.dp)
    ) {
        if (showLaunchIcon) {
            Icon(
                imageVector = Icons.Rounded.NorthEast,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(13.5.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.2.sp),
            fontWeight = FontWeight.Bold,
            color = contentColor
        )
    }
}

@Composable
private fun RawMessageRow(
    message: InboxMessage,
    isGroupChat: Boolean,
    sessionDisplayTitle: String = ""
) {
    val timeStr = remember(message.postTime) { formatPostTimeMillis(message.postTime) }
    val attachmentTag = remember(message.attachmentType, message.content) {
        formatAttachmentPrefix(message.attachmentType, message.content)
    }
    val cleanSender = message.senderName.trim()
    val cleanSessionTitle = sessionDisplayTitle.trim()
    val shouldShowSpeakerPrefix = isGroupChat &&
        cleanSender.isNotEmpty() &&
        !cleanSender.equals(cleanSessionTitle, ignoreCase = true) &&
        !message.content.trimStart().startsWith(cleanSender)
    val prefix = if (shouldShowSpeakerPrefix) {
        "$cleanSender: "
    } else {
        ""
    }
    val turnLines = remember(message.content) {
        message.content.lines().map { it.trim() }.filter { it.isNotEmpty() }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = timeStr,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.width(36.dp)
        )
        if (turnLines.size <= 1) {
            Text(
                text = "$prefix$attachmentTag${message.content}",
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp
                ),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                modifier = Modifier.weight(1f)
            )
        } else {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                turnLines.forEachIndexed { idx, line ->
                    val lineLead = if (idx == 0) "$prefix$attachmentTag" else ""
                    Text(
                        text = "$lineLead$line",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
                    )
                }
            }
        }
    }
}

private const val SCROLL_VIEWPORT_TRIGGER_COUNT = 8
private const val INITIAL_LOADED_MESSAGES = 12
private const val LOAD_MORE_STEP_MESSAGES = 30

private val HH_MM_FORMATTER_CACHE = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
}

/**
 * 固定上限高度的会话消息滚动小视窗（方案 A）：
 * - 当消息数 `<= 8` 时：采用轻量单遍 `Column` 自适应内容高度，零留白、零嵌套滑动拦截；
 * - 当消息数 `> 8` 时：锁定最大高度 [maxViewportHeight]（约 8 行），内部采用 `LazyColumn(reverseLayout = true)`
 *   天然锚定在最底部最新消息（初始预载 12 条，打开时完全无按钮干扰）；
 * - 仅当用户在视窗内往上滑到当前批次顶端时，才会自然滚出 `↑ 12 / 105 · 点击加载更早消息` 提示条，
 *   点击每次追加 30 条且当前阅读行原地锚定零跳动，同时避免无限内滚抢夺外层看板滑动手势。
 */
@Composable
internal fun BoundedSessionMessageViewport(
    sessionId: String,
    messages: List<InboxMessage>,
    isExpanded: Boolean,
    accentColor: Color,
    maxViewportHeight: Dp = 192.dp,
    itemSpacing: Dp = 6.dp,
    endContentPadding: Dp = 6.dp,
    itemContent: @Composable (InboxMessage) -> Unit
) {
    val totalCount = messages.size
    if (totalCount <= SCROLL_VIEWPORT_TRIGGER_COUNT) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = endContentPadding),
            verticalArrangement = Arrangement.spacedBy(itemSpacing)
        ) {
            messages.forEach { msg ->
                itemContent(msg)
            }
        }
        return
    }

    val strings = LocalAppStrings.current
    var loadedCount by remember(sessionId) {
        mutableIntStateOf(INITIAL_LOADED_MESSAGES)
    }
    val listState = rememberLazyListState()

    LaunchedEffect(isExpanded) {
        if (!isExpanded) {
            delay(260L)
            loadedCount = INITIAL_LOADED_MESSAGES
            listState.scrollToItem(0)
        }
    }

    val effectiveLoadedCount = minOf(loadedCount, totalCount)
    val hasMoreOlder = effectiveLoadedCount < totalCount

    LazyColumn(
        state = listState,
        reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(itemSpacing),
        modifier = Modifier
            .fillMaxWidth()
            .height(maxViewportHeight)
            .drawWithContent {
                drawContent()
                val layoutInfo = listState.layoutInfo
                val totalItems = layoutInfo.totalItemsCount
                val visibleItems = layoutInfo.visibleItemsInfo.size
                if (totalItems > visibleItems && visibleItems > 0) {
                    val trackPadVertPx = 2.dp.toPx()
                    val trackHeightPx = (size.height - trackPadVertPx * 2f).coerceAtLeast(8f)
                    val thumbRatio = (visibleItems.toFloat() / totalItems.toFloat()).coerceIn(0.14f, 0.82f)
                    val thumbHeightPx = trackHeightPx * thumbRatio
                    val maxFirstIdx = (totalItems - visibleItems).coerceAtLeast(1).toFloat()
                    val scrollUpFraction = (listState.firstVisibleItemIndex.toFloat() / maxFirstIdx).coerceIn(0f, 1f)
                    val thumbTopPx = trackPadVertPx + (1f - scrollUpFraction) * (trackHeightPx - thumbHeightPx)
                    val thumbWidthPx = 2.dp.toPx()
                    drawRoundRect(
                        color = accentColor.copy(alpha = 0.34f),
                        topLeft = Offset(size.width - thumbWidthPx, thumbTopPx),
                        size = Size(thumbWidthPx, thumbHeightPx),
                        cornerRadius = CornerRadius(thumbWidthPx / 2f, thumbWidthPx / 2f)
                    )
                }
            }
            .padding(end = endContentPadding)
    ) {
        items(
            count = effectiveLoadedCount,
            key = { revIdx ->
                val msg = messages[totalCount - 1 - revIdx]
                "${msg.id}_${msg.systemKey}_${msg.postTime}"
            }
        ) { revIdx ->
            val msg = messages[totalCount - 1 - revIdx]
            itemContent(msg)
        }

        // 位于 reverseLayout 最末端（即视觉最顶部），平时藏在滚动视口外，仅滑到当前批次顶端时自然露出
        item(key = "viewport_top_loader_header") {
            if (hasMoreOlder) {
                val loadText = String.format(
                    Locale.getDefault(),
                    strings.inboxBtnLoadOlderViewportTemplate,
                    effectiveLoadedCount,
                    totalCount
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 2.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(accentColor.copy(alpha = 0.10f))
                        .border(0.65.dp, accentColor.copy(alpha = 0.28f), RoundedCornerShape(6.dp))
                        .clickable {
                            loadedCount = (loadedCount + LOAD_MORE_STEP_MESSAGES).coerceAtMost(totalCount)
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = loadText,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.8.sp),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f),
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                val earliestText = String.format(
                    Locale.getDefault(),
                    strings.inboxLabelReachedEarliestTemplate,
                    totalCount
                )
                Text(
                    text = earliestText,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.2.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.48f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp)
                )
            }
        }
    }
}

private fun formatPostTimeMillis(postTime: Long): String {
    return try {
        HH_MM_FORMATTER_CACHE.get()!!.format(Date(postTime))
    } catch (e: Exception) {
        "--:--"
    }
}

private fun formatAttachmentPrefix(attachmentType: Int, content: String = ""): String {
    if (content.trimStart().startsWith("[")) return ""
    return when (attachmentType) {
        1 -> "[图片] "
        2 -> "[语音] "
        3 -> "[文件] "
        4 -> "[视频] "
        5 -> "[表情] "
        6 -> "[红包/转账] "
        7 -> "[卡片] "
        else -> ""
    }
}
