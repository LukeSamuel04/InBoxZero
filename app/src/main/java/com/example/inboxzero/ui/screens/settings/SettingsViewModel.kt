package com.example.inboxzero.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.inboxzero.core.ai.client.OpenAiCompatibleClient
import com.example.inboxzero.core.ai.config.AiEndpointChannel
import com.example.inboxzero.core.ai.config.AiEndpointConfig
import com.example.inboxzero.core.ai.config.OfflineFallbackMode
import com.example.inboxzero.core.ai.scheduler.AiAnalysisCoordinator
import com.example.inboxzero.data.local.UserPreferenceSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 本机直连 / USB 隧道轻量扫描状态（零显存开销，仅读取模型清单验证连通性）
 */
enum class LocalTunnelScanState {
    IDLE,
    SCANNING,
    CONNECTED,
    DISCONNECTED
}

data class SettingsAiUiState(
    val localScanState: LocalTunnelScanState = LocalTunnelScanState.IDLE,
    val isEmulatorEnvironment: Boolean = AiEndpointConfig.isRunningOnEmulator(),
    val isShowAllChannelsDebug: Boolean = false,
    val visibleChannels: List<AiEndpointChannel> = AiEndpointConfig.visibleEndpointChannels(),
    val selectedChannel: AiEndpointChannel = AiEndpointConfig.defaultEndpointChannel(),
    val activeLocalBaseUrl: String = AiEndpointConfig.strictLocalBaseUrl(),
    val localAvailableModels: List<String> = emptyList(),
    val selectedLocalModel: String = "",
    val offlineFallbackMode: OfflineFallbackMode = OfflineFallbackMode.LOCAL_HEURISTIC
)

/**
 * 设置页状态中枢 (Settings ViewModel)
 *
 * 核心职责：
 * 1. 环境自适应通道裁剪：模拟器默认仅展示 `模拟器直连` + `线上 API`；物理真机默认仅展示 `USB 隧道` + `局域网` + `线上 API`；开启调试开关后暴露全通道；
 * 2. 动态扫描本机 Ollama 对话模型并自动剔除纯向量工具模型，当电脑端删除旧模型时自动回退自愈；
 * 3. 模型切换与离线兜底策略持久化同步。
 */
