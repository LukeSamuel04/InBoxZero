package com.example.inboxzero.ui.components.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp

/**
 * 动作触发型设置项组件（附带极简右向箭头指示可点击性）
 */
@Composable
fun SettingActionItem(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    showChevron: Boolean = true
) {
    SettingItemBase(
        title = title,
        subtitle = subtitle,
        enabled = enabled,
        modifier = modifier,
        leadingIcon = leadingIcon,
        onClick = onClick,
        titleColor = titleColor,
        trailingContent = if (showChevron) {
            {
                Text(
                    text = "▸",
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
                    color = titleColor.copy(alpha = 0.55f)
                )
            }
        } else null
    )
}
