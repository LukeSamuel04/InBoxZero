package com.example.inboxzero.ui.screens.settings

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.inboxzero.BuildConfig
import com.example.inboxzero.InboxZeroApplication
import com.example.inboxzero.core.ai.config.AiEndpointChannel
import com.example.inboxzero.core.ai.config.AiEndpointConfig
import com.example.inboxzero.core.export.ExperimentDataExporter
import com.example.inboxzero.core.system.BackgroundKeepAliveHelper
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.experiment.ExperimentTelemetry
import com.example.inboxzero.experiment.UsageStatsCollector
import com.example.inboxzero.ui.components.settings.AiModelEndpointPanel
import com.example.inboxzero.ui.components.settings.SettingActionItem
import com.example.inboxzero.ui.components.settings.SettingCollapsibleCard
import com.example.inboxzero.ui.components.settings.SettingItemBase
import com.example.inboxzero.ui.components.settings.SettingItemDivider
import com.example.inboxzero.ui.components.settings.SettingSwitchItem
import com.example.inboxzero.ui.components.settings.colorForChannel
import com.example.inboxzero.ui.components.settings.formatChannelTabLabel
import com.example.inboxzero.ui.components.shared.dropdowns.SecondaryDropdown
import com.example.inboxzero.ui.theme.AppLanguage
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiAmber
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiGreen
import com.example.inboxzero.ui.theme.MorandiPurple
import com.example.inboxzero.ui.theme.MorandiRed
import com.example.inboxzero.ui.theme.MorandiTeal
import kotlinx.coroutines.launch

