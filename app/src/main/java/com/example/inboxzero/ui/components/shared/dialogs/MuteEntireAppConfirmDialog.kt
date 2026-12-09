package com.example.inboxzero.ui.components.shared.dialogs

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.inboxzero.ui.theme.LocalAppStrings
import com.example.inboxzero.ui.theme.MorandiBlue
import com.example.inboxzero.ui.theme.MorandiBlueDark
import com.example.inboxzero.ui.theme.MorandiRed

/**
 * 「🚫 静默此App」整包静默风险警告确认弹窗（方案 A 防呆分流设计）：
 * - 当从「第三方 App 推送卡」触发时（[onSelectMutePushOnly] != null）：
 *   展示三按钮引导分流：`[🔕 仅静默此App推送（推荐）]` + `[🚫 仍要静默整款App]` + `[取消]`；
 * - 当从「无子栏目的服务主卡（6b）」或「规则管理页」触发时（[onSelectMutePushOnly] == null）：
 *   展示标准双按钮确认：`[取消]` + `[🚫 仍要静默整款App]`。
 */
@Composable
fun MuteEntireAppConfirmDialog(
    appDisplayName: String,
    onDismiss: () -> Unit,
    onConfirmMuteWholeApp: () -> Unit,
    onSelectMutePushOnly: (() -> Unit)? = null
) {
    val strings = LocalAppStrings.current
    val isDarkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val recommendedAccent = if (isDarkSurface) MorandiBlue else MorandiBlueDark
    val dangerAccent = if (isDarkSurface) MorandiRed else Color(0xFFB55D5D)

    val safeName = appDisplayName.trim().ifEmpty { "App" }
    val titleText = strings.dialogMuteAppTitleTemplate.replace("%s", safeName)
    val bodyText = if (onSelectMutePushOnly != null) {
        strings.dialogMuteAppBodyFromPushTemplate.replace("%s", safeName)
    } else {
        strings.dialogMuteAppBodyGeneralTemplate.replace("%s", safeName)
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(
                    width = 0.8.dp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.18f),
                    shape = RoundedCornerShape(22.dp)
                )
                .padding(horizontal = 20.dp, vertical = 20.dp)
        ) {
            Text(
                text = titleText,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 16.5.sp,
                    lineHeight = 22.sp
                ),
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = bodyText,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 13.2.sp,
                    lineHeight = 19.2.sp
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.88f)
            )

            Spacer(modifier = Modifier.height(18.dp))

            if (onSelectMutePushOnly != null) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.5.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    // 1. 推荐安全动作：仅静默此App推送
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(recommendedAccent.copy(alpha = 0.16f))
                            .border(
                                width = 0.9.dp,
                                color = recommendedAccent.copy(alpha = 0.58f),
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable(onClick = onSelectMutePushOnly)
                            .padding(horizontal = 14.dp, vertical = 10.5.dp)
                    ) {
                        Text(
                            text = strings.dialogMuteAppBtnPushOnlyRecommended,
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                            fontWeight = FontWeight.Bold,
                            color = recommendedAccent,
                            textAlign = TextAlign.Center
                        )
                    }

                    // 2. 高风险破坏性动作：仍要静默整款App
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(dangerAccent.copy(alpha = 0.12f))
                            .border(
                                width = 0.8.dp,
                                color = dangerAccent.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable(onClick = onConfirmMuteWholeApp)
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = strings.dialogMuteAppBtnConfirmWholeApp,
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.8.sp),
                            fontWeight = FontWeight.Bold,
                            color = dangerAccent,
                            textAlign = TextAlign.Center
                        )
                    }

                    // 3. 取消
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.07f))
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 14.dp, vertical = 9.5.dp)
                    ) {
                        Text(
                            text = strings.dialogMuteAppBtnCancel,
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.6.sp),
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.08f))
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = strings.dialogMuteAppBtnCancel,
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.8.sp),
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1.35f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(dangerAccent.copy(alpha = 0.13f))
                            .border(
                                width = 0.8.dp,
                                color = dangerAccent.copy(alpha = 0.48f),
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable(onClick = onConfirmMuteWholeApp)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = strings.dialogMuteAppBtnConfirmWholeApp,
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.8.sp),
                            fontWeight = FontWeight.Bold,
                            color = dangerAccent,
                            textAlign = TextAlign.Center,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
