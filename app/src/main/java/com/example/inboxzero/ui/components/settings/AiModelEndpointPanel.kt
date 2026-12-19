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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.core.ai.config.AiEndpointChannel
import com.example.inboxzero.core.ai.config.DegradedRecoveryBatchLimit
import com.example.inboxzero.core.ai.config.DegradedRecoveryWindow
import com.example.inboxzero.core.ai.config.OfflineFallbackMode
import com.example.inboxzero.data.model.CloudApiProfile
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

/**
 * AI 推理引擎与算力连接工作台组件 (AI Model & Endpoint Panel)
 *
 * 全通道极简同构设计：
 * - 模拟器直连 / USB 隧道 / 局域网 / 线上 API 在日常主页均保持统一的「模型选择 + 活性状态灯」两行结构；
 * - 繁琐的线上 API 密钥填写与握手验证下沉至独立的二级 [CloudApiConsoleScreen] 管理控制台。
 */
@Composable
fun AiModelEndpointPanel(
    isAiEngineEnabled: Boolean,
    onAiEngineEnabledChange: (Boolean) -> Unit = {},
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
    cloudProfiles: List<CloudApiProfile>,
    activeCloudProfile: CloudApiProfile?,
    onCloudProfileSelected: (String) -> Unit,
    onCheckCloudHealth: () -> Unit,
    onOpenCloudConsole: () -> Unit,
    offlineFallbackMode: OfflineFallbackMode,
    onOfflineFallbackModeChange: (OfflineFallbackMode) -> Unit,
    degradedRecoveryWindow: DegradedRecoveryWindow = DegradedRecoveryWindow.DEFAULT,
    onDegradedRecoveryWindowChange: (DegradedRecoveryWindow) -> Unit = {},
    degradedRecoveryBatchLimit: DegradedRecoveryBatchLimit = DegradedRecoveryBatchLimit.DEFAULT,
    onDegradedRecoveryBatchLimitChange: (DegradedRecoveryBatchLimit) -> Unit = {},
    onActivePreviewModelChange: (String) -> Unit,
    isHapticEnabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current

    var manualLanIpDraft by rememberSaveable(activeLanDisplayHost) {
        mutableStateOf(activeLanDisplayHost)
    }
    var isManualLanIpExpanded by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(lanScanState) {
        if (lanScanState == LanScanState.NOT_FOUND) {
            isManualLanIpExpanded = true
        }
    }

    val currentPreviewModel = when (selectedChannel) {
        AiEndpointChannel.EMULATOR_DIRECT,
        AiEndpointChannel.USB_TUNNEL -> selectedLocalModel
        AiEndpointChannel.LAN_WIFI -> selectedLanModel.ifBlank { selectedLocalModel }
        AiEndpointChannel.CLOUD_API -> activeCloudProfile?.modelName ?: strings.aiChannelTabCloud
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
        // 1. 当实时 AI 分析尚未启用（如阶段 A / B）时，顶部提示可提前预填并测活云端 API 密钥，不再隐藏下方配置子舱
        AnimatedVisibility(
            visible = !isAiEngineEnabled,
            enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
            exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MorandiTeal.copy(alpha = 0.11f))
                    .border(
                        width = 0.8.dp,
                        color = MorandiTeal.copy(alpha = 0.38f),
                        shape = RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Text(
                    text = strings.aiPreconfigStandbyNotice,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.8.sp, lineHeight = 16.5.sp),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
                )
            }
        }

        // 2. 常驻展示一体化算力与模型内聚子舱（支持首日阶段 A 提前配置并测活云端 API 密钥）
        Column(modifier = Modifier.fillMaxWidth()) {
            Spacer(modifier = Modifier.height(8.dp))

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
                                // --- 通道 A / B：模拟器直连 或 真机 USB 隧道 ---
                                AiEndpointChannel.EMULATOR_DIRECT,
                                AiEndpointChannel.USB_TUNNEL -> {
                                    val isScanning = (localScanState == LocalTunnelScanState.SCANNING)
                                    val isEmulatorChannel = (channel == AiEndpointChannel.EMULATOR_DIRECT)

                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SettingFieldHeader(
                                            label = strings.itemAiModel,
                                            trailingAction = {
                                                SettingMiniChip(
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

                                // --- 通道 C：局域网自动寻机与模型扫描 ---
                                AiEndpointChannel.LAN_WIFI -> {
                                    val isLanScanning = (lanScanState == LanScanState.SCANNING)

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
                                                SettingMiniChip(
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

                                        SettingMiniChip(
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
                                                SettingMiniChip(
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

                                // --- 通道 D：线上云端 API 极简选择与活性显示（配置与密钥下沉至独立管理控制台）---
                                AiEndpointChannel.CLOUD_API -> {
                                    if (cloudProfiles.isEmpty() || activeCloudProfile == null) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 8.dp)
                                        ) {
                                            Text(
                                                text = strings.aiCloudEmptyHint,
                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.2.sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                                            )

                                            val addBtnColor = lerp(MorandiBlue, Color.Black, 0.12f)
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.Center,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(9.dp))
                                                    .background(addBtnColor)
                                                    .clickable(onClick = onOpenCloudConsole)
                                                    .padding(horizontal = 16.dp, vertical = 9.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.Add,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(5.dp))
                                                Text(
                                                    text = strings.aiCloudBtnAddFirst.removePrefix("+ ").trim(),
                                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.2.sp),
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color.White
                                                )
                                            }
                                        }
                                    } else {
                                        val displayOptions = cloudProfiles.map { it.displayTitle }
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            SettingFieldHeader(
                                                label = strings.aiCloudActiveProfileLabel,
                                                trailingAction = {
                                                    SettingMiniChip(
                                                        text = strings.aiCloudBtnOpenConsole,
                                                        accentColor = MorandiBlue,
                                                        filled = true,
                                                        onClick = onOpenCloudConsole
                                                    )
                                                }
                                            )

                                            SettingSelectBox(
                                                options = displayOptions,
                                                selectedOption = activeCloudProfile.displayTitle,
                                                onOptionSelected = { chosenTitle ->
                                                    val idx = displayOptions.indexOf(chosenTitle)
                                                    val target = cloudProfiles.getOrNull(idx)
                                                    if (target != null) {
                                                        onCloudProfileSelected(target.id)
                                                    }
                                                }
                                            )
                                        }

                                        EndpointHealthStatusBar(
                                            status = activeCloudProfile.healthStatus,
                                            latencyMs = activeCloudProfile.lastLatencyMs,
                                            accountTier = activeCloudProfile.accountTier,
                                            onRecheckClick = onCheckCloudHealth
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                SettingItemDivider()

                // 2C. 断网离线兜底策略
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

                val isHeuristicRecoveryEnabled = (offlineFallbackMode == OfflineFallbackMode.LOCAL_HEURISTIC)
                val windowOptions = strings.aiRecoveryWindowOptions
                val currentWindowText = windowOptions.getOrElse(degradedRecoveryWindow.ordinal) {
                    windowOptions.last()
                }

                SettingItemDivider()

                // 2D. 联网补评时间范围（方案 B：常驻显示，切换为“保持待处理队列”时半透明置灰禁用）
                SettingItemBase(
                    title = strings.aiRecoveryWindowLabel,
                    subtitle = strings.aiRecoveryWindowSub,
                    enabled = isHeuristicRecoveryEnabled,
                    trailingContent = {
                        SecondaryDropdown(
                            options = windowOptions,
                            selectedOption = currentWindowText,
                            enabled = isHeuristicRecoveryEnabled,
                            onOptionSelected = { chosen ->
                                val idx = windowOptions.indexOf(chosen)
                                if (idx != -1) {
                                    onDegradedRecoveryWindowChange(DegradedRecoveryWindow.fromIndex(idx))
                                }
                            }
                        )
                    }
                )

                val limitOptions = strings.aiRecoveryBatchLimitOptions
                val currentLimitText = limitOptions.getOrElse(degradedRecoveryBatchLimit.ordinal) {
                    limitOptions.getOrElse(1) { limitOptions.first() }
                }

                SettingItemDivider()

                // 2E. 单次补评数量上限（方案 B：常驻显示，切换为“保持待处理队列”时半透明置灰禁用）
                SettingItemBase(
                    title = strings.aiRecoveryBatchLimitLabel,
                    subtitle = strings.aiRecoveryBatchLimitSub,
                    enabled = isHeuristicRecoveryEnabled,
                    trailingContent = {
                        SecondaryDropdown(
                            options = limitOptions,
                            selectedOption = currentLimitText,
                            enabled = isHeuristicRecoveryEnabled,
                            onOptionSelected = { chosen ->
                                val idx = limitOptions.indexOf(chosen)
                                if (idx != -1) {
                                    onDegradedRecoveryBatchLimitChange(DegradedRecoveryBatchLimit.fromIndex(idx))
                                }
                            }
                        )
                    }
                )
            }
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
