package com.example.inboxzero.ui.components.settings.cloud

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.data.model.CloudApiProfile
import com.example.inboxzero.data.model.CloudProviderType
import com.example.inboxzero.ui.components.settings.SettingFieldHeader
import com.example.inboxzero.ui.components.settings.SettingInputField
import com.example.inboxzero.ui.components.settings.SettingMiniChip
import com.example.inboxzero.ui.components.settings.SettingSelectBox
import com.example.inboxzero.ui.screens.settings.CloudBannerKind
import com.example.inboxzero.ui.screens.settings.CloudEditorFeedback
import com.example.inboxzero.ui.theme.AppStrings
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiGreen
import com.example.inboxzero.ui.theme.MorandiRed
import com.example.inboxzero.ui.theme.MorandiTeal

/**
 * 线上云端 API 新增/编辑表单卡片 (Cloud Profile Editor Card)
 *
 * 渐进式减负设计：
 * 1. 首位默认选中 Google Gemini (AI Studio)；
 * 2. 选择官方预设服务商时默认隐藏冗长的 Base URL 输入框，仅在点击右上角 `[自定义代理]` 或选择「自定义兼容接口」时才平滑展开；
 * 3. 支持预设下拉、`[↻ 拉取模型]` 实时获取远端清洗模型表与手动输入自由切换；
 * 4. 点击 `[⚡ 验证连通并保存]` 执行真实网络握手，仅验证通过后才写入本机安全沙盒。
 */
