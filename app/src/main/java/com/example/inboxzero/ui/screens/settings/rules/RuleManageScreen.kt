package com.example.inboxzero.ui.screens.settings.rules

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.model.InterceptRule
import com.example.inboxzero.data.model.PresetRuleAppOption
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.model.RuleTargetType
import com.example.inboxzero.ui.components.shared.dialogs.MuteEntireAppConfirmDialog
import com.example.inboxzero.ui.components.shared.notificationapplogo.NotificationAppLogo
import com.example.inboxzero.ui.components.shared.pillrows.SegmentedPillRow
import com.example.inboxzero.ui.components.shared.switches.SecondarySwitch
import com.example.inboxzero.ui.theme.AppLanguage
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiAmber
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiTeal
import com.example.inboxzero.ui.theme.MorandiBlueDark
import com.example.inboxzero.ui.theme.MorandiGreen
import com.example.inboxzero.ui.theme.MorandiPurple
import com.example.inboxzero.ui.theme.MorandiRed
import com.example.inboxzero.ui.theme.MorandiSlate
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 黑白名单优先与静默规则独立管理页 (Rule Manage Screen)
 *
 * 人机工效设计：
 * 1. 顶部双分段胶囊严格隔离「★ 高优白名单」与「🔕 静默黑名单」，避免列表混杂与冗长文字说明；
 * 2. 单条规则严格单行极简呈现（图标 + 规则名 + 2字类型微签 + 启用开关），支持左划露出红色「删除」抽屉；
 * 3. 添加面板支持联系人/群组、关键词，以及常见应用一键胶囊点选（免手输包名）。
 */
