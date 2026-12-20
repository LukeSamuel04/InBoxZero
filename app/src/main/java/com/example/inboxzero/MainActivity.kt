package com.example.inboxzero

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.example.inboxzero.core.ai.config.AiEndpointChannel
import com.example.inboxzero.core.ai.config.AiEndpointConfig
import com.example.inboxzero.core.notificationlistening.service.NotificationInterceptService
import com.example.inboxzero.experiment.ExperimentDatabase
import com.example.inboxzero.experiment.ExperimentTelemetry
import com.example.inboxzero.ui.navigation.MainScaffold
import com.example.inboxzero.ui.screens.analytics.AnalyticsScreen
import com.example.inboxzero.ui.screens.analytics.AnalyticsViewModel
import com.example.inboxzero.ui.screens.archive.ArchiveVaultScreen
import com.example.inboxzero.ui.screens.archive.ArchiveVaultViewModel
import com.example.inboxzero.ui.screens.inbox.InboxScreen
import com.example.inboxzero.ui.screens.inbox.InboxViewModel
import com.example.inboxzero.ui.screens.settings.CloudApiConsoleScreen
import com.example.inboxzero.ui.screens.settings.SettingsScreen
import com.example.inboxzero.ui.screens.settings.SettingsViewModel
import com.example.inboxzero.ui.screens.settings.rules.RuleManageScreen
import com.example.inboxzero.ui.screens.settings.rules.RuleManageViewModel
import com.example.inboxzero.ui.theme.InboxZeroTheme

class MainActivity : ComponentActivity() {

    private val inboxViewModel: InboxViewModel by viewModels {
        val app = application as InboxZeroApplication
        InboxViewModel.provideFactory(
            repository = app.repository,
            userPreferenceSettings = app.userPreferenceSettings,
            ruleRepository = app.ruleRepository
        )
    }

    private val analyticsViewModel: AnalyticsViewModel by viewModels {
        val app = application as InboxZeroApplication
        AnalyticsViewModel.provideFactory(
            appContext = app,
            repository = app.repository,
            experimentEventDao = ExperimentDatabase.getDatabase(app).experimentEventDao(),
            userPreferenceSettings = app.userPreferenceSettings
        )
    }

    private val archiveVaultViewModel: ArchiveVaultViewModel by viewModels {
        val app = application as InboxZeroApplication
        ArchiveVaultViewModel.provideFactory(
            repository = app.repository,
            userPreferenceSettings = app.userPreferenceSettings
        )
    }

    private val ruleManageViewModel: RuleManageViewModel by viewModels {
        val app = application as InboxZeroApplication
        RuleManageViewModel.provideFactory(
            ruleRepository = app.ruleRepository,
            userPreferenceSettings = app.userPreferenceSettings,
            messageRepository = app.repository
        )
    }

    private val settingsViewModel: SettingsViewModel by viewModels {
        val app = application as InboxZeroApplication
        SettingsViewModel.provideFactory(
            userPreferenceSettings = app.userPreferenceSettings,
            aiAnalysisCoordinator = app.aiAnalysisCoordinator,
            probeClient = app.aiAnalysisCoordinator.sharedClient
        )
    }

    override fun onResume() {
        super.onResume()
        NotificationInterceptService.ensureBoundIfPermitted(this)
        (application as InboxZeroApplication).aiAnalysisCoordinator.onAppForegrounded()
        ExperimentTelemetry.recordHealthEvent("APP_FOREGROUND")
        ExperimentTelemetry.triggerPiggybackUsageSync("activity_resume")
    }