/**
 * InboxZero 实验控制与系统设置页 (Tab 2: Settings Screen)
 *
 * 四级黄金字阶与视觉架构：
 * - 页面主标题 (24sp Bold) + 副标题说明 + 版本胶囊；
 * - 五大内聚双行大折叠卡片 (16sp Bold 模块标题 + 左侧 40dp 莫兰迪图标锚点 + 右侧状态简述胶囊)；
 * - 内部子设置项 (14.5sp SemiBold 标题 + 12sp 柔和说明)。
 */
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    userPreferenceSettings: UserPreferenceSettings,
    isDarkModeEffective: Boolean,
    archivedSessionCount: Int = 0,
    enabledRuleCount: Int = 0,
    onOpenArchiveVault: () -> Unit = {},
    onOpenRuleManage: () -> Unit = {},
    onOpenCloudConsole: () -> Unit = {},
    onNavigateToInbox: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val strings = LocalAppStrings.current

    // 1. 持久化偏好与本机隧道动态模型状态订阅
    val aiUiState by viewModel.aiUiState.collectAsState()
    val currentLanguage by userPreferenceSettings.language.collectAsState()
    val fontScaleIndex by userPreferenceSettings.fontScaleIndex.collectAsState()
    val isUsageTrackingEnabled by userPreferenceSettings.isUsageTrackingEnabled.collectAsState()
    val isMessageListeningEnabled by userPreferenceSettings.isMessageListeningEnabled.collectAsState()
    val isAiEngineEnabled by userPreferenceSettings.isAiEngineEnabled.collectAsState()
    val isAutoFoldNoise by userPreferenceSettings.isAutoFoldNoise.collectAsState()
    val selectedThresholdIndex by userPreferenceSettings.thresholdIndex.collectAsState()
    val isHapticEnabled by userPreferenceSettings.isHapticEnabled.collectAsState()
    val isKeepAliveConfirmed by userPreferenceSettings.isKeepAliveGuideConfirmed.collectAsState()
    val isDebugAllChannels = aiUiState.isShowAllChannelsDebug

    // 2. 系统通知监听权限、屏幕使用时间统计权限与后台无限制耗电状态实时检测
    var isNotificationListenerEnabled by remember {
        mutableStateOf(checkNotificationListenerPermission(context))
    }
    var isUsageStatsGranted by remember {
        mutableStateOf(UsageStatsCollector.hasUsageStatsPermission(context))
    }
    var isBatteryUnrestricted by remember {
        mutableStateOf(BackgroundKeepAliveHelper.isIgnoringBatteryOptimizations(context))
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isNotificationListenerEnabled = checkNotificationListenerPermission(context)
                val nowUsageGranted = UsageStatsCollector.hasUsageStatsPermission(context)
                val newlyGrantedUsage = !isUsageStatsGranted && nowUsageGranted
                isUsageStatsGranted = nowUsageGranted
                if (newlyGrantedUsage) {
                    ExperimentTelemetry.onUsagePermissionGranted()
                }
                isBatteryUnrestricted = BackgroundKeepAliveHelper.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val batteryOptimizationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        isBatteryUnrestricted = BackgroundKeepAliveHelper.isIgnoringBatteryOptimizations(context)
    }

    // 3. 六大分区折叠展开状态（全部默认收起，保持页面清爽整洁）
    var isServiceExpanded by rememberSaveable { mutableStateOf(false) }
    var isStudyStageExpanded by rememberSaveable { mutableStateOf(false) }
    var isAiSectionExpanded by rememberSaveable { mutableStateOf(false) }
    var isFilteringExpanded by rememberSaveable { mutableStateOf(false) }
    var isAppearanceExpanded by rememberSaveable { mutableStateOf(false) }
    var isDataExpanded by rememberSaveable { mutableStateOf(false) }

    // 4. AI 当前展示模型简述同步与全量数据导出状态锁
    var activePreviewModel by rememberSaveable { mutableStateOf(aiUiState.selectedLocalModel) }
    var pendingStageSwitch by remember { mutableStateOf<Pair<StudyStagePreset, Int>?>(null) }
    var showClearConfirmDialog by remember { mutableStateOf(false) }
    var showDevModeConfirmDialog by remember { mutableStateOf(false) }
    var showKeepAliveGuideDialog by remember { mutableStateOf(false) }
    var isExportingStudyData by remember { mutableStateOf(false) }
    var isExportingRawData by remember { mutableStateOf(false) }

    LaunchedEffect(isDebugAllChannels) {
        if (!isDebugAllChannels) {
            showClearConfirmDialog = false
        }
    }

    val localNetworkPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        when (aiUiState.selectedChannel) {
            AiEndpointChannel.LAN_WIFI -> viewModel.scanOrRefreshLanModels(forceRadarScan = true)
            else -> viewModel.refreshLocalTunnelModels()
        }
    }

    val handleRefreshLocalModels = {
        if (aiUiState.selectedChannel == AiEndpointChannel.EMULATOR_DIRECT &&
            AiEndpointConfig.needsLocalNetworkRuntimePermission(context)
        ) {
            localNetworkPermissionLauncher.launch(AiEndpointConfig.PERMISSION_ACCESS_LOCAL_NETWORK)
        } else {
            viewModel.refreshLocalTunnelModels()
        }
    }

    val handleRefreshLanModels = {
        if (AiEndpointConfig.needsLocalNetworkRuntimePermission(context)) {
            localNetworkPermissionLauncher.launch(AiEndpointConfig.PERMISSION_ACCESS_LOCAL_NETWORK)
        } else {
            viewModel.scanOrRefreshLanModels(forceRadarScan = true)
        }
    }

    val languageOptions = remember { AppLanguage.entries.map { it.displayName } }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // =====================================================================
        // 顶部页头区 (Page Hero Header)
        // =====================================================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = strings.settingsPageTitle,
                    style = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp),
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = strings.settingsPageSubtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                )
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.08f))
                    .padding(horizontal = 9.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "v${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.80f)
                )
            }
        }

        // =====================================================================
        // 模块一：服务与权限（通知监听 + 屏幕使用时间统计 + 后台无限制耗电 + 自启动/卡片锁定指引 + 开发者模式）
        // =====================================================================
        val isCorePermissionsGranted = isNotificationListenerEnabled && isUsageStatsGranted
        val isAllKeepAliveReady = isBatteryUnrestricted && isKeepAliveConfirmed
        val serviceIconAccent = when {
            !isCorePermissionsGranted -> MorandiRed
            !isAllKeepAliveReady -> MorandiAmber
            else -> MorandiGreen
        }
        val serviceBadgeText = when {
            !isCorePermissionsGranted -> strings.statusUnauthorized
            !isAllKeepAliveReady -> strings.statusKeepAlivePending
            isDebugAllChannels -> strings.statusRunningDev
            else -> strings.statusRunning
        }
        val serviceBadgeColor = when {
            !isCorePermissionsGranted -> MorandiRed
            !isAllKeepAliveReady -> MorandiAmber
            isDebugAllChannels -> MorandiPurple
            else -> MorandiGreen
        }

        SettingCollapsibleCard(
            icon = Icons.Outlined.NotificationsActive,
            iconTint = serviceIconAccent,
            title = strings.sectionService,
            subtitle = strings.summaryServiceLeft,
            statusBadgeText = serviceBadgeText,
            statusBadgeColor = serviceBadgeColor,
            isExpanded = isServiceExpanded,
            onExpandChange = { isServiceExpanded = it }
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 1. 通知监听服务（核心必选：未开显示红底「去设置 ▸」，已开显示统一极简绿勾 ✓）
                SettingItemBase(
                    title = strings.itemNotificationService,
                    subtitle = if (isNotificationListenerEnabled) {
                        strings.itemNotificationServiceSubOn
                    } else {
                        strings.itemNotificationServiceSubOff
                    },
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    },
                    trailingContent = {
                        PermissionChecklistTrailing(
                            isReady = isNotificationListenerEnabled,
                            pendingAccent = MorandiRed,
                            actionLabel = strings.btnGoSetup
                        )
                    }
                )

                SettingItemDivider()

                // 2. 屏幕使用时间统计权限（核心必选：授权瞬间自动触发入组前历史基线回填）
                SettingItemBase(
                    title = strings.itemUsageStatsPermission,
                    subtitle = if (isUsageStatsGranted) {
                        strings.itemUsageStatsPermissionSubOn
                    } else {
                        strings.itemUsageStatsPermissionSubOff
                    },
                    onClick = {
                        runCatching {
                            context.startActivity(UsageStatsCollector.buildUsageAccessSettingsIntent(context))
                        }
                    },
                    trailingContent = {
                        PermissionChecklistTrailing(
                            isReady = isUsageStatsGranted,
                            pendingAccent = MorandiRed,
                            actionLabel = strings.btnGoSetup
                        )
                    }
                )

                SettingItemDivider()

                // 3. 后台无限制耗电（未开显示橙底「去设置 ▸」弹原生确认框，已开显示极简绿勾 ✓）
                SettingItemBase(
                    title = strings.itemBatteryUnrestricted,
                    subtitle = if (isBatteryUnrestricted) {
                        strings.itemBatteryUnrestrictedSubOn
                    } else {
                        strings.itemBatteryUnrestrictedSubOff
                    },
                    onClick = {
                        BackgroundKeepAliveHelper.launchBatteryOptimizationFlow(
                            context = context,
                            currentlyUnrestricted = isBatteryUnrestricted,
                            startForResult = { intent -> batteryOptimizationLauncher.launch(intent) }
                        )
                    },
                    trailingContent = {
                        PermissionChecklistTrailing(
                            isReady = isBatteryUnrestricted,
                            pendingAccent = MorandiAmber,
                            actionLabel = strings.btnGoSetup
                        )
                    }
                )

                SettingItemDivider()

                // 3. 分品牌自启动与多任务卡片加锁指引（未确认显示橙底「去设置 ▸」，已确认显示极简绿勾 ✓）
                SettingItemBase(
                    title = strings.itemKeepAliveGuide,
                    subtitle = if (isKeepAliveConfirmed) {
                        strings.itemKeepAliveGuideSubOn
                    } else {
                        strings.itemKeepAliveGuideSubOff
                    },
                    onClick = { showKeepAliveGuideDialog = true },
                    trailingContent = {
                        PermissionChecklistTrailing(
                            isReady = isKeepAliveConfirmed,
                            pendingAccent = MorandiAmber,
                            actionLabel = strings.btnGoSetup
                        )
                    }
                )

                SettingItemDivider()

                // 4. 开发者模式（统一收敛至服务与权限模块底部，避免实验数据导出区误触）
                SettingSwitchItem(
                    title = strings.itemDebugAllChannels,
                    subtitle = strings.itemDebugAllChannelsSub,
                    isChecked = isDebugAllChannels,
                    onCheckedChange = { nextEnabled ->
                        if (nextEnabled) {
                            showDevModeConfirmDialog = true
                        } else {
                            viewModel.setShowAllChannelsDebug(false)
                        }
                    }
                )
            }
        }

        // =====================================================================
        // 模块一B：实验阶段与功能模式（前端 A/B/C 阶段预设映射 -> 后端三项正交能力开关）
        // =====================================================================
        val activeStagePreset = StudyStagePreset.fromSwitches(
            usageTracking = isUsageTrackingEnabled,
            messageListening = isMessageListeningEnabled,
            aiEnabled = isAiEngineEnabled
        )
        val stageAccentColor = activeStagePreset?.accentColor() ?: MorandiPurple
        val stageBadgeText = activeStagePreset?.resolveBadge(strings) ?: strings.stageBadgeCustom
        val stageCardSubtitle = activeStagePreset?.resolveTitle(strings) ?: strings.summaryStudyStageSub

        SettingCollapsibleCard(
            icon = Icons.Outlined.Layers,
            iconTint = stageAccentColor,
            title = strings.sectionStudyStage,
            subtitle = stageCardSubtitle,
            statusBadgeText = stageBadgeText,
            statusBadgeColor = stageAccentColor,
            isExpanded = isStudyStageExpanded,
            onExpandChange = { isStudyStageExpanded = it }
        ) {
            StudyStagePresetPanel(
                isUsageTrackingEnabled = isUsageTrackingEnabled,
                isMessageListeningEnabled = isMessageListeningEnabled,
                isAiEngineEnabled = isAiEngineEnabled,
                isDeveloperMode = isDebugAllChannels,
                onSelectStagePreset = { targetPreset ->
                    coroutineScope.launch {
                        val app = context.applicationContext as? InboxZeroApplication
                        val unarchivedCount = if (isMessageListeningEnabled && targetPreset.messageListening) {
                            app?.repository?.countActiveUnarchivedSessions() ?: 0
                        } else {
                            0
                        }
                        pendingStageSwitch = targetPreset to unarchivedCount
                    }
                },
                onRawUsageTrackingChange = { next ->
                    userPreferenceSettings.setUsageTrackingEnabled(next)
                },
                onRawMessageListeningChange = { next ->
                    userPreferenceSettings.setMessageListeningEnabled(next)
                },
                onRawAiEngineChange = { next ->
                    userPreferenceSettings.setAiEngineEnabled(next)
                }
            )
        }

        // =====================================================================
        // 模块二：AI 推理与模型连接工作台
        // =====================================================================
        val aiSubtitle = if (isAiEngineEnabled) {
            "${strings.summaryAiLeftOn} · ${shortenModelDisplayName(activePreviewModel)}"
        } else {
            strings.aiSummaryLeftStandby
        }
        val aiBadge = if (isAiEngineEnabled) {
            formatChannelTabLabel(
                channel = aiUiState.selectedChannel,
                strings = strings,
                compact = false
            )
        } else {
            strings.aiSummaryRightStandby
        }

        val activeChannelColor = colorForChannel(
            channel = aiUiState.selectedChannel,
            isFourTabMode = aiUiState.visibleChannels.size >= 4
        )

        SettingCollapsibleCard(
            icon = Icons.Outlined.AutoAwesome,
            iconTint = if (isAiEngineEnabled) activeChannelColor else MorandiTeal,
            title = strings.sectionAiEngine,
            subtitle = aiSubtitle,
            statusBadgeText = aiBadge,
            statusBadgeColor = if (isAiEngineEnabled) activeChannelColor else MorandiTeal,
            isExpanded = isAiSectionExpanded,
            onExpandChange = { isAiSectionExpanded = it }
        ) {
            AiModelEndpointPanel(
                isAiEngineEnabled = isAiEngineEnabled,
                onAiEngineEnabledChange = { userPreferenceSettings.setAiEngineEnabled(it) },
                visibleChannels = aiUiState.visibleChannels,
                selectedChannel = aiUiState.selectedChannel,
                onChannelSelected = { viewModel.selectEndpointChannel(it) },
                localScanState = aiUiState.localScanState,
                localAvailableModels = aiUiState.localAvailableModels,
                selectedLocalModel = aiUiState.selectedLocalModel,
                onRefreshLocalModels = handleRefreshLocalModels,
                onLocalModelSelected = { chosenModel ->
                    viewModel.selectLocalModel(chosenModel)
                },
                lanScanState = aiUiState.lanScanState,
                lanDiscoveredDisplayHosts = aiUiState.lanDiscoveredDisplayHosts,
                activeLanDisplayHost = aiUiState.activeLanDisplayHost,
                lanLastLatencyMs = aiUiState.lanLastLatencyMs,
                lanManualConnectFailed = aiUiState.lanManualConnectFailed,
                lanAvailableModels = aiUiState.lanAvailableModels,
                selectedLanModel = aiUiState.selectedLanModel,
                onRefreshLanModels = handleRefreshLanModels,
                onConnectManualLanHost = { rawHost, onConnected ->
                    viewModel.connectManualLanHost(rawHost, onConnected)
                },
                onSelectDiscoveredLanHost = { viewModel.selectDiscoveredLanHost(it) },
                onLanModelSelected = { viewModel.selectLanModel(it) },
                cloudProfiles = aiUiState.cloudProfiles,
                activeCloudProfile = aiUiState.activeCloudProfile,
                onCloudProfileSelected = { viewModel.selectActiveCloudProfile(it) },
                onCheckCloudHealth = { viewModel.checkActiveCloudHealth() },
                onOpenCloudConsole = onOpenCloudConsole,
                offlineFallbackMode = aiUiState.offlineFallbackMode,
                onOfflineFallbackModeChange = { viewModel.setOfflineFallbackMode(it) },
                degradedRecoveryWindow = aiUiState.degradedRecoveryWindow,
                onDegradedRecoveryWindowChange = { viewModel.setDegradedRecoveryWindow(it) },
                degradedRecoveryBatchLimit = aiUiState.degradedRecoveryBatchLimit,
                onDegradedRecoveryBatchLimitChange = { viewModel.setDegradedRecoveryBatchLimit(it) },
                onActivePreviewModelChange = { activePreviewModel = it },
                isHapticEnabled = isHapticEnabled
            )
        }

        // =====================================================================
        // 模块三：降噪过滤策略
        // =====================================================================
        val isFilteringInteractive = isMessageListeningEnabled && isAiEngineEnabled
        val currentThresholdText = strings.thresholdOptions.getOrElse(selectedThresholdIndex) {
            strings.thresholdOptions.getOrElse(1) { strings.thresholdOptions.first() }
        }
        val currentThresholdDescription = strings.thresholdDescriptions.getOrElse(selectedThresholdIndex) {
            strings.itemThresholdSub
        }
        val filteringBadge = if (isFilteringInteractive && isAutoFoldNoise) {
            currentThresholdText
        } else {
            strings.summaryFilteringOff
        }

        SettingCollapsibleCard(
            icon = Icons.Outlined.Tune,
            iconTint = MorandiGreen,
            title = strings.sectionFiltering,
            subtitle = strings.summaryFilteringLeft,
            statusBadgeText = filteringBadge,
            statusBadgeColor = if (isFilteringInteractive && isAutoFoldNoise) {
                MorandiGreen
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            isExpanded = isFilteringExpanded,
            onExpandChange = { isFilteringExpanded = it }
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingSwitchItem(
                    title = strings.itemAutoFold,
                    subtitle = strings.itemAutoFoldSub,
                    isChecked = isAutoFoldNoise,
                    onCheckedChange = { userPreferenceSettings.setAutoFoldNoise(it) },
                    enabled = isFilteringInteractive
                )

                SettingItemDivider()

                SettingItemBase(
                    title = strings.itemThreshold,
                    subtitle = currentThresholdDescription,
                    enabled = isFilteringInteractive && isAutoFoldNoise,
                    trailingContent = {
                        SecondaryDropdown(
                            options = strings.thresholdOptions,
                            selectedOption = currentThresholdText,
                            enabled = isFilteringInteractive && isAutoFoldNoise,
                            onOptionSelected = { selectedText ->
                                val newIndex = strings.thresholdOptions.indexOf(selectedText)
                                if (newIndex != -1) {
                                    userPreferenceSettings.setThresholdIndex(newIndex)
                                }
                            }
                        )
                    }
                )

                SettingItemDivider()

                val ruleSubText = if (enabledRuleCount > 0) {
                    strings.itemPriorityRulesSub.replace("%d", enabledRuleCount.toString())
                } else {
                    strings.itemPriorityRulesSubEmpty
                }

                SettingItemBase(
                    title = strings.itemPriorityRules,
                    subtitle = ruleSubText,
                    enabled = isFilteringInteractive,
                    onClick = if (isFilteringInteractive) onOpenRuleManage else null,
                    trailingContent = {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.07f))
                                .border(
                                    0.8.dp,
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.22f),
                                    RoundedCornerShape(7.dp)
                                )
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = strings.btnManageRulesShort,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                )
            }
        }

        // =====================================================================
        // 模块四：外观与无障碍
        // =====================================================================
        val themeShortLabel = if (isDarkModeEffective) strings.summaryThemeDark else strings.summaryThemeLight
        val scaleShortLabel = strings.fontScaleShortLabels.getOrElse(fontScaleIndex) { "1.0x" }

        SettingCollapsibleCard(
            icon = Icons.Outlined.Palette,
            iconTint = MorandiPurple,
            title = strings.sectionAppearance,
            subtitle = "${currentLanguage.displayName} · $themeShortLabel · $scaleShortLabel",
            statusBadgeText = "$themeShortLabel · $scaleShortLabel",
            statusBadgeColor = MorandiPurple,
            isExpanded = isAppearanceExpanded,
            onExpandChange = { isAppearanceExpanded = it }
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingItemBase(
                    title = strings.itemLanguage,
                    subtitle = strings.itemLanguageSub,
                    trailingContent = {
                        SecondaryDropdown(
                            options = languageOptions,
                            selectedOption = currentLanguage.displayName,
                            onOptionSelected = { selectedName ->
                                userPreferenceSettings.setLanguage(AppLanguage.fromDisplayName(selectedName))
                            }
                        )
                    }
                )

                SettingItemDivider()

                SettingSwitchItem(
                    title = strings.itemDarkMode,
                    subtitle = strings.itemDarkModeSub,
                    isChecked = isDarkModeEffective,
                    onCheckedChange = { userPreferenceSettings.setDarkMode(it) },
                    usePrimarySwitch = true,
                    thumbIcon = if (isDarkModeEffective) Icons.Filled.DarkMode else Icons.Filled.LightMode
                )

                SettingItemDivider()

                SettingItemBase(
                    title = strings.itemFontScale,
                    subtitle = strings.itemFontScaleSub,
                    trailingContent = {
                        val currentFontText = strings.fontScaleOptions.getOrElse(fontScaleIndex) {
                            strings.fontScaleOptions.first()
                        }
                        SecondaryDropdown(
                            options = strings.fontScaleOptions,
                            selectedOption = currentFontText,
                            onOptionSelected = { selectedText ->
                                val newIndex = strings.fontScaleOptions.indexOf(selectedText)
                                if (newIndex != -1) {
                                    userPreferenceSettings.setFontScaleIndex(newIndex)
                                }
                            }
                        )
                    }
                )

                SettingItemDivider()

                SettingSwitchItem(
                    title = strings.itemHaptic,
                    subtitle = strings.itemHapticSub,
                    isChecked = isHapticEnabled,
                    onCheckedChange = { userPreferenceSettings.setHapticEnabled(it) }
                )
            }
        }

        // =====================================================================
        // 模块五：实验数据与存储（默认仅保留纯净脱敏导出；开发者模式开启后展开明文排障包入口）
        // =====================================================================
        SettingCollapsibleCard(
            icon = Icons.Outlined.Storage,
            iconTint = MorandiAmber,
            title = strings.sectionData,
            subtitle = strings.summaryDataLeft,
            statusBadgeText = if (isDebugAllChannels) {
                strings.summaryDataRightDebug
            } else {
                strings.summaryDataRight
            },
            statusBadgeColor = if (isDebugAllChannels) MorandiPurple else MorandiAmber,
            isExpanded = isDataExpanded,
            onExpandChange = { isDataExpanded = it }
        ) {
            val canAccessArchiveVault = isMessageListeningEnabled || isDebugAllChannels
            val archiveSubText = if (!canAccessArchiveVault) {
                strings.archiveVaultLockedWhenListeningOff
            } else if (archivedSessionCount > 0) {
                strings.itemArchiveVaultSub.replace("%d", archivedSessionCount.toString())
            } else {
                strings.itemArchiveVaultSubEmpty
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                SettingItemBase(
                    title = strings.itemArchiveVault,
                    subtitle = archiveSubText,
                    enabled = canAccessArchiveVault,
                    onClick = if (canAccessArchiveVault) onOpenArchiveVault else null,
                    trailingContent = {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.07f))
                                .border(
                                    0.8.dp,
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.22f),
                                    RoundedCornerShape(7.dp)
                                )
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = strings.btnOpenArchiveVaultShort,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                )

                SettingItemDivider()

                // 正式实验默认入口：100% 脱敏加盐导出（零原文、零摘要、零提取码、零 SQLite 快照）
                SettingItemBase(
                    title = strings.itemExportStudyCsv,
                    subtitle = strings.itemExportStudyCsvSub,
                    onClick = {
                        if (isExportingStudyData || isExportingRawData) return@SettingItemBase
                        isExportingStudyData = true
                        coroutineScope.launch {
                            try {
                                val archive = ExperimentDataExporter.exportStudyAnonymizedZip(context)
                                val okMsg = String.format(
                                    java.util.Locale.getDefault(),
                                    strings.toastExportStudyReadyTemplate,
                                    archive.totalMessages
                                )
                                Toast.makeText(context, okMsg, Toast.LENGTH_SHORT).show()
                                val chooserIntent = ExperimentDataExporter.createShareChooserIntent(
                                    context = context,
                                    archive = archive,
                                    chooserTitle = strings.exportStudyShareChooserTitle
                                )
                                context.startActivity(chooserIntent)
                            } catch (e: Exception) {
                                val errMsg = String.format(
                                    java.util.Locale.getDefault(),
                                    strings.toastExportFailedTemplate,
                                    e.message ?: "Unknown error"
                                )
                                Toast.makeText(context, errMsg, Toast.LENGTH_LONG).show()
                            } finally {
                                isExportingStudyData = false
                            }
                        }
                    },
                    trailingContent = {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(
                                    MorandiGreen.copy(alpha = if (isExportingStudyData) 0.08f else 0.14f)
                                )
                                .border(
                                    0.8.dp,
                                    MorandiGreen.copy(alpha = if (isExportingStudyData) 0.24f else 0.48f),
                                    RoundedCornerShape(7.dp)
                                )
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = if (isExportingStudyData) {
                                    strings.exportBtnBuildingShort
                                } else {
                                    strings.exportStudyBtnActionShort
                                },
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                                fontWeight = FontWeight.Bold,
                                color = if (isExportingStudyData) {
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                                } else {
                                    MorandiGreen
                                }
                            )
                        }
                    }
                )

                AnimatedVisibility(visible = isDebugAllChannels) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingItemDivider()

                        SettingItemBase(
                            title = strings.itemExportCsv,
                            subtitle = strings.itemExportCsvSub,
                            onClick = {
                                if (!isDebugAllChannels || isExportingRawData || isExportingStudyData) {
                                    return@SettingItemBase
                                }
                                isExportingRawData = true
                                coroutineScope.launch {
                                    try {
                                        val archive = ExperimentDataExporter.exportDiagnosticZip(context)
                                        val okMsg = String.format(
                                            java.util.Locale.getDefault(),
                                            strings.toastExportReadyTemplate,
                                            archive.totalMessages,
                                            archive.totalRawLogs
                                        )
                                        Toast.makeText(context, okMsg, Toast.LENGTH_SHORT).show()
                                        val chooserIntent = ExperimentDataExporter.createShareChooserIntent(
                                            context = context,
                                            archive = archive,
                                            chooserTitle = strings.exportShareChooserTitle
                                        )
                                        context.startActivity(chooserIntent)
                                    } catch (e: Exception) {
                                        val errMsg = String.format(
                                            java.util.Locale.getDefault(),
                                            strings.toastExportFailedTemplate,
                                            e.message ?: "Unknown error"
                                        )
                                        Toast.makeText(context, errMsg, Toast.LENGTH_LONG).show()
                                    } finally {
                                        isExportingRawData = false
                                    }
                                }
                            },
                            trailingContent = {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(
                                            MorandiAmber.copy(alpha = if (isExportingRawData) 0.08f else 0.14f)
                                        )
                                        .border(
                                            0.8.dp,
                                            MorandiAmber.copy(alpha = if (isExportingRawData) 0.22f else 0.42f),
                                            RoundedCornerShape(7.dp)
                                        )
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = if (isExportingRawData) {
                                            strings.exportBtnBuildingShort
                                        } else {
                                            strings.exportBtnActionShort
                                        },
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface.copy(
                                            alpha = if (isExportingRawData) 0.55f else 0.88f
                                        )
                                    )
                                }
                            }
                        )

                        SettingItemDivider()

                        SettingActionItem(
                            title = strings.itemClearDb,
                            subtitle = strings.itemClearDbSub,
                            titleColor = MaterialTheme.colorScheme.error,
                            onClick = {
                                if (isDebugAllChannels) {
                                    showClearConfirmDialog = true
                                }
                            }
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(96.dp))
    }

    pendingStageSwitch?.let { (targetPreset, unarchivedCount) ->
        val stageTitle = targetPreset.resolveTitle(strings)
        val stageDesc = targetPreset.resolveSubtitle(strings)
        val promptTriageFirst = targetPreset.messageListening && unarchivedCount > 0
        val bodyText = when {
            promptTriageFirst && targetPreset.aiEnabled -> String.format(
                java.util.Locale.getDefault(),
                strings.dialogStageSwitchBodyTemplate,
                stageDesc,
                unarchivedCount
            )
            promptTriageFirst && !targetPreset.aiEnabled -> String.format(
                java.util.Locale.getDefault(),
                strings.dialogStageSwitchToBaselineBodyTemplate,
                stageDesc,
                unarchivedCount
            )
            else -> String.format(
                java.util.Locale.getDefault(),
                strings.dialogStageSwitchBodyCleanTemplate,
                stageDesc
            )
        }

        AlertDialog(
            onDismissRequest = { pendingStageSwitch = null },
            shape = RoundedCornerShape(20.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    text = String.format(
                        java.util.Locale.getDefault(),
                        strings.dialogStageSwitchTitleTemplate,
                        stageTitle
                    ),
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Text(
                    text = bodyText,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.3.sp, lineHeight = 19.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingStageSwitch = null
                        userPreferenceSettings.applyCapabilitySwitches(
                            usageTracking = targetPreset.usageTracking,
                            messageListening = targetPreset.messageListening,
                            aiEnabled = targetPreset.aiEnabled,
                            trigger = "STAGE_PRESET_${targetPreset.name}"
                        )
                        val okMsg = String.format(
                            java.util.Locale.getDefault(),
                            strings.toastStageSwitchedTemplate,
                            stageTitle
                        )
                        Toast.makeText(context, okMsg, Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Text(
                        text = strings.dialogStageSwitchConfirm,
                        color = targetPreset.accentColor(),
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        val shouldGoTriageOnBoard = promptTriageFirst
                        pendingStageSwitch = null
                        if (shouldGoTriageOnBoard) {
                            onNavigateToInbox()
                        }
                    }
                ) {
                    Text(
                        text = if (promptTriageFirst) {
                            strings.dialogStageSwitchGoTriage
                        } else {
                            strings.dialogCancel
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )
    }

    if (showKeepAliveGuideDialog) {
        val detectedVendor = remember { BackgroundKeepAliveHelper.resolveVendor() }
        val vendorIdx = detectedVendor.ordinal
        val vendorName = strings.keepAliveVendorNames.getOrElse(vendorIdx) {
            strings.keepAliveVendorNames.last()
        }
        val step1Tip = strings.keepAliveVendorStep1Tips.getOrElse(vendorIdx) {
            strings.keepAliveVendorStep1Tips.last()
        }
        val step2Tip = strings.keepAliveVendorStep2Tips.getOrElse(vendorIdx) {
            strings.keepAliveVendorStep2Tips.last()
        }

        AlertDialog(
            onDismissRequest = { showKeepAliveGuideDialog = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    text = String.format(
                        java.util.Locale.getDefault(),
                        strings.dialogKeepAliveTitleTemplate,
                        vendorName
                    ),
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = strings.dialogKeepAliveIntro,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // 步骤 1：厂商启动管理一键直达
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.06f))
                            .padding(11.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = strings.dialogKeepAliveStep1Title,
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = step1Tip,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Box(
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MorandiBlue.copy(alpha = 0.14f))
                                .border(0.8.dp, MorandiBlue.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                .clickable {
                                    BackgroundKeepAliveHelper.openOemStartupOrAppDetails(
                                        context = context,
                                        vendor = detectedVendor
                                    )
                                }
                                .padding(horizontal = 11.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = strings.dialogKeepAliveStep1Btn,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                                fontWeight = FontWeight.Bold,
                                color = MorandiBlue
                            )
                        }
                    }

                    // 步骤 2：多任务卡片下拉/长按上锁手势指引
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.06f))
                            .padding(11.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = strings.dialogKeepAliveStep2Title,
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = step2Tip,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                if (!isKeepAliveConfirmed) {
                    TextButton(
                        onClick = {
                            userPreferenceSettings.setKeepAliveGuideConfirmed(true)
                            showKeepAliveGuideDialog = false
                        }
                    ) {
                        Text(
                            text = strings.dialogKeepAliveBtnMarkDone,
                            color = MorandiGreen,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    TextButton(onClick = { showKeepAliveGuideDialog = false }) {
                        Text(
                            text = strings.dialogKeepAliveBtnClose,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            },
            dismissButton = {
                if (!isKeepAliveConfirmed) {
                    TextButton(onClick = { showKeepAliveGuideDialog = false }) {
                        Text(
                            text = strings.dialogKeepAliveBtnClose,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    TextButton(
                        onClick = {
                            userPreferenceSettings.setKeepAliveGuideConfirmed(false)
                            showKeepAliveGuideDialog = false
                        }
                    ) {
                        Text(
                            text = strings.dialogKeepAliveBtnResetMark,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        )
    }

    if (showDevModeConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDevModeConfirmDialog = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    text = strings.dialogDevModeTitle,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Text(
                    text = strings.dialogDevModeMessage,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDevModeConfirmDialog = false
                        viewModel.setShowAllChannelsDebug(true)
                    }
                ) {
                    Text(
                        text = strings.dialogDevModeConfirm,
                        color = MorandiPurple,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDevModeConfirmDialog = false }) {
                    Text(
                        text = strings.dialogDevModeCancel,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        )
    }

    if (isDebugAllChannels && showClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    text = strings.dialogClearTitle,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Text(
                    text = strings.dialogClearMessage,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirmDialog = false
                        if (!isDebugAllChannels) return@TextButton
                        coroutineScope.launch {
                            val app = context.applicationContext as? InboxZeroApplication
                            app?.repository?.clearAllMessages()
                            Toast.makeText(context, strings.toastDbCleared, Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text(
                        text = strings.dialogConfirm,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmDialog = false }) {
                    Text(
                        text = strings.dialogCancel,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        )
    }
}

@Composable
private fun PermissionChecklistTrailing(
    isReady: Boolean,
    pendingAccent: Color,
    actionLabel: String
) {
    if (isReady) {
        Box(
            modifier = Modifier
                .padding(end = 4.dp)
                .size(25.dp)
                .clip(CircleShape)
                .background(MorandiGreen.copy(alpha = 0.16f))
                .border(1.dp, MorandiGreen.copy(alpha = 0.48f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = MorandiGreen,
                modifier = Modifier.size(15.5.dp)
            )
        }
    } else {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(pendingAccent.copy(alpha = 0.14f))
                .border(0.8.dp, pendingAccent.copy(alpha = 0.50f), RoundedCornerShape(7.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                fontWeight = FontWeight.Bold,
                color = pendingAccent
            )
        }
    }
}

private fun shortenModelDisplayName(rawModel: String): String {
    val clean = rawModel.substringAfterLast('/').trim()
    return if (clean.length > 20) clean.take(18) + "…" else clean
}

private fun checkNotificationListenerPermission(context: Context): Boolean {
    val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
    return flat != null && flat.contains(context.packageName)
}