@Composable
fun RuleManageScreen(
    viewModel: RuleManageViewModel,
    currentLanguage: AppLanguage,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    val handleBack = {
        focusManager.clearFocus()
        onNavigateBack()
    }
    BackHandler(onBack = handleBack)

    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val uiState by viewModel.uiState.collectAsState()

    var isAddEditorOpen by rememberSaveable { mutableStateOf(false) }
    var revealedDeleteRuleId by rememberSaveable { mutableStateOf<Long?>(null) }
    var pendingReEnableAppRule by remember { mutableStateOf<InterceptRule?>(null) }

    fun triggerHaptic() {
        if (uiState.isHapticEnabled) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    val activeAccent = if (uiState.selectedActionTab == 0) MorandiRed else MorandiSlate

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // =====================================================================
        // 1. 极简单行顶栏：返回键 + 标题与启用数胶囊 + 右侧「+ 添加 / 收起」
        // =====================================================================
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(
                        width = 0.8.dp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f),
                        shape = CircleShape
                    )
                    .clickable(onClick = handleBack)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(modifier = Modifier.width(11.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = strings.ruleManageTitle,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )

                if (uiState.enabledTotalCount > 0) {
                    Spacer(modifier = Modifier.width(7.dp))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.09f))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = uiState.enabledTotalCount.toString(),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(activeAccent.copy(alpha = 0.12f))
                    .border(0.8.dp, activeAccent.copy(alpha = 0.34f), CircleShape)
                    .clickable {
                        triggerHaptic()
                        revealedDeleteRuleId = null
                        if (isAddEditorOpen) focusManager.clearFocus()
                        isAddEditorOpen = !isAddEditorOpen
                    }
                    .padding(horizontal = 12.dp, vertical = 5.5.dp)
            ) {
                Text(
                    text = if (isAddEditorOpen) strings.ruleBtnCloseAdd else strings.ruleBtnAddToggle,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                    fontWeight = FontWeight.Bold,
                    color = activeAccent
                )
            }
        }

        // =====================================================================
        // 2. 全局折叠门槛速调卡 + 双栏切换胶囊（★ 高优白名单 vs 🔕 静默黑名单）+ 可收折添加卡
        // =====================================================================
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ThresholdQuickCard(
                isAutoFoldNoise = uiState.isAutoFoldNoise,
                thresholdIndex = uiState.thresholdIndex,
                onAutoFoldChange = { enabled ->
                    triggerHaptic()
                    viewModel.setAutoFoldNoise(enabled)
                },
                onThresholdIndexChange = { index ->
                    triggerHaptic()
                    viewModel.setThresholdIndex(index)
                }
            )

            SegmentedPillRow(
                options = strings.ruleActionTabs,
                selectedIndex = uiState.selectedActionTab,
                onOptionSelected = { index ->
                    revealedDeleteRuleId = null
                    viewModel.selectActionTab(index)
                },
                optionColors = listOf(MorandiRed, MorandiSlate)
            )

            AnimatedVisibility(
                visible = isAddEditorOpen,
                enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
            ) {
                InlineAddRuleCard(
                    activeActionType = uiState.activeActionType,
                    appOptions = uiState.activeAppOptions,
                    accentColor = activeAccent,
                    currentLanguage = currentLanguage,
                    onSaveRule = { targetType, matchValue, displayLabel, scopePkg ->
                        triggerHaptic()
                        viewModel.addRule(
                            actionType = uiState.activeActionType,
                            targetType = targetType,
                            rawMatchValue = matchValue,
                            displayLabel = displayLabel,
                            scopePackageName = scopePkg,
                            onSaved = {
                                focusManager.clearFocus()
                                isAddEditorOpen = false
                                Toast.makeText(context, strings.ruleToastSaved, Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // =====================================================================
        // 3. 极简单行规则列表 / 空状态引导
        // =====================================================================
        if (!uiState.isLoading && uiState.visibleRules.isEmpty()) {
            val isWhitelistTab = (uiState.selectedActionTab == 0)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 34.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(activeAccent.copy(alpha = 0.09f))
                    ) {
                        Icon(
                            imageVector = if (isWhitelistTab) Icons.Outlined.StarBorder else Icons.Outlined.NotificationsOff,
                            contentDescription = null,
                            tint = activeAccent.copy(alpha = 0.72f),
                            modifier = Modifier.size(25.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (isWhitelistTab) strings.ruleEmptyWhitelistTitle else strings.ruleEmptyBlacklistTitle,
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f),
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = if (isWhitelistTab) strings.ruleEmptyWhitelistSub else strings.ruleEmptyBlacklistSub,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.2.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.70f),
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(8.5.dp)
            ) {
                items(
                    items = uiState.visibleRules,
                    key = { it.id }
                ) { rule ->
                    RuleSingleLineCard(
                        rule = rule,
                        accentColor = activeAccent,
                        currentLanguage = currentLanguage,
                        isDeleteRevealed = (revealedDeleteRuleId == rule.id),
                        onDeleteRevealChange = { revealed ->
                            if (revealed) {
                                triggerHaptic()
                                revealedDeleteRuleId = rule.id
                            } else if (revealedDeleteRuleId == rule.id) {
                                revealedDeleteRuleId = null
                            }
                        },
                        onToggleEnabled = { enabled ->
                            triggerHaptic()
                            if (enabled &&
                                rule.actionType == RuleActionType.BLACKLIST &&
                                rule.targetType == RuleTargetType.APP_PACKAGE
                            ) {
                                pendingReEnableAppRule = rule
                            } else {
                                viewModel.setRuleEnabled(rule.id, enabled)
                            }
                        },
                        onDeleteConfirmed = {
                            triggerHaptic()
                            revealedDeleteRuleId = null
                            val label = rule.displayLabel
                            viewModel.deleteRule(rule.id)
                            Toast.makeText(
                                context,
                                strings.ruleToastDeleted.replace("%s", label),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                }
            }
        }
    }

    pendingReEnableAppRule?.let { targetRule ->
        MuteEntireAppConfirmDialog(
            appDisplayName = targetRule.displayLabel,
            onDismiss = { pendingReEnableAppRule = null },
            onConfirmMuteWholeApp = {
                pendingReEnableAppRule = null
                viewModel.setRuleEnabled(targetRule.id, true)
            },
            onSelectMutePushOnly = null
        )
    }
}

@Composable
private fun ThresholdQuickCard(
    isAutoFoldNoise: Boolean,
    thresholdIndex: Int,
    onAutoFoldChange: (Boolean) -> Unit,
    onThresholdIndexChange: (Int) -> Unit
) {
    val strings = LocalAppStrings.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(
                width = 0.8.dp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f),
                shape = RoundedCornerShape(14.dp)
            )
            .padding(horizontal = 13.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Tune,
                    contentDescription = null,
                    tint = if (isAutoFoldNoise) MorandiGreen else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.60f),
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = strings.itemAutoFold,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.8.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            SecondarySwitch(
                checked = isAutoFoldNoise,
                onCheckedChange = onAutoFoldChange,
                modifier = Modifier.scale(0.80f)
            )
        }

        AnimatedVisibility(
            visible = isAutoFoldNoise,
            enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
            exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
        ) {
            val safeIndex = thresholdIndex.coerceIn(0, UserPreferenceSettings.MAX_THRESHOLD_INDEX)
            val activeDescription = strings.thresholdDescriptions.getOrElse(safeIndex) {
                strings.itemThresholdSub
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SegmentedPillRow(
                    options = strings.thresholdOptions,
                    selectedIndex = safeIndex,
                    onOptionSelected = onThresholdIndexChange,
                    optionColors = listOf(MorandiTeal, MorandiGreen, MorandiBlue, MorandiAmber)
                )
                Text(
                    text = "${strings.itemThreshold}：$activeDescription",
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 11.3.sp,
                        lineHeight = 15.8.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    modifier = Modifier.padding(horizontal = 3.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InlineAddRuleCard(
    activeActionType: RuleActionType,
    appOptions: List<PresetRuleAppOption>,
    accentColor: Color,
    currentLanguage: AppLanguage,
    onSaveRule: (
        targetType: RuleTargetType,
        matchValue: String,
        displayLabel: String,
        scopePackageName: String?
    ) -> Unit
) {
    val strings = LocalAppStrings.current
    val isWhitelistMode = (activeActionType == RuleActionType.WHITELIST)

    var selectedTargetIndex by rememberSaveable(activeActionType) { mutableIntStateOf(0) }
    var inputFieldValue by rememberSaveable(
        activeActionType,
        selectedTargetIndex,
        stateSaver = TextFieldValue.Saver
    ) {
        mutableStateOf(TextFieldValue(""))
    }
    val inputText = inputFieldValue.text
    var selectedPresetApp by remember(activeActionType, selectedTargetIndex) {
        mutableStateOf<PresetRuleAppOption?>(null)
    }
    var pendingAddMuteAppDraft by remember {
        mutableStateOf<Triple<String, String, String>?>(null)
    }

    val targetOptions = if (isWhitelistMode) {
        strings.ruleWhitelistTargetTabs
    } else {
        strings.ruleBlacklistTargetTabs
    }

    val targetOptionColors = if (isWhitelistMode) {
        listOf(MorandiGreen, MorandiPurple, MorandiAmber, MorandiBlue)
    } else {
        listOf(MorandiGreen, MorandiAmber, MorandiBlue)
    }

    val targetType = if (isWhitelistMode) {
        when (selectedTargetIndex) {
            0 -> RuleTargetType.SESSION_SOURCE
            1 -> RuleTargetType.FOCUS_TOPIC
            2 -> RuleTargetType.KEYWORD
            else -> RuleTargetType.APP_PACKAGE
        }
    } else {
        when (selectedTargetIndex) {
            0 -> RuleTargetType.SESSION_SOURCE
            1 -> RuleTargetType.KEYWORD
            else -> RuleTargetType.APP_PACKAGE
        }
    }

    val placeholder = when {
        targetType == RuleTargetType.SESSION_SOURCE -> strings.ruleInputPlaceholderContact
        targetType == RuleTargetType.FOCUS_TOPIC -> strings.ruleInputPlaceholderTopic
        targetType == RuleTargetType.KEYWORD && isWhitelistMode -> strings.ruleInputPlaceholderKeyword
        targetType == RuleTargetType.KEYWORD && !isWhitelistMode -> strings.ruleInputPlaceholderBlacklistKeyword
        else -> strings.ruleInputPlaceholderApp
    }

    val bottomHelperHint: String? = when {
        targetType == RuleTargetType.FOCUS_TOPIC -> strings.ruleHintTopicAiBoost
        targetType == RuleTargetType.KEYWORD && !isWhitelistMode -> strings.ruleHintMuteKeywordGuard
        else -> null
    }

    val isBlockedProtectedBlacklistPkg = !isWhitelistMode &&
        targetType == RuleTargetType.APP_PACKAGE &&
        inputText.trim().isNotEmpty() &&
        FeedAndServiceParser.isProtectedCommunicationPackage(inputText.trim())
    val canSave = inputText.trim().isNotEmpty() && !isBlockedProtectedBlacklistPkg

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(0.8.dp, accentColor.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
            .padding(horizontal = 13.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SegmentedPillRow(
            options = targetOptions,
            selectedIndex = selectedTargetIndex.coerceIn(0, targetOptions.lastIndex),
            onOptionSelected = { index ->
                selectedTargetIndex = index
            },
            optionColors = targetOptionColors
        )

        if (targetType == RuleTargetType.APP_PACKAGE) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                appOptions.forEach { appOption ->
                    val appLabel = if (currentLanguage == AppLanguage.ZH) appOption.labelZh else appOption.labelEn
                    val isSelected = selectedPresetApp?.packageName == appOption.packageName &&
                        inputText.trim() == appOption.packageName

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (isSelected) accentColor.copy(alpha = 0.16f)
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.06f)
                            )
                            .border(
                                width = 0.8.dp,
                                color = if (isSelected) accentColor.copy(alpha = 0.55f)
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f),
                                shape = CircleShape
                            )
                            .clickable {
                                selectedPresetApp = appOption
                                inputFieldValue = TextFieldValue(
                                    text = appOption.packageName,
                                    selection = TextRange(appOption.packageName.length)
                                )
                            }
                            .padding(horizontal = 9.5.dp, vertical = 4.5.dp)
                    ) {
                        NotificationAppLogo(
                            packageName = appOption.packageName,
                            tint = if (isSelected) accentColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                            size = 13.dp
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = appLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.2.sp),
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) accentColor else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f)
                        )
                    }
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.background)
                    .border(
                        width = 0.8.dp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 11.dp, vertical = 9.dp)
            ) {
                if (inputText.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.48f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = inputFieldValue,
                    onValueChange = { newValue ->
                        inputFieldValue = newValue
                        if (selectedPresetApp != null && newValue.text.trim() != selectedPresetApp?.packageName) {
                            selectedPresetApp = null
                        }
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.8.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(accentColor),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (canSave) accentColor
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.14f)
                    )
                    .clickable(enabled = canSave) {
                        val raw = inputText.trim()
                        val matchedPreset = (appOptions + PresetRuleAppOption.COMMON_APPS).firstOrNull {
                            it.packageName.equals(raw, ignoreCase = true)
                        }
                        val label = when {
                            targetType == RuleTargetType.APP_PACKAGE && matchedPreset != null -> {
                                if (currentLanguage == AppLanguage.ZH) matchedPreset.labelZh else matchedPreset.labelEn
                            }
                            else -> raw
                        }
                        val scopePkg = if (targetType == RuleTargetType.APP_PACKAGE) raw else null
                        if (!isWhitelistMode && targetType == RuleTargetType.APP_PACKAGE) {
                            pendingAddMuteAppDraft = Triple(raw, label, raw)
                        } else {
                            onSaveRule(targetType, raw, label, scopePkg)
                            inputFieldValue = TextFieldValue("")
                            selectedPresetApp = null
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 9.dp)
            ) {
                Text(
                    text = strings.ruleBtnSave,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.2.sp),
                    fontWeight = FontWeight.Bold,
                    color = if (canSave) Color.White else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.48f)
                )
            }
        }

        if (bottomHelperHint != null) {
            Text(
                text = bottomHelperHint,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.8.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f),
                modifier = Modifier.padding(horizontal = 2.dp)
            )
        }
    }

    pendingAddMuteAppDraft?.let { (rawPkg, resolvedLabel, scopePkg) ->
        MuteEntireAppConfirmDialog(
            appDisplayName = resolvedLabel,
            onDismiss = { pendingAddMuteAppDraft = null },
            onConfirmMuteWholeApp = {
                pendingAddMuteAppDraft = null
                onSaveRule(RuleTargetType.APP_PACKAGE, rawPkg, resolvedLabel, scopePkg)
                inputFieldValue = TextFieldValue("")
                selectedPresetApp = null
            },
            onSelectMutePushOnly = null
        )
    }
}

