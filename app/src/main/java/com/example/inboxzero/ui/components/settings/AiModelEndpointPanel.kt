package com.example.inboxzero.ui.components.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.core.ai.config.AiEndpointChannel
import com.example.inboxzero.core.ai.config.OfflineFallbackMode
import com.example.inboxzero.ui.components.shared.carousels.CenterSnapWheelPicker
import com.example.inboxzero.ui.components.shared.carousels.WheelPickerOption
import com.example.inboxzero.ui.components.shared.dropdowns.SecondaryDropdown
import com.example.inboxzero.ui.screens.settings.LanScanState
import com.example.inboxzero.ui.screens.settings.LocalTunnelScanState
import com.example.inboxzero.ui.theme.AppStrings
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiAmber
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiGreen
import com.example.inboxzero.ui.theme.MorandiPurple
import com.example.inboxzero.ui.theme.MorandiRed
import com.example.inboxzero.ui.theme.MorandiTeal

private data class CloudProviderPreset(
    val defaultUrl: String,
    val candidateModels: List<String>
)

private val CLOUD_PROVIDER_PRESETS = listOf(
    CloudProviderPreset(
        defaultUrl = "https://api.deepseek.com/v1",
        candidateModels = listOf("deepseek-chat", "deepseek-reasoner")
    ),
    CloudProviderPreset(
        defaultUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        candidateModels = listOf("qwen-plus", "qwen-max", "qwen-turbo")
    ),
    CloudProviderPreset(
        defaultUrl = "https://api.siliconflow.cn/v1",
        candidateModels = listOf("Qwen/Qwen3-30B-A3B", "deepseek-ai/DeepSeek-V3")
    ),
    CloudProviderPreset(
        defaultUrl = "https://api.openai.com/v1",
        candidateModels = listOf("gpt-4o-mini", "gpt-4o")
    ),
    CloudProviderPreset(
        defaultUrl = "",
        candidateModels = emptyList()
    )
)

/**
 * AI 推理引擎与连接端点配置工作台组件 (AI Model & Endpoint Panel)
 *
 * 本机隧道模式防 OOM 设计：
 * - 本机模式完全移除可能触发大模型权重预加载的“测试连接”按钮，仅通过零显存开销的 `[↻ 刷新检测]` 读取可用模型目录并验证隧道状态；
 * - 切换模型时自动通过 ViewModel 触发前序模型 `keep_alive = 0` 显存释放。
 */