@Composable
fun CloudProfileEditorCard(
    editingProfile: CloudApiProfile?,
    canCancel: Boolean,
    isFetchingModels: Boolean,
    isVerifying: Boolean,
    editorFeedback: CloudEditorFeedback?,
    resolveFetchedModels: (CloudProviderType, String) -> List<String>,
    onClearFeedback: () -> Unit,
    onFetchRemoteModels: (
        provider: CloudProviderType,
        baseUrl: String,
        apiKey: String,
        onModelsFetched: (List<String>) -> Unit
    ) -> Unit,
    onVerifyAndSave: (
        provider: CloudProviderType,
        baseUrl: String,
        apiKey: String,
        modelName: String
    ) -> Unit,
    onCancelClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val providerTypes = CloudProviderType.entries
    val providerLabels = strings.aiCloudProviders

    var providerIndex by rememberSaveable(editingProfile?.id) {
        mutableIntStateOf(
            editingProfile?.provider?.ordinal ?: CloudProviderType.GEMINI.ordinal
        )
    }
    val currentProvider = providerTypes.getOrElse(providerIndex) { CloudProviderType.GEMINI }

    var customUrlDraft by rememberSaveable(editingProfile?.id) {
        mutableStateOf(editingProfile?.baseUrl ?: currentProvider.defaultBaseUrl)
    }
    var showProxyUrlOverride by rememberSaveable(editingProfile?.id) {
        mutableStateOf(
            editingProfile != null &&
                editingProfile.baseUrl.isNotBlank() &&
                editingProfile.baseUrl != editingProfile.provider.defaultBaseUrl
        )
    }

    var apiKeyDraft by rememberSaveable(editingProfile?.id) {
        mutableStateOf(editingProfile?.apiKey.orEmpty())
    }

    val isUrlFieldVisible = currentProvider.requiresExplicitUrl || showProxyUrlOverride
    val effectiveBaseUrl = if (isUrlFieldVisible) {
        customUrlDraft.trim()
    } else {
        currentProvider.defaultBaseUrl
    }

    val fetchedModels = resolveFetchedModels(currentProvider, effectiveBaseUrl)
    val dropdownCandidates = fetchedModels.ifEmpty { currentProvider.presetModels }

    var modelDraft by rememberSaveable(editingProfile?.id) {
        mutableStateOf(
            editingProfile?.modelName
                ?: currentProvider.presetModels.firstOrNull().orEmpty()
        )
    }
    var useManualModelInput by rememberSaveable(editingProfile?.id) {
        mutableStateOf(
            if (editingProfile != null) {
                dropdownCandidates.isEmpty() || editingProfile.modelName !in dropdownCandidates
            } else {
                dropdownCandidates.isEmpty()
            }
        )
    }

    // 切换服务商时自动同步官方默认 URL 与默认候选模型
    LaunchedEffect(providerIndex) {
        if (editingProfile == null || currentProvider != editingProfile.provider) {
            customUrlDraft = currentProvider.defaultBaseUrl
            if (!currentProvider.requiresExplicitUrl) {
                showProxyUrlOverride = false
            }
            val nextCandidates = resolveFetchedModels(
                currentProvider,
                currentProvider.defaultBaseUrl
            ).ifEmpty { currentProvider.presetModels }
            val firstModel = nextCandidates.firstOrNull()
            if (firstModel != null) {
                modelDraft = firstModel
                useManualModelInput = false
            } else {
                modelDraft = ""
                useManualModelInput = true
            }
            onClearFeedback()
        }
    }

    val isBusy = isFetchingModels || isVerifying

    Column(
        verticalArrangement = Arrangement.spacedBy(13.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(
                width = 0.9.dp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.14f),
                shape = RoundedCornerShape(16.dp)
            )
            .padding(horizontal = 16.dp, vertical = 16.dp)
    ) {
        Text(
            text = if (editingProfile != null) strings.cloudEditorTitleEdit else strings.cloudEditorTitleAdd,
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.5.sp),
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )

        // 1. 云服务提供商选择 + 可选「自定义代理」小开关
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SettingFieldHeader(
                label = strings.aiCloudProviderLabel,
                trailingAction = if (!currentProvider.requiresExplicitUrl) {
                    {
                        SettingMiniChip(
                            text = if (showProxyUrlOverride) {
                                strings.cloudBtnHideProxy
                            } else {
                                strings.cloudBtnCustomProxy
                            },
                            accentColor = MorandiTeal,
                            enabled = !isVerifying,
                            onClick = {
                                showProxyUrlOverride = !showProxyUrlOverride
                                if (!showProxyUrlOverride) {
                                    customUrlDraft = currentProvider.defaultBaseUrl
                                }
                                onClearFeedback()
                            }
                        )
                    }
                } else null
            )

            val safeLabelIdx = providerIndex.coerceIn(0, providerLabels.lastIndex)
            SettingSelectBox(
                options = providerLabels,
                selectedOption = providerLabels[safeLabelIdx],
                onOptionSelected = { chosenLabel ->
                    if (!isVerifying) {
                        val idx = providerLabels.indexOf(chosenLabel)
                        if (idx != -1) {
                            providerIndex = idx
                        }
                    }
                }
            )
        }

        // 2. 接口地址（官方预设默认隐藏，仅开启自定义代理或选自定义接口时展开）
        AnimatedVisibility(
            visible = isUrlFieldVisible,
            enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
            exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SettingFieldHeader(label = strings.aiCloudUrlLabel)
                SettingInputField(
                    value = customUrlDraft,
                    onValueChange = {
                        customUrlDraft = it
                        onClearFeedback()
                    },
                    placeholder = "https://api.example.com/v1"
                )
            }
        }

        // 3. 接口密钥 (API Key)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SettingFieldHeader(label = strings.aiCloudApiKeyLabel)
            SettingInputField(
                value = apiKeyDraft,
                onValueChange = {
                    apiKeyDraft = it
                    onClearFeedback()
                },
                placeholder = strings.aiCloudApiKeyPlaceholder.replace(
                    "%s",
                    currentProvider.keyPrefixHint
                ),
                isSecret = true
            )
        }

        // 4. 对话推理模型（支持推荐/远端拉取下拉列表与手动输入一键切换）
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val hasModelList = dropdownCandidates.isNotEmpty()
            SettingFieldHeader(
                label = strings.itemAiModel,
                trailingAction = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (hasModelList) {
                            SettingMiniChip(
                                text = if (useManualModelInput) {
                                    strings.cloudBtnPresetModel
                                } else {
                                    strings.cloudBtnManualModel
                                },
                                accentColor = MorandiTeal,
                                enabled = !isBusy,
                                onClick = {
                                    useManualModelInput = !useManualModelInput
                                    if (!useManualModelInput &&
                                        (modelDraft.isBlank() || modelDraft !in dropdownCandidates)
                                    ) {
                                        modelDraft = dropdownCandidates.first()
                                    }
                                    onClearFeedback()
                                }
                            )
                        }
                        SettingMiniChip(
                            text = if (isFetchingModels) {
                                strings.cloudBtnFetchingModels
                            } else {
                                strings.cloudBtnFetchModels
                            },
                            accentColor = MorandiBlue,
                            enabled = !isBusy,
                            onClick = {
                                onFetchRemoteModels(
                                    currentProvider,
                                    effectiveBaseUrl,
                                    apiKeyDraft.trim()
                                ) { remoteModels ->
                                    useManualModelInput = false
                                    if (modelDraft.isBlank() || modelDraft !in remoteModels) {
                                        modelDraft = remoteModels.first()
                                    }
                                }
                            }
                        )
                    }
                }
            )

            if (hasModelList && !useManualModelInput) {
                val selectedInDropdown = if (modelDraft in dropdownCandidates) {
                    modelDraft
                } else {
                    dropdownCandidates.first()
                }
                SettingSelectBox(
                    options = dropdownCandidates,
                    selectedOption = selectedInDropdown,
                    onOptionSelected = {
                        modelDraft = it
                        onClearFeedback()
                    }
                )
            } else {
                SettingInputField(
                    value = modelDraft,
                    onValueChange = {
                        modelDraft = it
                        onClearFeedback()
                    },
                    placeholder = strings.aiCustomModelPlaceholder
                )
            }
        }

        // 5. 实时远端拉取或验证连通反馈提示条
        editorFeedback?.let { banner ->
            Text(
                text = formatCloudFeedbackText(banner, strings),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.4.sp),
                fontWeight = FontWeight.Medium,
                color = if (banner.isSuccess) MorandiGreen else MorandiRed
            )
        }

        // 6. 底部主操作栏（验证连通并保存 + 可选取消）
        val solidBtnColor = lerp(MorandiBlue, Color.Black, 0.12f)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (canCancel) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .height(42.dp)
                        .alpha(if (!isVerifying) 1f else 0.50f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.08f))
                        .clickable(enabled = !isVerifying) {
                            onClearFeedback()
                            onCancelClick()
                        }
                        .padding(horizontal = 18.dp)
                ) {
                    Text(
                        text = strings.cloudBtnCancelEdit,
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
                    .alpha(if (!isBusy) 1f else 0.72f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(solidBtnColor)
                    .clickable(enabled = !isBusy) {
                        val effectiveModel = if (dropdownCandidates.isNotEmpty() && !useManualModelInput) {
                            if (modelDraft in dropdownCandidates) modelDraft else dropdownCandidates.first()
                        } else {
                            modelDraft.trim()
                        }
                        onVerifyAndSave(
                            currentProvider,
                            effectiveBaseUrl.trim(),
                            apiKeyDraft.trim(),
                            effectiveModel.trim()
                        )
                    }
            ) {
                Text(
                    text = if (isVerifying) strings.cloudBtnVerifying else strings.cloudBtnVerifyAndSave,
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.2.sp),
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }
    }
}

