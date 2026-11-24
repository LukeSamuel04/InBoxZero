package com.example.inboxzero.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.inboxzero.core.ai.client.OpenAiCompatibleClient
import com.example.inboxzero.core.ai.config.AiEndpointChannel
import com.example.inboxzero.core.ai.config.AiEndpointConfig
import com.example.inboxzero.core.ai.config.OfflineFallbackMode
import com.example.inboxzero.core.ai.discovery.LanHostCandidate
import com.example.inboxzero.core.ai.discovery.LanOllamaScanner
import com.example.inboxzero.core.ai.scheduler.AiAnalysisCoordinator
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.model.CloudApiProfile
import com.example.inboxzero.data.model.CloudProviderType
import com.example.inboxzero.data.model.EndpointHealthStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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

/**
 * 局域网 Ollama 主机自动发现与模型扫描状态
 */
enum class LanScanState {
    IDLE,
    SCANNING,
    CONNECTED,
    NOT_FOUND
}

private data class LanRuntimeState(
    val scanState: LanScanState = LanScanState.IDLE,
    val discoveredHosts: List<LanHostCandidate> = emptyList(),
    val lastLatencyMs: Long? = null,
    val manualConnectFailed: Boolean = false
)

data class SettingsAiUiState(
    val localScanState: LocalTunnelScanState = LocalTunnelScanState.IDLE,
    val isEmulatorEnvironment: Boolean = AiEndpointConfig.isRunningOnEmulator(),
    val isShowAllChannelsDebug: Boolean = false,
    val visibleChannels: List<AiEndpointChannel> = AiEndpointConfig.visibleEndpointChannels(),
    val selectedChannel: AiEndpointChannel = AiEndpointConfig.defaultEndpointChannel(),
    val localAvailableModels: List<String> = emptyList(),
    val selectedLocalModel: String = "",
    // 局域网动态发现与记忆状态
    val lanScanState: LanScanState = LanScanState.IDLE,
    val lanDiscoveredDisplayHosts: List<String> = emptyList(),
    val activeLanDisplayHost: String = "",
    val lanLastLatencyMs: Long? = null,
    val lanManualConnectFailed: Boolean = false,
    val lanAvailableModels: List<String> = emptyList(),
    val selectedLanModel: String = "",
    // 线上云端 API 配置列表与当前激活项
    val cloudProfiles: List<CloudApiProfile> = emptyList(),
    val activeCloudProfileId: String? = null,
    // 离线降级策略
    val offlineFallbackMode: OfflineFallbackMode = OfflineFallbackMode.LOCAL_HEURISTIC
) {
    val activeCloudProfile: CloudApiProfile?
        get() = cloudProfiles.firstOrNull { it.id == activeCloudProfileId }
            ?: cloudProfiles.firstOrNull()
}

/**
 * 设置页状态中枢 (Settings ViewModel)
 *
 * 核心职责：
 * 1. 环境自适应通道裁剪与开发者全通道覆盖开关；
 * 2. 本机通道 (`10.0.2.2` / `127.0.0.1`) 零显存模型扫描与幽灵模型自愈；
 * 3. 局域网通道三层寻路（记忆秒连 -> 同 `/24` Wi-Fi 子网并发雷达扫描 -> 纯数字 IP 兜底直连）。
 */