    override fun onStop() {
        super.onStop()
        ExperimentTelemetry.triggerPiggybackUsageSync("activity_stop")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as InboxZeroApplication
        val userPreferenceSettings = app.userPreferenceSettings
        val repository = app.repository

        setContent {
            val systemDark = isSystemInDarkTheme()

            val savedDarkMode by userPreferenceSettings.isDarkMode.collectAsState()
            val fontScaleIndex by userPreferenceSettings.fontScaleIndex.collectAsState()
            val currentLanguage by userPreferenceSettings.language.collectAsState()
            val isMessageListeningEnabled by userPreferenceSettings.isMessageListeningEnabled.collectAsState()
            val isAiEngineEnabled by userPreferenceSettings.isAiEngineEnabled.collectAsState()
            val selectedChannel by userPreferenceSettings.selectedEndpointChannel.collectAsState()
            val settingsAiUiState by settingsViewModel.aiUiState.collectAsState()
            val archivedSessionCount by repository.getArchivedSessionCount().collectAsState(initial = 0)

            var isCloudConsoleOpen by rememberSaveable { mutableStateOf(false) }
            var isArchiveVaultOpen by rememberSaveable { mutableStateOf(false) }
            var isRuleManageOpen by rememberSaveable { mutableStateOf(false) }

            LaunchedEffect(isMessageListeningEnabled, isAiEngineEnabled, settingsAiUiState.isShowAllChannelsDebug) {
                if (!isMessageListeningEnabled && !settingsAiUiState.isShowAllChannelsDebug) {
                    isArchiveVaultOpen = false
                }
                if (!isAiEngineEnabled || !isMessageListeningEnabled) {
                    isRuleManageOpen = false
                }
            }

            // Android 17 (API 37+) 模拟器直连 10.0.2.2 与局域网 Wi-Fi 扫描需要申请本地网络运行时权限
            val localNetworkPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) {
                    if (selectedChannel == AiEndpointChannel.LAN_WIFI) {
                        settingsViewModel.scanOrRefreshLanModels(forceRadarScan = false)
                    } else {
                        settingsViewModel.refreshLocalTunnelModels()
                    }
                }
            }

            LaunchedEffect(isAiEngineEnabled, selectedChannel) {
                val requiresLocalSubnet = selectedChannel == AiEndpointChannel.EMULATOR_DIRECT ||
                    selectedChannel == AiEndpointChannel.LAN_WIFI
                if (isAiEngineEnabled &&
                    requiresLocalSubnet &&
                    AiEndpointConfig.needsLocalNetworkRuntimePermission(this@MainActivity)
                ) {
                    localNetworkPermissionLauncher.launch(AiEndpointConfig.PERMISSION_ACCESS_LOCAL_NETWORK)
                }
            }

            val isDarkModeEffective = savedDarkMode ?: systemDark

            val (fontScale, isBoldText) = when (fontScaleIndex) {
                1 -> 1.2f to true
                2 -> 1.35f to true
                else -> 1.0f to false
            }