@Composable
fun AiModelEndpointPanel(
    isAiEngineEnabled: Boolean,
    onAiEngineEnabledChange: (Boolean) -> Unit,
    visibleChannels: List<AiEndpointChannel>,
    selectedChannel: AiEndpointChannel,
    onChannelSelected: (AiEndpointChannel) -> Unit,
    localScanState: LocalTunnelScanState,
    localAvailableModels: List<String>,
    selectedLocalModel: String,
    onRefreshLocalModels: () -> Unit,
    onLocalModelSelected: (String) -> Unit,
    lanScanState: LanScanState,
    lanDiscoveredDisplayHosts: List<String>,
    activeLanDisplayHost: String,
    lanLastLatencyMs: Long?,
    lanManualConnectFailed: Boolean,
    lanAvailableModels: List<String>,
    selectedLanModel: String,
    onRefreshLanModels: () -> Unit,
    onConnectManualLanHost: (String, () -> Unit) -> Unit,
    onSelectDiscoveredLanHost: (String) -> Unit,
    onLanModelSelected: (String) -> Unit,
    offlineFallbackMode: OfflineFallbackMode,
    onOfflineFallbackModeChange: (OfflineFallbackMode) -> Unit,
    onActivePreviewModelChange: (String) -> Unit,
    isHapticEnabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current

    var manualLanIpDraft by rememberSaveable(activeLanDisplayHost) {
        mutableStateOf(activeLanDisplayHost)
    }
    var isManualLanIpExpanded by rememberSaveable { mutableStateOf(false) }

    // 若自动雷达扫描未发现同网段主机，自动平滑展开纯数字 IP 兜底输入栏
    LaunchedEffect(lanScanState) {
        if (lanScanState == LanScanState.NOT_FOUND) {
            isManualLanIpExpanded = true
        }
    }

    var cloudProviderIndex by rememberSaveable { mutableIntStateOf(0) }
    var cloudUrlDraft by rememberSaveable { mutableStateOf(CLOUD_PROVIDER_PRESETS[0].defaultUrl) }
    var cloudApiKeyDraft by rememberSaveable { mutableStateOf("") }
    var cloudModelDraft by rememberSaveable {
        mutableStateOf(CLOUD_PROVIDER_PRESETS[0].candidateModels.first())
    }

    var hasClickedRemoteTestPreview by rememberSaveable { mutableStateOf(false) }

    val currentPreviewModel = when (selectedChannel) {
        AiEndpointChannel.EMULATOR_DIRECT,
        AiEndpointChannel.USB_TUNNEL -> selectedLocalModel
        AiEndpointChannel.LAN_WIFI -> selectedLanModel.ifBlank { selectedLocalModel }
        AiEndpointChannel.CLOUD_API -> cloudModelDraft.ifBlank { "cloud-model" }
    }
    LaunchedEffect(currentPreviewModel) {
        onActivePreviewModelChange(currentPreviewModel)
    }

    val isFourChannelMode = visibleChannels.size >= 4
    val wheelOptions = visibleChannels.map { ch ->
        WheelPickerOption(
            id = ch.name,
            title = formatChannelTabLabel(channel = ch, strings = strings, compact = false),
            icon = iconForChannel(ch),
            accentColor = colorForChannel(channel = ch, isFourTabMode = isFourChannelMode)
        )
    }
    val selectedWheelIndex = visibleChannels.indexOf(selectedChannel).coerceAtLeast(0)
    val unifiedPodBgColor = lerp(
        MaterialTheme.colorScheme.surface,
        MaterialTheme.colorScheme.background,
        0.65f
    )

    Column(modifier = modifier.fillMaxWidth()) {
        // 1. AI 引擎总闸开关
        SettingSwitchItem(
            title = strings.itemAiEngine,
            subtitle = if (isAiEngineEnabled) strings.itemAiEngineSubOn else strings.itemAiEngineSubOff,
            isChecked = isAiEngineEnabled,
            onCheckedChange = onAiEngineEnabledChange,
            usePrimarySwitch = true,
            thumbIcon = Icons.Filled.AutoAwesome
        )

        // 2. 开启状态下平滑展开一体化算力与模型内聚子舱
        AnimatedVisibility(
            visible = isAiEngineEnabled,
            enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
            exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingItemDivider()
                Spacer(modifier = Modifier.height(10.dp))

                // 2A + 2B 合舱：上半区为无框轻盈胶囊拨盘，细分割线下方无缝衔接当前通道的模型选择与状态灯
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(unifiedPodBgColor)
                        .border(
                            width = 0.8.dp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.13f),
                            shape = RoundedCornerShape(12.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                ) {
                    SettingFieldHeader(label = strings.aiEndpointModeLabel)
                    Spacer(modifier = Modifier.height(8.dp))

                    CenterSnapWheelPicker(
                        options = wheelOptions,
                        selectedIndex = selectedWheelIndex,
                        edgeFadeColor = unifiedPodBgColor,
                        isHapticEnabled = isHapticEnabled,
                        onOptionSelected = { idx ->
                            val chosenChannel = visibleChannels.getOrNull(idx) ?: return@CenterSnapWheelPicker
                            hasClickedRemoteTestPreview = false
                            onChannelSelected(chosenChannel)
                        }
                    )

                    Spacer(modifier = Modifier.height(9.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.6.dp)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.10f))
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    AnimatedContent(
                        targetState = selectedChannel,
                        transitionSpec = {
                            fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) togetherWith
                                fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium))
                        },
                        label = "EndpointModeFields"
                    ) { channel ->
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            when (channel) {
                                // --- 通道 A / B：模拟器直连 或 真机 USB 隧道（地址系统固定自动路由，仅展示模型选择与状态灯）---
                                AiEndpointChannel.EMULATOR_DIRECT,
                                AiEndpointChannel.USB_TUNNEL -> {
                                    val isScanning = (localScanState == LocalTunnelScanState.SCANNING)
                                    val isEmulatorChannel = (channel == AiEndpointChannel.EMULATOR_DIRECT)

                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SettingFieldHeader(
                                            label = strings.itemAiModel,
                                            trailingAction = {
                                                MiniActionChip(
                                                    text = if (isScanning) {
                                                        strings.aiBtnRefreshingModels
                                                    } else {
                                                        strings.aiBtnRefreshModels
                                                    },
                                                    accentColor = MorandiBlue,
                                                    enabled = !isScanning,
                                                    onClick = onRefreshLocalModels
                                                )
                                            }
                                        )
                                        SettingSelectBox(
                                            options = localAvailableModels,
                                            selectedOption = if (localAvailableModels.isEmpty()) {
                                                strings.aiLocalEmptyDropdownHint
                                            } else {
                                                selectedLocalModel
                                            },
                                            onOptionSelected = onLocalModelSelected
                                        )
                                    }

                                    // 零显存开销的本机通道实时状态提示行
                                    val (statusText, statusColor) = when {
                                        localScanState == LocalTunnelScanState.SCANNING -> {
                                            strings.aiLocalStatusScanning to MaterialTheme.colorScheme.primary
                                        }
                                        localScanState == LocalTunnelScanState.CONNECTED && localAvailableModels.isNotEmpty() -> {
                                            strings.aiLocalStatusConnected.replace(
                                                "%d",
                                                localAvailableModels.size.toString()
                                            ) to MorandiGreen
                                        }
                                        localScanState == LocalTunnelScanState.CONNECTED -> {
                                            strings.aiLocalStatusEmpty to MorandiAmber
                                        }
                                        localScanState == LocalTunnelScanState.DISCONNECTED -> {
                                            val disconnectedMsg = if (isEmulatorChannel) {
                                                strings.aiLocalStatusDisconnectedEmulator
                                            } else {
                                                strings.aiLocalStatusDisconnectedUsb
                                            }
                                            disconnectedMsg to MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                                        }
                                        else -> {
                                            strings.aiLocalStatusScanning to MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                                        }
                                    }

                                    Text(
                                        text = statusText,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.2.sp),
                                        fontWeight = FontWeight.Medium,
                                        color = statusColor,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }

                                // --- 通道 C：局域网自动寻机与模型扫描（记忆秒连 -> 同网段雷达 -> 折叠纯数字 IP 兜底）---
                                AiEndpointChannel.LAN_WIFI -> {
                                    val isLanScanning = (lanScanState == LanScanState.SCANNING)

                                    // 仅当同一 Wi-Fi 下发现 2 台以上 Ollama 主机时，才按需展示主机选择框
                                    if (lanDiscoveredDisplayHosts.size > 1) {
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            SettingFieldHeader(label = strings.aiLanHostSelectLabel)
                                            SettingSelectBox(
                                                options = lanDiscoveredDisplayHosts,
                                                selectedOption = activeLanDisplayHost.ifBlank {
                                                    lanDiscoveredDisplayHosts.first()
                                                },
                                                onOptionSelected = onSelectDiscoveredLanHost
                                            )
                                        }
                                    }

                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SettingFieldHeader(
                                            label = strings.itemAiModel,
                                            trailingAction = {
                                                MiniActionChip(
                                                    text = if (isLanScanning) {
                                                        strings.aiBtnRefreshingModels
                                                    } else {
                                                        strings.aiLanBtnScan
                                                    },
                                                    accentColor = MorandiTeal,
                                                    enabled = !isLanScanning,
                                                    onClick = onRefreshLanModels
                                                )
                                            }
                                        )
                                        SettingSelectBox(
                                            options = lanAvailableModels,
                                            selectedOption = if (lanAvailableModels.isEmpty()) {
                                                strings.aiLocalEmptyDropdownHint
                                            } else {
                                                selectedLanModel
                                            },
                                            onOptionSelected = onLanModelSelected
                                        )
                                    }

                                    val (lanStatusText, lanStatusColor) = when {
                                        lanScanState == LanScanState.SCANNING -> {
                                            strings.aiLanStatusScanning to MaterialTheme.colorScheme.primary
                                        }
                                        lanScanState == LanScanState.CONNECTED && lanAvailableModels.isNotEmpty() -> {
                                            val formatted = if (lanLastLatencyMs != null) {
                                                String.format(
                                                    strings.aiLanStatusConnected,
                                                    activeLanDisplayHost,
                                                    lanLastLatencyMs,
                                                    lanAvailableModels.size
                                                )
                                            } else {
                                                String.format(
                                                    strings.aiLanStatusConnectedNoLatency,
                                                    activeLanDisplayHost,
                                                    lanAvailableModels.size
                                                )
                                            }
                                            formatted to MorandiGreen
                                        }
                                        lanScanState == LanScanState.CONNECTED -> {
                                            strings.aiLanStatusEmpty.replace(
                                                "%s",
                                                activeLanDisplayHost
                                            ) to MorandiAmber
                                        }
                                        lanManualConnectFailed -> {
                                            strings.aiLanStatusConnectFailed to MorandiRed
                                        }
                                        lanScanState == LanScanState.NOT_FOUND -> {
                                            strings.aiLanStatusNotFound to MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                                        }
                                        else -> {
                                            strings.aiLanStatusScanning to MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                                        }
                                    }

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 2.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = lanStatusText,
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.2.sp),
                                            fontWeight = FontWeight.Medium,
                                            color = lanStatusColor,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )

                                        Spacer(modifier = Modifier.width(8.dp))

                                        MiniActionChip(
                                            text = if (isManualLanIpExpanded) {
                                                strings.aiLanBtnCollapseIp
                                            } else {
                                                strings.aiLanBtnManualIp
                                            },
                                            accentColor = MorandiTeal,
                                            onClick = { isManualLanIpExpanded = !isManualLanIpExpanded }
                                        )
                                    }

                                    AnimatedVisibility(
                                        visible = isManualLanIpExpanded,
                                        enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                                        exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(top = 4.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            SettingFieldHeader(label = strings.aiLanManualIpLabel)
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                SettingInputField(
                                                    value = manualLanIpDraft,
                                                    onValueChange = { manualLanIpDraft = it },
                                                    placeholder = strings.aiLanManualIpPlaceholder,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                MiniActionChip(
                                                    text = strings.aiLanBtnConnect,
                                                    accentColor = MorandiTeal,
                                                    filled = true,
                                                    enabled = manualLanIpDraft.isNotBlank() && !isLanScanning,
                                                    onClick = {
                                                        onConnectManualLanHost(manualLanIpDraft) {
                                                            isManualLanIpExpanded = false
                                                        }
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }

                                // --- 通道 D：线上云端兼容 API（后续分支升级为已验证配置选择器 + 弹窗）---
                                AiEndpointChannel.CLOUD_API -> {
                                    val providerNames = strings.aiCloudProviders
                                    val safeProviderIdx = cloudProviderIndex.coerceIn(0, providerNames.lastIndex)
                                    val preset = CLOUD_PROVIDER_PRESETS.getOrElse(safeProviderIdx) {
                                        CLOUD_PROVIDER_PRESETS.last()
                                    }

                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SettingFieldHeader(label = strings.aiCloudProviderLabel)
                                        SettingSelectBox(
                                            options = providerNames,
                                            selectedOption = providerNames[safeProviderIdx],
                                            onOptionSelected = { chosenName ->
                                                val idx = providerNames.indexOf(chosenName)
                                                if (idx != -1) {
                                                    cloudProviderIndex = idx
                                                    val nextPreset = CLOUD_PROVIDER_PRESETS[idx]
                                                    if (nextPreset.defaultUrl.isNotEmpty()) {
                                                        cloudUrlDraft = nextPreset.defaultUrl
                                                    }
                                                    nextPreset.candidateModels.firstOrNull()?.let {
                                                        cloudModelDraft = it
                                                    }
                                                }
                                            }
                                        )
                                    }

                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SettingFieldHeader(label = strings.aiCloudUrlLabel)
                                        SettingInputField(
                                            value = cloudUrlDraft,
                                            onValueChange = { cloudUrlDraft = it },
                                            placeholder = "https://api.example.com/v1"
                                        )
                                    }

                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SettingFieldHeader(label = strings.aiCloudApiKeyLabel)
                                        SettingInputField(
                                            value = cloudApiKeyDraft,
                                            onValueChange = { cloudApiKeyDraft = it },
                                            placeholder = strings.aiCloudApiKeyPlaceholder,
                                            isSecret = true
                                        )
                                    }

                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SettingFieldHeader(label = strings.itemAiModel)
                                        if (preset.candidateModels.isNotEmpty()) {
                                            SettingSelectBox(
                                                options = preset.candidateModels,
                                                selectedOption = cloudModelDraft,
                                                onOptionSelected = { cloudModelDraft = it }
                                            )
                                        } else {
                                            SettingInputField(
                                                value = cloudModelDraft,
                                                onValueChange = { cloudModelDraft = it },
                                                placeholder = strings.aiCustomModelPlaceholder
                                            )
                                        }
                                    }

                                    RemoteTestConnectionRow(
                                        hasClickedPreview = hasClickedRemoteTestPreview,
                                        onTestClick = { hasClickedRemoteTestPreview = true }
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                SettingItemDivider()

                // 2C. 断网离线兜底策略（已绑定真实持久化策略开关）
                val strategyIdx = if (offlineFallbackMode == OfflineFallbackMode.KEEP_PENDING) 1 else 0
                val currentStrategyText = strings.aiOfflineStrategyOptions.getOrElse(strategyIdx) {
                    strings.aiOfflineStrategyOptions.first()
                }

                SettingItemBase(
                    title = strings.aiOfflineStrategyLabel,
                    subtitle = strings.aiOfflineStrategySub,
                    trailingContent = {
                        SecondaryDropdown(
                            options = strings.aiOfflineStrategyOptions,
                            selectedOption = currentStrategyText,
                            onOptionSelected = { chosen ->
                                val idx = strings.aiOfflineStrategyOptions.indexOf(chosen)
                                val nextMode = if (idx == 1) {
                                    OfflineFallbackMode.KEEP_PENDING
                                } else {
                                    OfflineFallbackMode.LOCAL_HEURISTIC
                                }
                                onOfflineFallbackModeChange(nextMode)
                            }
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun RemoteTestConnectionRow(
    hasClickedPreview: Boolean,
    onTestClick: () -> Unit
) {
    val strings = LocalAppStrings.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (hasClickedPreview) {
                strings.aiConnectionStatusUiPreview
            } else {
                strings.aiConnectionStatusIdle
            },
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.2.sp),
            color = if (hasClickedPreview) {
                MorandiGreen
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        Spacer(modifier = Modifier.padding(horizontal = 4.dp))

        MiniActionChip(
            text = strings.aiBtnTestConnection,
            accentColor = MorandiBlue,
            filled = true,
            onClick = onTestClick
        )
    }
}

@Composable
private fun MiniActionChip(
    text: String,
    accentColor: Color,
    filled: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val bg = if (filled) {
        accentColor.copy(alpha = 0.16f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val border = accentColor.copy(alpha = if (filled) 0.55f else 0.38f)

    Box(
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.50f)
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(width = 0.8.dp, color = border, shape = RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

internal fun formatChannelTabLabel(
    channel: AiEndpointChannel,
    strings: AppStrings,
    compact: Boolean = false
): String {
    return when (channel) {
        AiEndpointChannel.EMULATOR_DIRECT -> {
            if (compact) strings.aiChannelTabEmulatorShort else strings.aiChannelTabEmulator
        }
        AiEndpointChannel.USB_TUNNEL -> {
            if (compact) strings.aiChannelTabUsbShort else strings.aiChannelTabUsb
        }
        AiEndpointChannel.LAN_WIFI -> strings.aiChannelTabLan
        AiEndpointChannel.CLOUD_API -> strings.aiChannelTabCloud
    }
}

internal fun colorForChannel(
    channel: AiEndpointChannel,
    isFourTabMode: Boolean = false
): Color {
    return when (channel) {
        AiEndpointChannel.EMULATOR_DIRECT -> MorandiGreen
        AiEndpointChannel.USB_TUNNEL -> if (isFourTabMode) MorandiPurple else MorandiGreen
        AiEndpointChannel.LAN_WIFI -> MorandiTeal
        AiEndpointChannel.CLOUD_API -> MorandiBlue
    }
}

private fun iconForChannel(channel: AiEndpointChannel) = when (channel) {
    AiEndpointChannel.EMULATOR_DIRECT -> Icons.Outlined.Devices
    AiEndpointChannel.USB_TUNNEL -> Icons.Outlined.Usb
    AiEndpointChannel.LAN_WIFI -> Icons.Outlined.Wifi
    AiEndpointChannel.CLOUD_API -> Icons.Outlined.CloudQueue
}
