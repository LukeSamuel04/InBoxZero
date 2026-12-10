package com.example.inboxzero.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.inboxzero.core.ai.adapter.CloudErrorCategory
import com.example.inboxzero.core.ai.client.AiClientHttpException
import com.example.inboxzero.core.ai.client.OpenAiCompatibleClient
import com.example.inboxzero.core.ai.config.AiEndpointChannel
import com.example.inboxzero.core.ai.config.AiEndpointConfig
import com.example.inboxzero.core.ai.config.DegradedRecoveryBatchLimit
import com.example.inboxzero.core.ai.config.DegradedRecoveryWindow
import com.example.inboxzero.core.ai.config.OfflineFallbackMode
import com.example.inboxzero.core.ai.discovery.LanHostCandidate
import com.example.inboxzero.core.ai.discovery.LanOllamaScanner
import com.example.inboxzero.core.ai.scheduler.AiAnalysisCoordinator
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.model.CloudAccountTier
import com.example.inboxzero.data.model.CloudApiProfile
import com.example.inboxzero.data.model.CloudProviderType
import com.example.inboxzero.data.model.EndpointHealthStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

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

/**
 * 二级云端管理控制台编辑器内联状态提示类别（随界面多语言动态渲染）
 */
enum class CloudBannerKind {
    MISSING_AUTH_FOR_FETCH,
    MISSING_FIELDS_FOR_SAVE,
    FETCH_SUCCESS,
    FETCH_EMPTY,
    VERIFY_SAVED,
    ERROR_AUTH,
    ERROR_INSUFFICIENT_BALANCE,
    ERROR_MODEL_NOT_FOUND,
    ERROR_NETWORK,
    ERROR_GENERIC
}

data class CloudEditorFeedback(
    val isSuccess: Boolean,
    val kind: CloudBannerKind,
    val count: Int = 0,
    val latencyMs: Long = 0L,
    val modelName: String = ""
)

private data class LanRuntimeState(
    val scanState: LanScanState = LanScanState.IDLE,
    val discoveredHosts: List<LanHostCandidate> = emptyList(),
    val lastLatencyMs: Long? = null,
    val manualConnectFailed: Boolean = false
)

private data class CloudEditorRuntimeState(
    val isFetchingModels: Boolean = false,
    val isVerifyingProfile: Boolean = false,
    val fetchedModelsByScope: Map<String, List<String>> = emptyMap(),
    val feedback: CloudEditorFeedback? = null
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
    // 线上云端 API 持久化档案列表、激活项与编辑器运行时状态
    val cloudProfiles: List<CloudApiProfile> = emptyList(),
    val activeCloudProfileId: String? = null,
    val isFetchingCloudModels: Boolean = false,
    val isVerifyingCloudProfile: Boolean = false,
    val fetchedCloudModelsByScope: Map<String, List<String>> = emptyMap(),
    val cloudEditorFeedback: CloudEditorFeedback? = null,
    // 离线降级策略与联网自动补评参数
    val offlineFallbackMode: OfflineFallbackMode = OfflineFallbackMode.LOCAL_HEURISTIC,
    val degradedRecoveryWindow: DegradedRecoveryWindow = DegradedRecoveryWindow.DEFAULT,
    val degradedRecoveryBatchLimit: DegradedRecoveryBatchLimit = DegradedRecoveryBatchLimit.DEFAULT
) {
    val activeCloudProfile: CloudApiProfile?
        get() = cloudProfiles.firstOrNull { it.id == activeCloudProfileId }
            ?: cloudProfiles.firstOrNull()

    fun fetchedModelsFor(provider: CloudProviderType, baseUrl: String): List<String> {
        val key = SettingsViewModel.buildCloudScopeKey(provider, baseUrl)
        return fetchedCloudModelsByScope[key].orEmpty()
    }
}

/**
 * 设置页状态中枢 (Settings ViewModel)
 */
