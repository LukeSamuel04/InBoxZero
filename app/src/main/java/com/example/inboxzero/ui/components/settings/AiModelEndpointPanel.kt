package com.example.inboxzero.ui.components.settings

import android.widget.Toast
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.ui.components.shared.dropdowns.SecondaryDropdown
import com.example.inboxzero.ui.components.shared.pillrows.SegmentedPillRow
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiGreen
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
 * 职责：承载总开关、三段式连接模式切换（本机隧道 / 局域网 / 线上 API）、
 * 模型列表刷新选择器、密钥录入、连接测速状态条与离线兜底策略。
 */
@Composable
fun AiModelEndpointPanel(
    isAiEngineEnabled: Boolean,
    onAiEngineEnabledChange: (Boolean) -> Unit,
    selectedEndpointMode: Int,
    onEndpointModeChange: (Int) -> Unit,
    localAvailableModels: List<String>,
    selectedLocalModel: String,
    onLocalModelSelected: (String) -> Unit,
    onActivePreviewModelChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current

    // 局域网与云端模式 UI 状态（当前阶段用于完整视觉与交互走查，下一步无缝绑定底层持久化与网络探测）
    var lanUrlDraft by rememberSaveable { mutableStateOf("http://192.168.1.100:11434/v1") }
    var selectedLanModel by rememberSaveable { mutableStateOf(selectedLocalModel) }

    var cloudProviderIndex by rememberSaveable { mutableIntStateOf(0) }
    var cloudUrlDraft by rememberSaveable { mutableStateOf(CLOUD_PROVIDER_PRESETS[0].defaultUrl) }
    var cloudApiKeyDraft by rememberSaveable { mutableStateOf("") }
    var cloudModelDraft by rememberSaveable {
        mutableStateOf(CLOUD_PROVIDER_PRESETS[0].candidateModels.first())
    }

    var offlineStrategyIndex by rememberSaveable { mutableIntStateOf(0) }
    var hasClickedTestPreview by rememberSaveable { mutableStateOf(false) }

    val currentPreviewModel = when (selectedEndpointMode) {
        0 -> selectedLocalModel
        1 -> selectedLanModel
        else -> cloudModelDraft.ifBlank { "cloud-model" }
    }
    onActivePreviewModelChange(currentPreviewModel)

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

        // 2. 开启状态下平滑展开连接端点工作台
        AnimatedVisibility(
            visible = isAiEngineEnabled,
            enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
            exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingItemDivider()
                Spacer(modifier = Modifier.height(10.dp))

                // 2A. 端点模式切换胶囊 (本机隧道 / 局域网 / 线上 API)
                SettingFieldHeader(label = strings.aiEndpointModeLabel)
                Spacer(modifier = Modifier.height(8.dp))

                SegmentedPillRow(
                    options = strings.aiEndpointModeTabs,
                    selectedIndex = selectedEndpointMode,
                    onOptionSelected = { newMode ->
                        onEndpointModeChange(newMode)
                        hasClickedTestPreview = false
                    },
                    optionColors = listOf(MorandiGreen, MorandiTeal, MorandiBlue)
                )

                Spacer(modifier = Modifier.height(12.dp))

                // 2B. 内嵌式端点参数子卡片
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.65f))
                        .border(
                            width = 0.8.dp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.13f),
                            shape = RoundedCornerShape(11.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                ) {
                    AnimatedContent(
                        targetState = selectedEndpointMode,
                        transitionSpec = {
                            fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) togetherWith
                                fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium))
                        },
                        label = "EndpointModeFields"
                    ) { mode ->
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            when (mode) {
                                // --- 模式 0：本机 ADB 隧道 ---
                                0 -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SettingFieldHeader(
                                            label = strings.aiLocalTunnelLabel,
                                            trailingAction = {
                                                EndpointTagBadge(
                                                    text = strings.aiLocalTunnelBadge,
                                                    accentColor = MorandiGreen
                                                )
                                            }
                                        )
                                        SettingInputField(
                                            value = "http://127.0.0.1:11434/v1",
                                            onValueChange = {},
                                            readOnly = true
                                        )
                                    }

                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SettingFieldHeader(
                                            label = strings.itemAiModel,
                                            trailingAction = {
                                                MiniActionChip(
                                                    text = strings.aiBtnRefreshModels,
                                                    accentColor = MorandiBlue,
                                                    onClick = {
                                                        Toast.makeText(
                                                            context,
                                                            strings.aiConnectionStatusUiPreview,
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                )
                                            }
                                        )
                                        SettingSelectBox(
                                            options = localAvailableModels,
                                            selectedOption = selectedLocalModel,
                                            onOptionSelected = onLocalModelSelected
                                        )
                                    }
                                }

                                // --- 模式 1：局域网算力主机 ---
                                1 -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SettingFieldHeader(label = strings.aiLanUrlLabel)
                                        SettingInputField(
                                            value = lanUrlDraft,
                                            onValueChange = { lanUrlDraft = it },
                                            placeholder = strings.aiLanUrlPlaceholder
                                        )
                                    }

                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SettingFieldHeader(
                                            label = strings.itemAiModel,
                                            trailingAction = {
                                                MiniActionChip(
                                                    text = strings.aiBtnRefreshModels,
                                                    accentColor = MorandiTeal,
                                                    onClick = {
                                                        Toast.makeText(
                                                            context,
                                                            strings.aiConnectionStatusUiPreview,
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                )
                                            }
                                        )
                                        SettingSelectBox(
                                            options = localAvailableModels,
                                            selectedOption = selectedLanModel,
                                            onOptionSelected = { selectedLanModel = it }
                                        )
                                    }
                                }

                                // --- 模式 2：线上云端兼容 API ---
                                else -> {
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
                                }
                            }

                            // 2C. 底部连通状态提示 + [⚡ 测试连接] 按钮行
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (hasClickedTestPreview) {
                                        strings.aiConnectionStatusUiPreview
                                    } else {
                                        strings.aiConnectionStatusIdle
                                    },
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.2.sp),
                                    color = if (hasClickedTestPreview) {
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
                                    onClick = { hasClickedTestPreview = true }
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                SettingItemDivider()

                // 2D. 断网离线兜底策略
                SettingItemBase(
                    title = strings.aiOfflineStrategyLabel,
                    subtitle = strings.aiOfflineStrategySub,
                    trailingContent = {
                        val currentStrategy = strings.aiOfflineStrategyOptions.getOrElse(offlineStrategyIndex) {
                            strings.aiOfflineStrategyOptions.first()
                        }
                        SecondaryDropdown(
                            options = strings.aiOfflineStrategyOptions,
                            selectedOption = currentStrategy,
                            onOptionSelected = { chosen ->
                                val idx = strings.aiOfflineStrategyOptions.indexOf(chosen)
                                if (idx != -1) offlineStrategyIndex = idx
                            }
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun EndpointTagBadge(
    text: String,
    accentColor: Color
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(accentColor.copy(alpha = 0.14f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            fontWeight = FontWeight.Bold,
            color = accentColor
        )
    }
}

@Composable
private fun MiniActionChip(
    text: String,
    accentColor: Color,
    filled: Boolean = false,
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
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(width = 0.8.dp, color = border, shape = RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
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