            InboxZeroTheme(
                darkTheme = isDarkModeEffective,
                fontScale = fontScale,
                boldText = isBoldText,
                language = currentLanguage
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        MainScaffold(
                            inboxPageContent = { isInboxPageCurrent ->
                                InboxScreen(
                                    viewModel = inboxViewModel,
                                    isInboxVisible = isInboxPageCurrent &&
                                        !isCloudConsoleOpen &&
                                        !isArchiveVaultOpen &&
                                        !isRuleManageOpen,
                                    archivedSessionCount = archivedSessionCount,
                                    onOpenRuleManage = { isRuleManageOpen = true },
                                    onOpenArchiveVault = { isArchiveVaultOpen = true }
                                )
                            },
                            analyticsPageContent = { isAnalyticsPageCurrent ->
                                AnalyticsScreen(
                                    viewModel = analyticsViewModel,
                                    isAnalyticsVisible = isAnalyticsPageCurrent &&
                                        !isCloudConsoleOpen &&
                                        !isArchiveVaultOpen &&
                                        !isRuleManageOpen
                                )
                            },
                            settingsPageContent = { navigateToInbox ->
                                SettingsScreen(
                                    viewModel = settingsViewModel,
                                    userPreferenceSettings = userPreferenceSettings,
                                    isDarkModeEffective = isDarkModeEffective,
                                    archivedSessionCount = archivedSessionCount,
                                    onOpenArchiveVault = {
                                        ExperimentTelemetry.recordCardAction(
                                            visitId = null,
                                            action = "OPEN_ARCHIVE_VAULT",
                                            extraTag = "FROM_SETTINGS"
                                        )
                                        isArchiveVaultOpen = true
                                    },
                                    onOpenRuleManage = {
                                        ExperimentTelemetry.recordCardAction(
                                            visitId = null,
                                            action = "OPEN_RULE_MANAGE",
                                            extraTag = "FROM_SETTINGS"
                                        )
                                        isRuleManageOpen = true
                                    },
                                    onOpenCloudConsole = { isCloudConsoleOpen = true },
                                    onNavigateToInbox = navigateToInbox
                                )
                            }
                        )

                        // 独立二级全屏页面：黑白名单规则管理
                        AnimatedVisibility(
                            visible = isRuleManageOpen,
                            enter = slideInHorizontally(
                                initialOffsetX = { fullWidth -> fullWidth / 4 },
                                animationSpec = tween(durationMillis = 220)
                            ) + fadeIn(animationSpec = tween(durationMillis = 180)),
                            exit = slideOutHorizontally(
                                targetOffsetX = { fullWidth -> fullWidth / 4 },
                                animationSpec = tween(durationMillis = 200)
                            ) + fadeOut(animationSpec = tween(durationMillis = 160))
                        ) {
                            RuleManageScreen(
                                viewModel = ruleManageViewModel,
                                currentLanguage = currentLanguage,
                                onNavigateBack = { isRuleManageOpen = false }
                            )
                        }

                        // 独立二级全屏页面：历史归档消息库
                        AnimatedVisibility(
                            visible = isArchiveVaultOpen,
                            enter = slideInHorizontally(
                                initialOffsetX = { fullWidth -> fullWidth / 4 },
                                animationSpec = tween(durationMillis = 220)
                            ) + fadeIn(animationSpec = tween(durationMillis = 180)),
                            exit = slideOutHorizontally(
                                targetOffsetX = { fullWidth -> fullWidth / 4 },
                                animationSpec = tween(durationMillis = 200)
                            ) + fadeOut(animationSpec = tween(durationMillis = 160))
                        ) {
                            ArchiveVaultScreen(
                                viewModel = archiveVaultViewModel,
                                onNavigateBack = { isArchiveVaultOpen = false }
                            )
                        }

                        // 独立二级全屏页面：线上云端 API 管理控制台
                        AnimatedVisibility(
                            visible = isCloudConsoleOpen,
                            enter = slideInHorizontally(
                                initialOffsetX = { fullWidth -> fullWidth / 4 },
                                animationSpec = tween(durationMillis = 220)
                            ) + fadeIn(animationSpec = tween(durationMillis = 180)),
                            exit = slideOutHorizontally(
                                targetOffsetX = { fullWidth -> fullWidth / 4 },
                                animationSpec = tween(durationMillis = 200)
                            ) + fadeOut(animationSpec = tween(durationMillis = 160))
                        ) {
                            CloudApiConsoleScreen(
                                savedProfiles = settingsAiUiState.cloudProfiles,
                                activeProfileId = settingsAiUiState.activeCloudProfile?.id,
                                isFetchingModels = settingsAiUiState.isFetchingCloudModels,
                                isVerifyingProfile = settingsAiUiState.isVerifyingCloudProfile,
                                editorFeedback = settingsAiUiState.cloudEditorFeedback,
                                resolveFetchedModels = { provider, baseUrl ->
                                    settingsAiUiState.fetchedModelsFor(provider, baseUrl)
                                },
                                onClearEditorFeedback = { settingsViewModel.clearCloudEditorFeedback() },
                                onFetchRemoteModels = { provider, baseUrl, apiKey, onFetched ->
                                    settingsViewModel.fetchRemoteCloudModels(
                                        provider = provider,
                                        baseUrl = baseUrl,
                                        apiKey = apiKey,
                                        onModelsFetched = onFetched
                                    )
                                },
                                onSelectActiveProfile = { settingsViewModel.selectActiveCloudProfile(it) },
                                onVerifyAndSaveProfile = { existingId, provider, baseUrl, apiKey, modelName, onSuccess ->
                                    settingsViewModel.verifyAndSaveCloudProfile(
                                        existingId = existingId,
                                        provider = provider,
                                        baseUrl = baseUrl,
                                        apiKey = apiKey,
                                        modelName = modelName,
                                        onSavedSuccess = onSuccess
                                    )
                                },
                                onDeleteProfile = { settingsViewModel.deleteCloudProfile(it) },
                                onNavigateBack = { isCloudConsoleOpen = false }
                            )
                        }
                    }
                }
            }
        }
    }
}