class SettingsViewModel(
    private val userPreferenceSettings: UserPreferenceSettings,
    private val aiAnalysisCoordinator: AiAnalysisCoordinator,
    private val probeClient: OpenAiCompatibleClient = aiAnalysisCoordinator.sharedClient,
    private val lanScanner: LanOllamaScanner = LanOllamaScanner(probeClient)
) : ViewModel() {

    private val isEmulator = AiEndpointConfig.isRunningOnEmulator()
    private val _localScanState = MutableStateFlow(LocalTunnelScanState.IDLE)
    private val _lanRuntime = MutableStateFlow(LanRuntimeState())
    private val _cloudEditorRuntime = MutableStateFlow(CloudEditorRuntimeState())

    private var activeLocalScanJob: Job? = null
    private var activeLanScanJob: Job? = null
    private var activeCloudHealthJob: Job? = null
    private var activeCloudFetchJob: Job? = null
    private var activeCloudVerifyJob: Job? = null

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

    private data class CloudCombinedSnapshot(
        val profiles: List<CloudApiProfile>,
        val activeId: String?,
        val editorRuntime: CloudEditorRuntimeState
    )

    private data class OfflineRecoveryCombinedSnapshot(
        val fallbackMode: OfflineFallbackMode,
        val recoveryWindow: DegradedRecoveryWindow,
        val recoveryBatchLimit: DegradedRecoveryBatchLimit
    )

    private val cloudStateFlow = combine(
        userPreferenceSettings.savedCloudProfiles,
        userPreferenceSettings.activeCloudProfileId,
        _cloudEditorRuntime
    ) { profiles, activeId, editorRuntime ->
        CloudCombinedSnapshot(
            profiles = profiles,
            activeId = activeId,
            editorRuntime = editorRuntime
        )
    }

    private val offlineRecoveryFlow = combine(
        userPreferenceSettings.offlineFallbackMode,
        userPreferenceSettings.degradedRecoveryWindow,
        userPreferenceSettings.degradedRecoveryBatchLimit
    ) { fallbackMode, recoveryWindow, recoveryBatchLimit ->
        OfflineRecoveryCombinedSnapshot(
            fallbackMode = fallbackMode,
            recoveryWindow = recoveryWindow,
            recoveryBatchLimit = recoveryBatchLimit
        )
    }

    val aiUiState: StateFlow<SettingsAiUiState> = combine(
        channelSelectionFlow,
        localModelFlow,
        lanModelFlow,
        cloudStateFlow,
        offlineRecoveryFlow
    ) { (showAllDebug, visible, channel), (localScan, localModels, selectedLocal), lanSnap, cloudSnap, recoverySnap ->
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
            cloudProfiles = cloudSnap.profiles,
            activeCloudProfileId = cloudSnap.activeId,
            isFetchingCloudModels = cloudSnap.editorRuntime.isFetchingModels,
            isVerifyingCloudProfile = cloudSnap.editorRuntime.isVerifyingProfile,
            fetchedCloudModelsByScope = cloudSnap.editorRuntime.fetchedModelsByScope,
            cloudEditorFeedback = cloudSnap.editorRuntime.feedback,
            offlineFallbackMode = recoverySnap.fallbackMode,
            degradedRecoveryWindow = recoverySnap.recoveryWindow,
            degradedRecoveryBatchLimit = recoverySnap.recoveryBatchLimit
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
                cloudProfiles = userPreferenceSettings.savedCloudProfiles.value,
                activeCloudProfileId = userPreferenceSettings.activeCloudProfileId.value,
                offlineFallbackMode = userPreferenceSettings.offlineFallbackMode.value,
                degradedRecoveryWindow = userPreferenceSettings.degradedRecoveryWindow.value,
                degradedRecoveryBatchLimit = userPreferenceSettings.degradedRecoveryBatchLimit.value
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
                        channel == AiEndpointChannel.CLOUD_API -> {
                            val active = userPreferenceSettings.getActiveCloudProfile()
                            if (active != null) {
                                val needsTierMigrationProbe = active.accountTier == CloudAccountTier.STANDARD_UNVERIFIED &&
                                    active.provider in setOf(
                                        CloudProviderType.GEMINI,
                                        CloudProviderType.DEEPSEEK,
                                        CloudProviderType.SILICONFLOW
                                    )
                                if (active.healthStatus == EndpointHealthStatus.IDLE || needsTierMigrationProbe) {
                                    checkActiveCloudHealth(profileIdOverride = active.id)
                                } else {
                                    withContext(Dispatchers.IO) {
                                        triggerPendingAndDegradedSweep()
                                    }
                                }
                            }
                        }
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
                        triggerPendingAndDegradedSweep()
                    }
                },
                onFailure = {
                    _localScanState.value = LocalTunnelScanState.DISCONNECTED
                }
            )
        }
    }

    /**
     * 局域网自动寻机与模型目录同步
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
                triggerPendingAndDegradedSweep()
            }
        }
    }

    fun selectLocalModel(newModel: String) {
        val trimmed = newModel.trim()
        if (trimmed.isEmpty()) return

        userPreferenceSettings.setSelectedAiModel(trimmed)
        viewModelScope.launch(Dispatchers.IO) {
            triggerPendingAndDegradedSweep()
        }
    }

    fun selectLanModel(newModel: String) {
        val trimmed = newModel.trim()
        if (trimmed.isEmpty()) return

        userPreferenceSettings.setSelectedLanModel(trimmed)
        viewModelScope.launch(Dispatchers.IO) {
            triggerPendingAndDegradedSweep()
        }
    }

    fun setOfflineFallbackMode(mode: OfflineFallbackMode) {
        userPreferenceSettings.setOfflineFallbackMode(mode)
    }

    fun setDegradedRecoveryWindow(window: DegradedRecoveryWindow) {
        userPreferenceSettings.setDegradedRecoveryWindow(window)
    }

    fun setDegradedRecoveryBatchLimit(batchLimit: DegradedRecoveryBatchLimit) {
        userPreferenceSettings.setDegradedRecoveryBatchLimit(batchLimit)
    }

    private suspend fun triggerPendingAndDegradedSweep() {
        aiAnalysisCoordinator.sweepPendingDatabaseQueue()
        aiAnalysisCoordinator.sweepRecentDegradedSessions()
    }

    // =========================================================================
    // 线上云端 API 持久化管理、远端对话模型拉取、真实连通校验与零 Token 测活
    // =========================================================================

    fun selectActiveCloudProfile(profileId: String) {
        val target = userPreferenceSettings.savedCloudProfiles.value.firstOrNull { it.id == profileId }
            ?: return
        userPreferenceSettings.setActiveCloudProfileId(target.id)

        if (userPreferenceSettings.selectedEndpointChannel.value == AiEndpointChannel.CLOUD_API) {
            if (target.healthStatus == EndpointHealthStatus.IDLE) {
                checkActiveCloudHealth(profileIdOverride = target.id)
            } else {
                viewModelScope.launch(Dispatchers.IO) {
                    triggerPendingAndDegradedSweep()
                }
            }
        }
    }

    fun deleteCloudProfile(profileId: String) {
        userPreferenceSettings.deleteCloudProfile(profileId)
    }

    fun clearCloudEditorFeedback() {
        val current = _cloudEditorRuntime.value
        if (current.feedback != null) {
            _cloudEditorRuntime.value = current.copy(feedback = null)
        }
    }

    /**
     * 按需零 Token 测活 (`[↻ 测活]` 触发)：调用 `GET /models` 测量实时延迟并更新活性状态圆点
     */
    fun checkActiveCloudHealth(profileIdOverride: String? = null) {
        val targetProfile = if (profileIdOverride != null) {
            userPreferenceSettings.savedCloudProfiles.value.firstOrNull { it.id == profileIdOverride }
        } else {
            userPreferenceSettings.getActiveCloudProfile()
        } ?: return

        val previouslyUnavailableModel = (targetProfile.healthStatus == EndpointHealthStatus.MODEL_UNAVAILABLE)
        activeCloudHealthJob?.cancel()
        userPreferenceSettings.updateCloudProfileHealth(
            profileId = targetProfile.id,
            status = EndpointHealthStatus.CHECKING,
            persistToDisk = false
        )

        activeCloudHealthJob = viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                probeClient.checkCloudEndpointHealth(
                    baseUrl = targetProfile.baseUrl,
                    apiKey = targetProfile.apiKey,
                    modelName = targetProfile.modelName,
                    verifyModelIfNeeded = previouslyUnavailableModel
                )
            }

            userPreferenceSettings.updateCloudProfileHealth(
                profileId = targetProfile.id,
                status = outcome.healthStatus,
                latencyMs = outcome.latencyMs,
                updatedTier = outcome.detectedTier,
                persistToDisk = true
            )

            if (outcome.discoveredModels.isNotEmpty()) {
                val scopeKey = buildCloudScopeKey(targetProfile.provider, targetProfile.baseUrl)
                val currentMap = _cloudEditorRuntime.value.fetchedModelsByScope
                _cloudEditorRuntime.value = _cloudEditorRuntime.value.copy(
                    fetchedModelsByScope = currentMap + (scopeKey to outcome.discoveredModels)
                )
            }

            if (outcome.healthStatus == EndpointHealthStatus.ONLINE &&
                userPreferenceSettings.selectedEndpointChannel.value == AiEndpointChannel.CLOUD_API
            ) {
                withContext(Dispatchers.IO) {
                    triggerPendingAndDegradedSweep()
                }
            }
        }
    }

    /**
     * 二级控制台编辑器 `[↻ 拉取模型]`：实时请求服务商 `/models` 并清洗出纯净对话模型清单
     */
    fun fetchRemoteCloudModels(
        provider: CloudProviderType,
        baseUrl: String,
        apiKey: String,
        onModelsFetched: (List<String>) -> Unit = {}
    ) {
        val cleanUrl = baseUrl.trim().trimEnd('/')
        val cleanKey = apiKey.trim()

        if (cleanUrl.isEmpty() || cleanKey.isEmpty()) {
            _cloudEditorRuntime.value = _cloudEditorRuntime.value.copy(
                feedback = CloudEditorFeedback(
                    isSuccess = false,
                    kind = CloudBannerKind.MISSING_AUTH_FOR_FETCH
                )
            )
            return
        }

        if (_cloudEditorRuntime.value.isFetchingModels) return

        activeCloudFetchJob?.cancel()
        _cloudEditorRuntime.value = _cloudEditorRuntime.value.copy(
            isFetchingModels = true,
            feedback = null
        )

        activeCloudFetchJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                probeClient.fetchAvailableChatModels(
                    baseUrl = cleanUrl,
                    apiKey = cleanKey,
                    connectTimeoutMs = 5_000,
                    readTimeoutMs = 7_500,
                    prioritizeRecommended = true
                )
            }

            result.fold(
                onSuccess = { models ->
                    val scopeKey = buildCloudScopeKey(provider, cleanUrl)
                    val current = _cloudEditorRuntime.value
                    if (models.isNotEmpty()) {
                        _cloudEditorRuntime.value = current.copy(
                            isFetchingModels = false,
                            fetchedModelsByScope = current.fetchedModelsByScope + (scopeKey to models),
                            feedback = CloudEditorFeedback(
                                isSuccess = true,
                                kind = CloudBannerKind.FETCH_SUCCESS,
                                count = models.size
                            )
                        )
                        onModelsFetched(models)
                    } else {
                        _cloudEditorRuntime.value = current.copy(
                            isFetchingModels = false,
                            feedback = CloudEditorFeedback(
                                isSuccess = false,
                                kind = CloudBannerKind.FETCH_EMPTY
                            )
                        )
                    }
                },
                onFailure = { err ->
                    val category = if (err is AiClientHttpException) {
                        err.errorCategory
                    } else {
                        probeClient.responseSanitizer.classifyHttpFailure(
                            statusCode = null,
                            throwable = err
                        )
                    }
                    _cloudEditorRuntime.value = _cloudEditorRuntime.value.copy(
                        isFetchingModels = false,
                        feedback = CloudEditorFeedback(
                            isSuccess = false,
                            kind = mapCategoryToBannerKind(category)
                        )
                    )
                }
            )
        }
    }

    /**
     * 二级控制台编辑器 `[⚡ 验证连通并保存]`：真实校验密钥与模型可用性，通过后写入手机私有存储并激活
     */
    fun verifyAndSaveCloudProfile(
        existingId: String?,
        provider: CloudProviderType,
        baseUrl: String,
        apiKey: String,
        modelName: String,
        onSavedSuccess: () -> Unit = {}
    ) {
        val cleanUrl = baseUrl.trim().trimEnd('/')
        val cleanKey = apiKey.trim()
        val cleanModel = modelName.trim()

        if (cleanUrl.isEmpty() || cleanKey.isEmpty() || cleanModel.isEmpty()) {
            _cloudEditorRuntime.value = _cloudEditorRuntime.value.copy(
                feedback = CloudEditorFeedback(
                    isSuccess = false,
                    kind = CloudBannerKind.MISSING_FIELDS_FOR_SAVE
                )
            )
            return
        }

        if (_cloudEditorRuntime.value.isVerifyingProfile) return

        activeCloudVerifyJob?.cancel()
        _cloudEditorRuntime.value = _cloudEditorRuntime.value.copy(
            isVerifyingProfile = true,
            feedback = null
        )

        activeCloudVerifyJob = viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                probeClient.verifyCloudEndpointAndModel(
                    baseUrl = cleanUrl,
                    apiKey = cleanKey,
                    modelName = cleanModel
                )
            }

            if (outcome.isVerified) {
                val targetId = existingId ?: "cloud_${System.currentTimeMillis()}"
                val verifiedProfile = CloudApiProfile(
                    id = targetId,
                    provider = provider,
                    baseUrl = cleanUrl,
                    apiKey = cleanKey,
                    modelName = outcome.normalizedModelName,
                    accountTier = outcome.detectedTier,
                    healthStatus = outcome.healthStatus,
                    lastLatencyMs = outcome.latencyMs
                )
                userPreferenceSettings.upsertCloudProfile(
                    profile = verifiedProfile,
                    setAsActive = true
                )

                val updatedMap = if (outcome.discoveredModels.isNotEmpty()) {
                    val scopeKey = buildCloudScopeKey(provider, cleanUrl)
                    _cloudEditorRuntime.value.fetchedModelsByScope + (scopeKey to outcome.discoveredModels)
                } else {
                    _cloudEditorRuntime.value.fetchedModelsByScope
                }

                _cloudEditorRuntime.value = _cloudEditorRuntime.value.copy(
                    isVerifyingProfile = false,
                    fetchedModelsByScope = updatedMap,
                    feedback = null
                )

                if (userPreferenceSettings.selectedEndpointChannel.value == AiEndpointChannel.CLOUD_API) {
                    launch(Dispatchers.IO) {
                        triggerPendingAndDegradedSweep()
                    }
                }
                onSavedSuccess()
            } else {
                _cloudEditorRuntime.value = _cloudEditorRuntime.value.copy(
                    isVerifyingProfile = false,
                    feedback = CloudEditorFeedback(
                        isSuccess = false,
                        kind = mapCategoryToBannerKind(outcome.errorCategory),
                        modelName = outcome.normalizedModelName
                    )
                )
            }
        }
    }

    private fun mapCategoryToBannerKind(category: CloudErrorCategory): CloudBannerKind {
        return when (category) {
            CloudErrorCategory.UNAUTHORIZED -> CloudBannerKind.ERROR_AUTH
            CloudErrorCategory.INSUFFICIENT_BALANCE -> CloudBannerKind.ERROR_INSUFFICIENT_BALANCE
            CloudErrorCategory.MODEL_NOT_FOUND -> CloudBannerKind.ERROR_MODEL_NOT_FOUND
            CloudErrorCategory.NETWORK_UNREACHABLE -> CloudBannerKind.ERROR_NETWORK
            else -> CloudBannerKind.ERROR_GENERIC
        }
    }

    companion object {
        internal fun buildCloudScopeKey(provider: CloudProviderType, baseUrl: String): String {
            return "${provider.name}|${baseUrl.trim().trimEnd('/').lowercase(Locale.ROOT)}"
        }

        fun provideFactory(
            userPreferenceSettings: UserPreferenceSettings,
            aiAnalysisCoordinator: AiAnalysisCoordinator,
            probeClient: OpenAiCompatibleClient = aiAnalysisCoordinator.sharedClient
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                if (modelClass.isAssignableFrom(SettingsViewModel::class.java)) {
                    return SettingsViewModel(
                        userPreferenceSettings = userPreferenceSettings,
                        aiAnalysisCoordinator = aiAnalysisCoordinator,
                        probeClient = probeClient
                    ) as T
                }
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
        }
    }
}
