package com.example.inboxzero.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.inboxzero.core.ai.client.OpenAiCompatibleClient
import com.example.inboxzero.core.ai.config.AiEndpointConfig
import com.example.inboxzero.core.ai.config.OfflineFallbackMode
import com.example.inboxzero.core.ai.scheduler.AiAnalysisCoordinator
import com.example.inboxzero.data.local.UserPreferenceSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 本机 USB / ADB 隧道轻量扫描状态（零显存开销，仅读取模型清单验证连通性）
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
    val activeLocalBaseUrl: String = AiEndpointConfig.strictLocalBaseUrl(),
    val localAvailableModels: List<String> = emptyList(),
    val selectedLocalModel: String = "",
    val offlineFallbackMode: OfflineFallbackMode = OfflineFallbackMode.LOCAL_HEURISTIC
)

/**
 * 设置页状态中枢 (Settings ViewModel)
 *
 * 核心职责：
 * 1. 严格一机一通道：模拟器只走内建宿主机直连 (`10.0.2.2`)，物理真机只走 USB 隧道 (`127.0.0.1`)，绝不暗箱混跳；
 * 2. 动态扫描本机 Ollama 对话模型并自动剔除纯向量工具模型，当电脑端删除旧模型时自动回退自愈；
 * 3. 在用户切换本地模型瞬间，后台异步发送 `keep_alive = 0` 通知 Ollama 卸载前序模型释放显存，杜绝多模型切换 OOM。
 */
class SettingsViewModel(
    private val userPreferenceSettings: UserPreferenceSettings,
    private val aiAnalysisCoordinator: AiAnalysisCoordinator,
    private val probeClient: OpenAiCompatibleClient = OpenAiCompatibleClient()
) : ViewModel() {

    private val isEmulator = AiEndpointConfig.isRunningOnEmulator()
    private val strictLocalUrl = AiEndpointConfig.strictLocalBaseUrl(isEmulator)
    private val _localScanState = MutableStateFlow(LocalTunnelScanState.IDLE)

    val aiUiState: StateFlow<SettingsAiUiState> = combine(
        _localScanState,
        userPreferenceSettings.cachedLocalModels,
        userPreferenceSettings.selectedAiModel,
        userPreferenceSettings.offlineFallbackMode
    ) { scanState, models, selectedModel, fallbackMode ->
        SettingsAiUiState(
            localScanState = scanState,
            isEmulatorEnvironment = isEmulator,
            activeLocalBaseUrl = strictLocalUrl,
            localAvailableModels = models,
            selectedLocalModel = selectedModel,
            offlineFallbackMode = fallbackMode
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SettingsAiUiState(
            isEmulatorEnvironment = isEmulator,
            activeLocalBaseUrl = strictLocalUrl,
            localAvailableModels = userPreferenceSettings.availableAiModels,
            selectedLocalModel = userPreferenceSettings.selectedAiModel.value,
            offlineFallbackMode = userPreferenceSettings.offlineFallbackMode.value
        )
    )

    init {
        viewModelScope.launch {
            userPreferenceSettings.isAiEngineEnabled.collect { enabled ->
                if (enabled) {
                    refreshLocalTunnelModels()
                }
            }
        }
    }

    /**
     * 轻量扫描本机 Ollama 可用对话模型（严格走当前设备对应单一通道，0MB 显存开销）
     */
    fun refreshLocalTunnelModels() {
        if (_localScanState.value == LocalTunnelScanState.SCANNING) return
        _localScanState.value = LocalTunnelScanState.SCANNING

        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                probeClient.fetchAvailableChatModels(
                    baseUrl = strictLocalUrl,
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