@Composable
private fun RuleSingleLineCard(
    rule: InterceptRule,
    accentColor: Color,
    currentLanguage: AppLanguage,
    isDeleteRevealed: Boolean,
    onDeleteRevealChange: (Boolean) -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onDeleteConfirmed: () -> Unit
) {
    val strings = LocalAppStrings.current
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val isDarkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    val deleteDrawerWidth = 72.dp
    val maxRevealPx = remember(density) { with(density) { deleteDrawerWidth.toPx() } }
    val offsetX = remember { Animatable(0f) }

    LaunchedEffect(isDeleteRevealed) {
        val target = if (isDeleteRevealed) -maxRevealPx else 0f
        if (offsetX.targetValue != target) {
            offsetX.animateTo(
                targetValue = target,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
            )
        }
    }

    val typeBadgeText = when (rule.targetType) {
        RuleTargetType.SESSION_SOURCE -> strings.ruleTargetShortBadges.getOrElse(0) { "会话" }
        RuleTargetType.FOCUS_TOPIC -> strings.ruleBadgeTopic
        RuleTargetType.KEYWORD -> {
            if (rule.actionType == RuleActionType.BLACKLIST) {
                strings.ruleBadgeMuteKeyword
            } else {
                strings.ruleBadgeWhitelistKeyword
            }
        }
        RuleTargetType.APP_PACKAGE -> strings.ruleTargetShortBadges.getOrElse(2) { "应用" }
    }

    // 关键词引号与圆形图标使用高辨识度的莫兰迪语义色：白名单鼠尾草绿（提权）、黑名单雾霾灰蓝（降权）
    val keywordQuoteAccent = if (rule.actionType == RuleActionType.WHITELIST) {
        if (isDarkSurface) MorandiGreen else Color(0xFF5A8F58)
    } else {
        if (isDarkSurface) MorandiBlue else MorandiBlueDark
    }

    val itemIconAccent = when (rule.targetType) {
        RuleTargetType.FOCUS_TOPIC -> MorandiPurple
        RuleTargetType.KEYWORD -> keywordQuoteAccent
        else -> accentColor
    }

    val contentAlpha = if (rule.isEnabled) 1f else 0.50f
    val cardShape = RoundedCornerShape(13.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
    ) {
        // 底层：左划露出的莫兰迪红「删除」抽屉
        if (offsetX.value < -2f || isDeleteRevealed) {
            Box(
                contentAlignment = Alignment.CenterEnd,
                modifier = Modifier
                    .matchParentSize()
                    .clip(cardShape)
                    .background(MorandiRed.copy(alpha = 0.15f))
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .width(deleteDrawerWidth)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(topEnd = 13.dp, bottomEnd = 13.dp))
                        .background(MorandiRed)
                        .clickable {
                            onDeleteRevealChange(false)
                            onDeleteConfirmed()
                        }
                ) {
                    Text(
                        text = strings.ruleBtnDeleteShort,
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.2.sp),
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }
        }

        // 顶层：极简单行卡片
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .fillMaxWidth()
                .clip(cardShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(
                    width = 0.8.dp,
                    color = if (rule.isEnabled) accentColor.copy(alpha = 0.22f)
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f),
                    shape = cardShape
                )
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { delta ->
                        coroutineScope.launch {
                            val next = (offsetX.value + delta).coerceIn(-maxRevealPx * 1.08f, 0f)
                            offsetX.snapTo(next)
                        }
                    },
                    onDragStopped = { velocity ->
                        val shouldReveal = offsetX.value < -maxRevealPx * 0.4f || velocity < -600f
                        onDeleteRevealChange(shouldReveal)
                        coroutineScope.launch {
                            offsetX.animateTo(
                                targetValue = if (shouldReveal) -maxRevealPx else 0f,
                                animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                            )
                        }
                    }
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {
                        if (isDeleteRevealed) onDeleteRevealChange(false)
                    }
                )
                .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
        ) {
            // 左侧圆角几何图标锚点
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(itemIconAccent.copy(alpha = if (rule.isEnabled) 0.13f else 0.06f))
            ) {
                val logoPkg = when {
                    rule.targetType == RuleTargetType.APP_PACKAGE -> rule.matchValue
                    !rule.scopePackageName.isNullOrBlank() -> rule.scopePackageName
                    else -> null
                }

                if (logoPkg != null) {
                    NotificationAppLogo(
                        packageName = logoPkg,
                        tint = itemIconAccent.copy(alpha = if (rule.isEnabled) 0.88f else 0.45f),
                        size = 16.dp
                    )
                } else {
                    val iconVec = when (rule.targetType) {
                        RuleTargetType.FOCUS_TOPIC -> Icons.Outlined.AutoAwesome
                        RuleTargetType.KEYWORD -> Icons.Outlined.FormatQuote
                        else -> Icons.Outlined.PersonOutline
                    }
                    val iconSize = if (rule.targetType == RuleTargetType.KEYWORD) 18.5.dp else 17.dp
                    Icon(
                        imageVector = iconVec,
                        contentDescription = null,
                        tint = itemIconAccent.copy(alpha = if (rule.isEnabled) 0.90f else 0.45f),
                        modifier = Modifier.size(iconSize)
                    )
                }
            }

            val isZhKeyword = (rule.targetType == RuleTargetType.KEYWORD && currentLanguage == AppLanguage.ZH)
            Spacer(modifier = Modifier.width(if (isZhKeyword) 7.dp else 11.dp))

            // 中间：单行规则标题（关键词使用显眼语义色直角引号包裹） + 极简微签
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                val primaryTextColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f * contentAlpha)

                val displayAnnotated: AnnotatedString = if (rule.targetType == RuleTargetType.KEYWORD) {
                    val (openQuote, closeQuote) = if (currentLanguage == AppLanguage.ZH) {
                        "「" to "」"
                    } else {
                        "“" to "”"
                    }
                    val quoteSpanStyle = SpanStyle(
                        color = keywordQuoteAccent.copy(alpha = if (rule.isEnabled) 0.96f else 0.48f),
                        fontSize = 15.8.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    buildAnnotatedString {
                        withStyle(quoteSpanStyle) { append(openQuote) }
                        withStyle(SpanStyle(color = primaryTextColor, fontWeight = FontWeight.SemiBold)) {
                            append(rule.displayLabel)
                        }
                        withStyle(quoteSpanStyle) { append(closeQuote) }
                    }
                } else {
                    AnnotatedString(rule.displayLabel)
                }

                Text(
                    text = displayAnnotated,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.2.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = primaryTextColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )

                Spacer(modifier = Modifier.width(if (isZhKeyword) 3.5.dp else 7.dp))

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.07f))
                        .padding(horizontal = 5.5.dp, vertical = 1.5.dp)
                ) {
                    Text(
                        text = typeBadgeText,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f * contentAlpha)
                    )
                }
            }

            Spacer(modifier = Modifier.width(6.dp))

            // 右侧：轻量启用/停用开关
            SecondarySwitch(
                checked = rule.isEnabled,
                onCheckedChange = onToggleEnabled,
                modifier = Modifier.scale(0.80f)
            )
        }
    }
}