class SettingsViewModel(
    private val userPreferenceSettings: UserPreferenceSettings,
    private val aiAnalysisCoordinator: AiAnalysisCoordinator,
    private val probeClient: OpenAiCompatibleClient = OpenAiCompatibleClient()
) : ViewModel() {

    private val isEmulator = AiEndpointConfig.isRunningOnEmulator()
    private val _localScanState = MutableStateFlow(LocalTunnelScanState.IDLE)
    private var activeScanJob: Job? = null

    private val channelSelectionState = combine(
        userPreferenceSettings.isShowAllChannelsDebug,
        userPreferenceSettings.selectedEndpointChannel
    ) { showAllDebug, selectedChannel ->
        val visible = AiEndpointConfig.visibleEndpointChannels(
            isEmulator = isEmulator,
            showAllDebug = showAllDebug
        )
        val effectiveChannel = if (selectedChannel in visible) selectedChannel else visible.first()
        Triple(showAllDebug, visible, effectiveChannel)
    }

    val aiUiState: StateFlow<SettingsAiUiState> = combine(
        _localScanState,
        channelSelectionState,
        userPreferenceSettings.cachedLocalModels,
        userPreferenceSettings.selectedAiModel,
        userPreferenceSettings.offlineFallbackMode
    ) { scanState, (showAllDebug, visible, channel), models, selectedModel, fallbackMode ->
        SettingsAiUiState(
            localScanState = scanState,
            isEmulatorEnvironment = isEmulator,
            isShowAllChannelsDebug = showAllDebug,
            visibleChannels = visible,
            selectedChannel = channel,
            activeLocalBaseUrl = AiEndpointConfig.localBaseUrlForChannel(channel, isEmulator),
            localAvailableModels = models,
            selectedLocalModel = selectedModel,
            offlineFallbackMode = fallbackMode
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = run {
            val showAll = userPreferenceSettings.isShowAllChannelsDebug.value
            val visible = AiEndpointConfig.visibleEndpointChannels(isEmulator, showAll)
            val channel = userPreferenceSettings.selectedEndpointChannel.value
                .let { if (it in visible) it else visible.first() }
            SettingsAiUiState(
                isEmulatorEnvironment = isEmulator,
                isShowAllChannelsDebug = showAll,
                visibleChannels = visible,
                selectedChannel = channel,
                activeLocalBaseUrl = AiEndpointConfig.localBaseUrlForChannel(channel, isEmulator),
                localAvailableModels = userPreferenceSettings.availableAiModels,
                selectedLocalModel = userPreferenceSettings.selectedAiModel.value,
                offlineFallbackMode = userPreferenceSettings.offlineFallbackMode.value
            )
        }
    )

    init {
        viewModelScope.launch {
            combine(
                userPreferenceSettings.isAiEngineEnabled,
                userPreferenceSettings.selectedEndpointChannel
            ) { enabled, channel -> enabled to channel }
                .collect { (enabled, channel) ->
                    if (enabled && channel.isLocalHostTunnel) {
                        refreshLocalTunnelModels(channelOverride = channel)
                    }
                }
        }
    }

    fun selectEndpointChannel(channel: AiEndpointChannel) {
        userPreferenceSettings.setSelectedEndpointChannel(channel)
    }

    fun setShowAllChannelsDebug(enabled: Boolean) {
        userPreferenceSettings.setShowAllChannelsDebug(enabled)
    }

    /**
     * 轻量扫描当前选中本机通道的可用对话模型（0MB 显存开销）
     */
    fun refreshLocalTunnelModels(
        channelOverride: AiEndpointChannel = userPreferenceSettings.selectedEndpointChannel.value
    ) {
        activeScanJob?.cancel()
        _localScanState.value = LocalTunnelScanState.SCANNING

        val targetUrl = AiEndpointConfig.localBaseUrlForChannel(channelOverride, isEmulator)
        activeScanJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                probeClient.fetchAvailableChatModels(
                    baseUrl = targetUrl,
                    connectTimeoutMs = 1_500
                )
            }

            result.fold(
                onSuccess = { models ->
                    userPreferenceSettings.updateCachedLocalModels(models)
                    _localScanState.value = LocalTunnelScanState.CONNECTED
                    if (models.isNotEmpty()) {
                        aiAnalysisCoordinator.sweepPendingDatabaseQueue()
                    }
                },
                onFailure = {
                    _localScanState.value = LocalTunnelScanState.DISCONNECTED
                }
            )
        }
    }

    /**
     * 切换当前本机推理模型：
     * 仅更新持久化目标模型并触发待分析队列扫描；真正的旧模型显存清理由 [UrgencyScoringPipeline]
     * 在单卡串行锁内部、新任务正式装载前同步完成，既避免并发重叠 OOM，又防止误触下拉框白清热缓存。
     */
    fun selectLocalModel(newModel: String) {
        val trimmed = newModel.trim()
        if (trimmed.isEmpty()) return

        userPreferenceSettings.setSelectedAiModel(trimmed)
        viewModelScope.launch(Dispatchers.IO) {
            aiAnalysisCoordinator.sweepPendingDatabaseQueue()
        }
    }

    fun setOfflineFallbackMode(mode: OfflineFallbackMode) {
        userPreferenceSettings.setOfflineFallbackMode(mode)
    }

    companion object {
        fun provideFactory(
            userPreferenceSettings: UserPreferenceSettings,
            aiAnalysisCoordinator: AiAnalysisCoordinator
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                if (modelClass.isAssignableFrom(SettingsViewModel::class.java)) {
                    return SettingsViewModel(
                        userPreferenceSettings = userPreferenceSettings,
                        aiAnalysisCoordinator = aiAnalysisCoordinator
                    ) as T
                }
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
        }
    }
}
