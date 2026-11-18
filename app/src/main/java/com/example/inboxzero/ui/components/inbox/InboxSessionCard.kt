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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.ui.components.shared.notificationapplogo.NotificationAppLogo
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiAmber
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiGreen
import com.example.inboxzero.ui.theme.MorandiPurple
import com.example.inboxzero.ui.theme.MorandiRed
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
    CHAT(1, MorandiGreen),     // 聊天通讯
    WORK(2, MorandiBlue),      // 办公学业
    SOCIAL(3, MorandiPurple),  // 社交内容
    SERVICE(4, MorandiAmber)   // 生活服务
}

fun InboxSession.resolveUiCategory(): UiAppCategory {
    return when (appCategory) {
        AppCategory.CHAT -> UiAppCategory.CHAT
        AppCategory.WORK -> UiAppCategory.WORK
        AppCategory.SOCIAL -> UiAppCategory.SOCIAL
        AppCategory.SERVICE -> UiAppCategory.SERVICE
    }
}

val InboxSession.uiDisplayTitle: String
    get() = if (messageType == 2 && !groupName.isNullOrBlank()) groupName else senderName

/**
 * 看板会话核心卡片
 *
 * 视觉材质双态编码（位置保持不变，纯靠光学质感一目了然区分未读/已读）：
 * 1. 【未读状态】：3D 微立体悬浮阴影 + 左上镜面受光倒角高光棱 + 表面斜向清透光泽扫光，色彩饱满鲜活；
 * 2. 【已读状态】：物理按压回落贴平 (0dp 阴影) + 完整保留原有重要度色相 (红/橙/绿不褪灰) + 表面覆盖双层硫酸纸磨砂雾面漫反射层。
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
    onSendInlineReply: (sessionId: String, replyText: String) -> Unit,
    onArchiveConfirmed: (sessionId: String) -> Unit,
    modifier: Modifier = Modifier,
    isBaselineMode: Boolean = false,
    onPromotePriority: ((sessionId: String) -> Unit)? = null
) {
    val strings = LocalAppStrings.current
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current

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

    var replyDraft by rememberSaveable(session.sessionId) { mutableStateOf("") }
    var isReplySuccess by remember { mutableStateOf(false) }

    LaunchedEffect(isReplySuccess) {
        if (isReplySuccess) {
            delay(600L)
            onSendInlineReply(session.sessionId, replyDraft)
            replyDraft = ""
            isReplySuccess = false
        }
    }

    // =========================================================================
    // 1. 四级重要度色相计算（已读态严格保留原重要度色相，不再褪成冷灰色）
    // =========================================================================
    val score = session.urgencyScore
    val baseSurface = MaterialTheme.colorScheme.surface
    val isDarkTheme = baseSurface.luminance() < 0.5f

    val tierHueColor = remember(score, session.isAnalyzing, isBaselineMode) {
        when {
            isBaselineMode -> MorandiTeal
            session.isAnalyzing -> MorandiTeal
            score >= 70 -> MorandiRed
            score >= 45 -> MorandiAmber
            score >= 20 -> MorandiGreen
            else -> Color.Gray
        }
    }

    val (targetRibbonColor, targetCardBg) = remember(
        score,
        session.isRead,
        session.isAnalyzing,
        isBaselineMode,
        baseSurface,
        tierHueColor
    ) {
        when {
            isBaselineMode -> Pair(
                MorandiTeal.copy(alpha = if (session.isRead) 0.36f else 0.58f),
                baseSurface
            )
            session.isAnalyzing -> Pair(
                MorandiTeal.copy(alpha = 0.85f),
                MorandiTeal.copy(alpha = 0.14f).compositeOver(baseSurface)
            )
            // 第一级：高优 (>= 70分) -> 绯红色系（已读仍保持柔和绯红基底）
            score >= 70 -> Pair(
                MorandiRed.copy(alpha = if (session.isRead) 0.68f else 0.92f),
                MorandiRed.copy(alpha = if (session.isRead) 0.19f else 0.25f).compositeOver(baseSurface)
            )
            // 第二级：中等 (45..69分) -> 琥珀橙色系（已读仍保持柔和暖橙基底）
            score >= 45 -> Pair(
                MorandiAmber.copy(alpha = if (session.isRead) 0.66f else 0.90f),
                MorandiAmber.copy(alpha = if (session.isRead) 0.18f else 0.23f).compositeOver(baseSurface)
            )
            // 第三级：中低 (20..44分) -> 鼠尾草绿色系（已读仍保持清浅灰绿基底）
            score >= 20 -> Pair(
                MorandiGreen.copy(alpha = if (session.isRead) 0.62f else 0.86f),
                MorandiGreen.copy(alpha = if (session.isRead) 0.14f else 0.19f).compositeOver(baseSurface)
            )
            // 第四级：纯噪音 (< 20分) -> 浅冷灰
            else -> Pair(
                Color.Gray.copy(alpha = if (session.isRead) 0.26f else 0.40f),
                baseSurface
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

    val targetElevation = when {
        session.isRead || isBaselineMode -> 0.dp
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
            Color.Black.copy(alpha = 0.22f).compositeOver(tierHueColor.copy(alpha = 0.55f))
        }
    }

    // =========================================================================
    // 3. 三级物理高度与字号阶梯 (高优最大 > 中等其次 > 中低最紧凑)
    // =========================================================================
    val verticalPad = when {
        isBaselineMode -> 13.dp
        score >= 70 -> 18.dp
        score >= 45 -> 13.dp
        else -> 9.dp
    }

    val titleFontSize = when {
        score >= 70 -> 15.5.sp
        score >= 45 -> 14.2.sp
        else -> 13.2.sp
    }

    val summaryFontSize = when {
        score >= 70 -> 13.2.sp
        score >= 45 -> 12.5.sp
        else -> 11.8.sp
    }

    val collapsedMaxLines = if (score >= 70) 2 else 1

    val latestRawText = remember(session.messages) {
        val lastMsg = session.messages.lastOrNull()
        if (lastMsg != null) formatAttachmentPrefix(lastMsg.attachmentType) + lastMsg.content else ""
    }

    val summaryDisplay = if (!session.isAnalyzing && !session.aiSummary.isNullOrBlank() && !isBaselineMode) {
        session.aiSummary
    } else {
        latestRawText
    }

    val cardShape = RoundedCornerShape(14.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
    ) {
        // 底层右侧：左划露出的红色 [归档] 按钮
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

        // 上层前景：承载 3D 悬浮光泽 (未读) 或 磨砂硫酸纸雾面 (已读)
        Row(
            modifier = Modifier
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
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

                    // 【未读 3D 光泽画笔】：表面左上斜向受光面清透反射 + 立体双色倒角高光棱
                    val unreadSurfaceSheen = Brush.linearGradient(
                        0.0f to Color.White.copy(alpha = (if (isDarkTheme) 0.11f else 0.42f) * glossStrength),
                        0.42f to Color.White.copy(alpha = (if (isDarkTheme) 0.02f else 0.10f) * glossStrength),
                        1.0f to tierHueColor.copy(alpha = 0.08f * glossStrength),
                        start = Offset.Zero,
                        end = Offset(size.width * 0.85f, size.height)
                    )

                    val unread3DBevelBorder = Brush.linearGradient(
                        0.0f to Color.White.copy(alpha = (if (isDarkTheme) 0.48f else 0.95f) * glossStrength)
                            .compositeOver(tierHueColor.copy(alpha = 0.55f)),
                        0.45f to tierHueColor.copy(alpha = 0.46f),
                        1.0f to Color.Black.copy(alpha = 0.16f * glossStrength)
                            .compositeOver(tierHueColor.copy(alpha = 0.68f)),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height)
                    )

                    // 【已读磨砂质感画笔】：硫酸纸柔雾漫反射蒙版 + 细微喷砂漫射斜纹 + 哑光白雾内边
                    val frostedDiffuserVeil = Brush.linearGradient(
                        colors = listOf(
                            baseSurface.copy(alpha = (if (isDarkTheme) 0.34f else 0.42f) * frostStrength),
                            baseSurface.copy(alpha = (if (isDarkTheme) 0.26f else 0.32f) * frostStrength),
                            baseSurface.copy(alpha = (if (isDarkTheme) 0.36f else 0.44f) * frostStrength)
                        ),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height)
                    )

                    val frostedMatteBorder = tierHueColor.copy(alpha = 0.30f * frostStrength)
                    val frostedInnerHalo = Color.White.copy(
                        alpha = (if (isDarkTheme) 0.07f else 0.52f) * frostStrength
                    )
                    val grainColor = if (isDarkTheme) {
                        Color.White.copy(alpha = 0.022f * frostStrength)
                    } else {
                        Color.White.copy(alpha = 0.16f * frostStrength)
                    }
                    val grainStepPx = 5.5.dp.toPx()
                    val bevelStrokePx = 1.4.dp.toPx()
                    val matteStrokePx = 1.dp.toPx()

                    onDrawWithContent {
                        // 1. 若处于未读态，先在背景层之上铺设 3D 斜向镜面光泽，使卡片呈现立体通透感
                        if (glossStrength > 0.01f) {
                            drawRect(brush = unreadSurfaceSheen)
                        }

                        // 2. 绘制卡片主体内容（左侧宽色带、Logo、文字与展开区）
                        drawContent()

                        // 3. 未读态：绘制 3D 左上高光 + 右下暗棱的立体倒角边框与顶缘亮线
                        if (glossStrength > 0.01f) {
                            drawRoundRect(
                                brush = unread3DBevelBorder,
                                cornerRadius = CornerRadius(cornerPx, cornerPx),
                                style = Stroke(width = bevelStrokePx)
                            )
                        }

                        // 4. 已读态：在折叠态表面覆盖磨砂雾面散射膜与细微喷砂纹理（展开阅读详情时自动减淡以便清晰输入）
                        if (frostStrength > 0.01f) {
                            val effectiveFrostFactor = if (isExpanded) 0.25f else 1.0f
                            drawRect(
                                brush = frostedDiffuserVeil,
                                alpha = effectiveFrostFactor
                            )

                            if (!isExpanded) {
                                // 微米级斜向磨砂漫反射肌理（极轻量线段，零模糊滤镜 GPU 开销）
                                var x = -size.height
                                while (x < size.width) {
                                    drawLine(
                                        color = grainColor,
                                        start = Offset(x, 0f),
                                        end = Offset(x + size.height * 0.65f, size.height),
                                        strokeWidth = 1.2f
                                    )
                                    x += grainStepPx
                                }
                            }

                            // 磨砂玻璃特有的内侧柔雾亮晕边 + 外侧哑光色阶细边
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
                .draggable(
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
            // =================================================================
            // 左侧 46.dp 宽色带：未读带 3D 弧面顶光，已读同步呈现柔和磨砂色带
            // =================================================================
            val ribbonBrush = remember(ribbonColor, frostedProgress, isDarkTheme) {
                val gloss = 1f - frostedProgress
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = (if (isDarkTheme) 0.14f else 0.28f) * gloss)
                            .compositeOver(ribbonColor),
                        ribbonColor,
                        Color.Black.copy(alpha = 0.09f * gloss).compositeOver(ribbonColor)
                    )
                )
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .width(46.dp)
                    .fillMaxHeight()
                    .background(brush = ribbonBrush)
            ) {
                NotificationAppLogo(
                    packageName = session.packageName,
                    tint = Color.White.copy(alpha = if (session.isRead) 0.86f else 1.0f),
                    size = if (score >= 70) 22.dp else 19.dp
                )
            }

            // =================================================================
            // 右侧内容区
            // =================================================================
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
                    // 第 1 行：干净的联系人/群名 + [@] + 未读数 <---> 紧急度角标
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
                                text = session.uiDisplayTitle,
                                style = MaterialTheme.typography.titleSmall.copy(fontSize = titleFontSize),
                                fontWeight = if (session.isRead) FontWeight.Medium else FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface.copy(
                                    alpha = if (session.isRead) 0.78f else 1.0f
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )

                            // 群聊 @我 标记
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

                            // 未读计数 (已读后自动隐藏)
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
                                    score = session.urgencyScore,
                                    isRead = session.isRead,
                                    isDegradedFallback = session.isDegradedFallback
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(if (score >= 70) 6.dp else 4.dp))

                    // 第 2 行：无方括号前缀的自然短句摘要
                    Text(
                        text = summaryDisplay,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = summaryFontSize,
                            lineHeight = (summaryFontSize.value + 4.5f).sp
                        ),
                        color = when {
                            session.isRead -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.74f)
                            score >= 45 -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f)
                            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                        },
                        maxLines = if (isExpanded) 4 else collapsedMaxLines,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // =============================================================
                // 展开态详情区 (原始消息时间轴 + 后台静默回复输入框)
                // =============================================================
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

                        // 原始消息时间轴
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.82f))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(2.5.dp)
                                    .fillMaxHeight()
                                    .clip(CircleShape)
                                    .background(ribbonColor)
                            )
                            Spacer(modifier = Modifier.width(8.dp))

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                session.messages.forEach { msg ->
                                    RawMessageRow(
                                        message = msg,
                                        isGroupChat = (session.messageType == 2)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        if (isReplySuccess) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MorandiGreen.copy(alpha = 0.22f))
                                    .padding(vertical = 8.dp)
                            ) {
                                Text(
                                    text = strings.inboxReplySentToast,
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        } else {
                            if (session.canInlineReply && session.messageType != 3) {
                                if (session.smartReplies.isNotEmpty()) {
                                    FlowRow(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 8.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        session.smartReplies.forEach { quickText ->
                                            Box(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.88f))
                                                    .border(
                                                        width = 0.8.dp,
                                                        color = ribbonColor.copy(alpha = 0.55f),
                                                        shape = CircleShape
                                                    )
                                                    .clickable {
                                                        replyDraft = quickText
                                                        isReplySuccess = true
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Text(
                                                    text = "⚡ $quickText",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.CenterStart,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surface)
                                            .border(
                                                width = 1.dp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.22f),
                                                shape = RoundedCornerShape(8.dp)
                                            )
                                            .padding(horizontal = 10.dp, vertical = 8.dp)
                                    ) {
                                        if (replyDraft.isEmpty()) {
                                            Text(
                                                text = strings.inboxReplyPlaceholder,
                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                            )
                                        }
                                        BasicTextField(
                                            value = replyDraft,
                                            onValueChange = { replyDraft = it },
                                            singleLine = true,
                                            textStyle = MaterialTheme.typography.bodySmall.copy(
                                                fontSize = 12.sp,
                                                color = MaterialTheme.colorScheme.onSurface
                                            ),
                                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }

                                    val canSend = replyDraft.isNotBlank()
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(
                                                if (canSend) ribbonColor
                                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f)
                                            )
                                            .clickable(enabled = canSend) {
                                                isReplySuccess = true
                                            }
                                            .padding(horizontal = 12.dp, vertical = 8.dp)
                                    ) {
                                        Text(
                                            text = "${strings.inboxBtnSend} ➢",
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                                            fontWeight = FontWeight.Bold,
                                            color = if (canSend) Color.White
                                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(8.dp))
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (onPromotePriority != null) {
                                    ActionChipButton(
                                        text = strings.inboxBtnPromote,
                                        accentColor = MorandiAmber,
                                        onClick = { onPromotePriority(session.sessionId) }
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                }

                                ActionChipButton(
                                    text = strings.inboxBtnMarkDone,
                                    accentColor = MorandiGreen,
                                    onClick = { onArchiveConfirmed(session.sessionId) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RawMessageRow(
    message: InboxMessage,
    isGroupChat: Boolean
) {
    val timeStr = remember(message.postTime) { formatPostTimeMillis(message.postTime) }
    val attachmentTag = remember(message.attachmentType) { formatAttachmentPrefix(message.attachmentType) }
    val prefix = if (isGroupChat && message.senderName.isNotBlank()) {
        "${message.senderName}: "
    } else {
        ""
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
        Text(
            text = "$prefix$attachmentTag${message.content}",
            style = MaterialTheme.typography.bodySmall.copy(
                fontSize = 11.5.sp,
                lineHeight = 16.sp
            ),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ActionChipButton(
    text: String,
    accentColor: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
            .border(0.8.dp, accentColor.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

private fun formatPostTimeMillis(postTime: Long): String {
    return try {
        val sdf = SimpleDateFormat("HH:mm", Locale.getDefault())
        sdf.format(Date(postTime))
    } catch (e: Exception) {
        "--:--"
    }
}

private fun formatAttachmentPrefix(attachmentType: Int): String {
    return when (attachmentType) {
        1 -> "[图片] "
        2 -> "[语音] "
        else -> ""
    }
}
