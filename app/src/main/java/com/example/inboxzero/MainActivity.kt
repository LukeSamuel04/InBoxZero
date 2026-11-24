package com.example.inboxzero

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.example.inboxzero.core.ai.config.AiEndpointChannel
import com.example.inboxzero.core.ai.config.AiEndpointConfig
import com.example.inboxzero.ui.navigation.MainScaffold
import com.example.inboxzero.ui.screens.analytics.AnalyticsScreen
import com.example.inboxzero.ui.screens.inbox.InboxScreen
import com.example.inboxzero.ui.screens.inbox.InboxViewModel
import com.example.inboxzero.ui.screens.settings.SettingsScreen
import com.example.inboxzero.ui.screens.settings.SettingsViewModel
import com.example.inboxzero.ui.theme.InboxZeroTheme

class MainActivity : ComponentActivity() {

    private val inboxViewModel: InboxViewModel by viewModels {
        val app = application as InboxZeroApplication
        InboxViewModel.provideFactory(
            repository = app.repository,
            userPreferenceSettings = app.userPreferenceSettings
        )
    }

    private val settingsViewModel: SettingsViewModel by viewModels {
        val app = application as InboxZeroApplication
        SettingsViewModel.provideFactory(
            userPreferenceSettings = app.userPreferenceSettings,
            aiAnalysisCoordinator = app.aiAnalysisCoordinator
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val userPreferenceSettings = (application as InboxZeroApplication).userPreferenceSettings

        setContent {
            val systemDark = isSystemInDarkTheme()

            val savedDarkMode by userPreferenceSettings.isDarkMode.collectAsState()
            val fontScaleIndex by userPreferenceSettings.fontScaleIndex.collectAsState()
            val currentLanguage by userPreferenceSettings.language.collectAsState()
            val isAiEngineEnabled by userPreferenceSettings.isAiEngineEnabled.collectAsState()
            val selectedChannel by userPreferenceSettings.selectedEndpointChannel.collectAsState()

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
                    MainScaffold(
                        inboxPageContent = {
                            InboxScreen(viewModel = inboxViewModel)
                        },
                        analyticsPageContent = {
                            AnalyticsScreen()
                        },
                        settingsPageContent = {
                            SettingsScreen(
                                viewModel = settingsViewModel,
                                userPreferenceSettings = userPreferenceSettings,
                                isDarkModeEffective = isDarkModeEffective
                            )
                        }
                    )
                }
            }
        }
    }
}
