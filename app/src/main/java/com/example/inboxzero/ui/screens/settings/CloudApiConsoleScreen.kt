package com.example.inboxzero.ui.screens.settings

import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inboxzero.data.model.CloudApiProfile
import com.example.inboxzero.data.model.CloudProviderType
import com.example.inboxzero.ui.components.settings.cloud.CloudProfileEditorCard
import com.example.inboxzero.ui.components.settings.cloud.SavedCloudProfileCard
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiBlue

/**
 * 线上云端 API 独立二级管理控制台页面 (Cloud API Management Console Screen)
 *
 * 将复杂的服务商选择、代理地址、API Key 粘贴与连接验证从设置主页彻底剥离至此专门控制台，
 * 保障设置主页仅承载高频轻量的配置选择与活性状态展示。
 */
@Composable
fun CloudApiConsoleScreen(
    savedProfiles: List<CloudApiProfile>,
    activeProfileId: String?,
    onSelectActiveProfile: (String) -> Unit,
    onSaveProfile: (existingId: String?, provider: CloudProviderType, baseUrl: String, apiKey: String, modelName: String) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onNavigateBack)

    val strings = LocalAppStrings.current
    val context = LocalContext.current

    var editingProfileId by rememberSaveable { mutableStateOf<String?>(null) }
    var isAddFormExpanded by rememberSaveable { mutableStateOf(savedProfiles.isEmpty()) }

    // 当列表被删空时，自动重新展开新增表单
    LaunchedEffect(savedProfiles.isEmpty()) {
        if (savedProfiles.isEmpty()) {
            editingProfileId = null
            isAddFormExpanded = true
        }
    }

    val editingTarget = savedProfiles.firstOrNull { it.id == editingProfileId }
    val showEditor = (editingTarget != null) || isAddFormExpanded

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // 1. 顶部返回导航头
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(
                        width = 0.8.dp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f),
                        shape = CircleShape
                    )
                    .clickable(onClick = onNavigateBack)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(19.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = strings.cloudConsoleTitle,
                    style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp),
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = strings.cloudConsoleSubtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.8.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.76f)
                )
            }
        }

        // 2. 可滚动控制台内容区
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp)
        ) {
            // 上半区：已可用云端配置列表
            if (savedProfiles.isNotEmpty()) {
                Text(
                    text = strings.cloudSectionSavedList,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    modifier = Modifier.padding(start = 2.dp, bottom = 2.dp)
                )

                savedProfiles.forEach { profile ->
                    SavedCloudProfileCard(
                        profile = profile,
                        isActive = (profile.id == activeProfileId),
                        onSelectAsActive = { onSelectActiveProfile(profile.id) },
                        onEditClick = {
                            editingProfileId = profile.id
                            isAddFormExpanded = false
                        },
                        onDeleteClick = {
                            if (editingProfileId == profile.id) {
                                editingProfileId = null
                            }
                            onDeleteProfile(profile.id)
                        }
                    )
                }

                // 折叠状态下展示「+ 新增线上 API 服务」召唤卡片
                if (!showEditor) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MorandiBlue.copy(alpha = 0.08f))
                            .border(
                                width = 1.dp,
                                color = MorandiBlue.copy(alpha = 0.38f),
                                shape = RoundedCornerShape(14.dp)
                            )
                            .clickable {
                                editingProfileId = null
                                isAddFormExpanded = true
                            }
                            .padding(vertical = 13.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = null,
                            tint = MorandiBlue,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = strings.cloudBtnAddAnother.removePrefix("+ ").trim(),
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                            fontWeight = FontWeight.Bold,
                            color = MorandiBlue
                        )
                    }
                }
            }

            // 下半区：新增 / 编辑表单卡片
            AnimatedVisibility(
                visible = showEditor,
                enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
            ) {
                CloudProfileEditorCard(
                    editingProfile = editingTarget,
                    canCancel = savedProfiles.isNotEmpty(),
                    onVerifyAndSave = { provider, baseUrl, apiKey, modelName ->
                        onSaveProfile(editingTarget?.id, provider, baseUrl, apiKey, modelName)
                        val wasFirstProfile = savedProfiles.isEmpty()
                        editingProfileId = null
                        isAddFormExpanded = false
                        if (wasFirstProfile) {
                            onNavigateBack()
                        }
                    },
                    onFetchRemoteModelsClick = { _, _, _ ->
                        Toast.makeText(
                            context,
                            strings.aiConnectionStatusUiPreview,
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    onCancelClick = {
                        editingProfileId = null
                        isAddFormExpanded = false
                    }
                )
            }

            Spacer(modifier = Modifier.height(36.dp))
        }
    }
}