class SettingsViewModel(
    private val userPreferenceSettings: UserPreferenceSettings,
    private val aiAnalysisCoordinator: AiAnalysisCoordinator,
    private val probeClient: OpenAiCompatibleClient = OpenAiCompatibleClient(),
    private val lanScanner: LanOllamaScanner = LanOllamaScanner(probeClient)
) : ViewModel() {

    private val isEmulator = AiEndpointConfig.isRunningOnEmulator()
    private val _localScanState = MutableStateFlow(LocalTunnelScanState.IDLE)
    private val _lanRuntime = MutableStateFlow(LanRuntimeState())
    private val _cloudProfiles = MutableStateFlow<List<CloudApiProfile>>(emptyList())
    private val _activeCloudProfileId = MutableStateFlow<String?>(null)

    private var activeLocalScanJob: Job? = null
    private var activeLanScanJob: Job? = null

    private val channelSelectionFlow = combine(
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

    private val localModelFlow = combine(
        _localScanState,
        userPreferenceSettings.cachedLocalModels,
        userPreferenceSettings.selectedAiModel
    ) { scanState, models, selectedModel ->
        Triple(scanState, models, selectedModel)
    }

    private val lanModelFlow = combine(
        _lanRuntime,
        userPreferenceSettings.savedLanBaseUrl,
        userPreferenceSettings.cachedLanModels,
        userPreferenceSettings.selectedLanModel
    ) { runtime, savedUrl, models, selectedModel ->
        val displayHost = if (savedUrl.isNotBlank()) {
            LanOllamaScanner.extractDisplayHost(savedUrl)
        } else ""
        val hostOptions = runtime.discoveredHosts.map { it.displayHost }.distinct()
        LanCombinedSnapshot(
            runtime = runtime,
            displayHost = displayHost,
            hostOptions = hostOptions,
            models = models,
            selectedModel = selectedModel
        )
    }

    private data class LanCombinedSnapshot(
        val runtime: LanRuntimeState,
        val displayHost: String,
        val hostOptions: List<String>,
        val models: List<String>,
        val selectedModel: String
    )

    private val cloudStateFlow = combine(
        _cloudProfiles,
        _activeCloudProfileId
    ) { profiles, activeId ->
        profiles to activeId
    }

    val aiUiState: StateFlow<SettingsAiUiState> = combine(
        channelSelectionFlow,
        localModelFlow,
        lanModelFlow,
        cloudStateFlow,
        userPreferenceSettings.offlineFallbackMode
    ) { (showAllDebug, visible, channel), (localScan, localModels, selectedLocal), lanSnap, (cloudList, activeCloudId), fallbackMode ->
        SettingsAiUiState(
            localScanState = localScan,
            isEmulatorEnvironment = isEmulator,
            isShowAllChannelsDebug = showAllDebug,
            visibleChannels = visible,
            selectedChannel = channel,
            localAvailableModels = localModels,
            selectedLocalModel = selectedLocal,
            lanScanState = lanSnap.runtime.scanState,
            lanDiscoveredDisplayHosts = lanSnap.hostOptions,
            activeLanDisplayHost = lanSnap.displayHost,
            lanLastLatencyMs = lanSnap.runtime.lastLatencyMs,
            lanManualConnectFailed = lanSnap.runtime.manualConnectFailed,
            lanAvailableModels = lanSnap.models,
            selectedLanModel = lanSnap.selectedModel,
            cloudProfiles = cloudList,
            activeCloudProfileId = activeCloudId,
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
            val savedLan = userPreferenceSettings.savedLanBaseUrl.value
            SettingsAiUiState(
                isEmulatorEnvironment = isEmulator,
                isShowAllChannelsDebug = showAll,
                visibleChannels = visible,
                selectedChannel = channel,
                localAvailableModels = userPreferenceSettings.availableAiModels,
                selectedLocalModel = userPreferenceSettings.selectedAiModel.value,
                activeLanDisplayHost = if (savedLan.isNotBlank()) {
                    LanOllamaScanner.extractDisplayHost(savedLan)
                } else "",
                lanAvailableModels = userPreferenceSettings.cachedLanModels.value,
                selectedLanModel = userPreferenceSettings.selectedLanModel.value,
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
                    if (!enabled) return@collect
                    when {
                        channel.isLocalHostTunnel -> refreshLocalTunnelModels(channelOverride = channel)
                        channel == AiEndpointChannel.LAN_WIFI -> scanOrRefreshLanModels(forceRadarScan = false)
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
        activeLocalScanJob?.cancel()
        _localScanState.value = LocalTunnelScanState.SCANNING

        val targetUrl = AiEndpointConfig.localBaseUrlForChannel(channelOverride, isEmulator)
        activeLocalScanJob = viewModelScope.launch {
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
     * 局域网自动寻机与模型目录同步：
     * - 常规切换进入时优先记忆秒连 (~15ms)，失败再自动雷达扫网段；
     * - 用户手动点击 `[↻ 扫描主机]` 时 ([forceRadarScan] = true) 执行完整同网段雷达扫描。
     */
    fun scanOrRefreshLanModels(forceRadarScan: Boolean = true) {
        activeLanScanJob?.cancel()
        _lanRuntime.value = _lanRuntime.value.copy(
            scanState = LanScanState.SCANNING,
            manualConnectFailed = false
        )

        val rememberedUrl = userPreferenceSettings.savedLanBaseUrl.value
        activeLanScanJob = viewModelScope.launch {
            val candidates = withContext(Dispatchers.IO) {
                lanScanner.discoverLanHosts(
                    rememberedBaseUrl = rememberedUrl,
                    preferFastReconnect = !forceRadarScan
                )
            }

            if (candidates.isNotEmpty()) {
                val chosen = candidates.firstOrNull { it.baseUrl == rememberedUrl }
                    ?: candidates.first()
                applyConnectedLanCandidate(chosen, allDiscovered = candidates)
            } else {
                _lanRuntime.value = _lanRuntime.value.copy(
                    scanState = LanScanState.NOT_FOUND,
                    discoveredHosts = emptyList(),
                    lastLatencyMs = null,
                    manualConnectFailed = false
                )
            }
        }
    }

    /**
     * 手动输入简写电脑 IP（如 `192.168.31.222`）直连并持久化记忆
     */
    fun connectManualLanHost(
        rawHostInput: String,
        onConnected: () -> Unit = {}
    ) {
        val trimmed = rawHostInput.trim()
        if (trimmed.isEmpty()) return

        activeLanScanJob?.cancel()
        _lanRuntime.value = _lanRuntime.value.copy(
            scanState = LanScanState.SCANNING,
            manualConnectFailed = false
        )

        activeLanScanJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                lanScanner.probeSingleHost(rawHostOrUrl = trimmed, connectTimeoutMs = 2_000)
            }

            result.fold(
                onSuccess = { candidate ->
                    val mergedHosts = (listOf(candidate) + _lanRuntime.value.discoveredHosts)
                        .distinctBy { it.baseUrl }
                    applyConnectedLanCandidate(candidate, allDiscovered = mergedHosts)
                    onConnected()
                },
                onFailure = {
                    _lanRuntime.value = _lanRuntime.value.copy(
                        scanState = LanScanState.NOT_FOUND,
                        manualConnectFailed = true
                    )
                }
            )
        }
    }

    /**
     * 多人实验室场景：在同一 Wi-Fi 扫出多台 Ollama 主机时切换目标主机
     */
    fun selectDiscoveredLanHost(displayHost: String) {
        val matched = _lanRuntime.value.discoveredHosts.firstOrNull {
            it.displayHost == displayHost
        } ?: return

        viewModelScope.launch {
            applyConnectedLanCandidate(matched, allDiscovered = _lanRuntime.value.discoveredHosts)
        }
    }

    private suspend fun applyConnectedLanCandidate(
        chosen: LanHostCandidate,
        allDiscovered: List<LanHostCandidate>
    ) {
        userPreferenceSettings.setSavedLanBaseUrl(chosen.baseUrl)
        userPreferenceSettings.updateCachedLanModels(chosen.models)
        _lanRuntime.value = LanRuntimeState(
            scanState = LanScanState.CONNECTED,
            discoveredHosts = allDiscovered,
            lastLatencyMs = chosen.latencyMs,
            manualConnectFailed = false
        )
        if (chosen.models.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                aiAnalysisCoordinator.sweepPendingDatabaseQueue()
            }
        }
    }

    fun selectLocalModel(newModel: String) {
        val trimmed = newModel.trim()
        if (trimmed.isEmpty()) return

        userPreferenceSettings.setSelectedAiModel(trimmed)
        viewModelScope.launch(Dispatchers.IO) {
            aiAnalysisCoordinator.sweepPendingDatabaseQueue()
        }
    }

    fun selectLanModel(newModel: String) {
        val trimmed = newModel.trim()
        if (trimmed.isEmpty()) return

        userPreferenceSettings.setSelectedLanModel(trimmed)
        viewModelScope.launch(Dispatchers.IO) {
            aiAnalysisCoordinator.sweepPendingDatabaseQueue()
        }
    }

    fun setOfflineFallbackMode(mode: OfflineFallbackMode) {
        userPreferenceSettings.setOfflineFallbackMode(mode)
    }

    // --- 线上云端 API 配置管理与活性检测（当前阶段提供 UI 状态闭环，下一步接入持久化与真实网络握手）---

    fun selectActiveCloudProfile(profileId: String) {
        if (_cloudProfiles.value.any { it.id == profileId }) {
            _activeCloudProfileId.value = profileId
        }
    }

    fun saveCloudProfileUiPreview(
        existingId: String?,
        provider: CloudProviderType,
        baseUrl: String,
        apiKey: String,
        modelName: String
    ) {
        val targetId = existingId ?: "cloud_${System.currentTimeMillis()}"
        val updatedProfile = CloudApiProfile(
            id = targetId,
            provider = provider,
            baseUrl = baseUrl,
            apiKey = apiKey,
            modelName = modelName,
            healthStatus = EndpointHealthStatus.ONLINE,
            lastLatencyMs = 238L
        )
        val currentList = _cloudProfiles.value
        val nextList = if (existingId != null && currentList.any { it.id == existingId }) {
            currentList.map { if (it.id == existingId) updatedProfile else it }
        } else {
            currentList + updatedProfile
        }
        _cloudProfiles.value = nextList
        if (_activeCloudProfileId.value == null || existingId == null) {
            _activeCloudProfileId.value = targetId
        }
    }

    fun deleteCloudProfileUiPreview(profileId: String) {
        val remaining = _cloudProfiles.value.filterNot { it.id == profileId }
        _cloudProfiles.value = remaining
        if (_activeCloudProfileId.value == profileId) {
            _activeCloudProfileId.value = remaining.firstOrNull()?.id
        }
    }

    fun checkActiveCloudHealthUiPreview() {
        val activeId = _activeCloudProfileId.value ?: _cloudProfiles.value.firstOrNull()?.id ?: return
        viewModelScope.launch {
            _cloudProfiles.value = _cloudProfiles.value.map {
                if (it.id == activeId) it.copy(healthStatus = EndpointHealthStatus.CHECKING) else it
            }
            delay(420L)
            _cloudProfiles.value = _cloudProfiles.value.map {
                if (it.id == activeId) {
                    it.copy(healthStatus = EndpointHealthStatus.ONLINE, lastLatencyMs = 225L)
                } else it
            }
        }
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