private fun formatCloudFeedbackText(
    feedback: CloudEditorFeedback,
    strings: AppStrings
): String {
    return when (feedback.kind) {
        CloudBannerKind.MISSING_AUTH_FOR_FETCH -> strings.cloudFetchHintMissingAuth
        CloudBannerKind.MISSING_FIELDS_FOR_SAVE -> strings.cloudVerifyHintMissingFields
        CloudBannerKind.FETCH_SUCCESS -> String.format(strings.cloudFetchHintSuccess, feedback.count)
        CloudBannerKind.FETCH_EMPTY -> strings.cloudFetchHintEmpty
        CloudBannerKind.VERIFY_SAVED -> String.format(strings.cloudVerifySuccessSaved, feedback.latencyMs)
        CloudBannerKind.ERROR_AUTH -> strings.cloudVerifyErrorAuth
        CloudBannerKind.ERROR_INSUFFICIENT_BALANCE -> strings.cloudVerifyErrorInsufficientBalance
        CloudBannerKind.ERROR_MODEL_NOT_FOUND -> String.format(
            strings.cloudVerifyErrorModelNotFound,
            feedback.modelName
        )
        CloudBannerKind.ERROR_NETWORK -> strings.cloudVerifyErrorNetwork
        CloudBannerKind.ERROR_GENERIC -> strings.cloudVerifyErrorGeneric
    }
}
