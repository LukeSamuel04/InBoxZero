package com.example.inboxzero.ui.components.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.inboxzero.ui.components.shared.switches.PrimarySwitch
import com.example.inboxzero.ui.components.shared.switches.SecondarySwitch

/**
 * 开关型设置项组件
 */
@Composable
fun SettingSwitchItem(
    title: String,
    isChecked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    usePrimarySwitch: Boolean = false,
    thumbIcon: ImageVector? = null
) {
    SettingItemBase(
        title = title,
        subtitle = subtitle,
        enabled = enabled,
        modifier = modifier,
        leadingIcon = leadingIcon,
        onClick = if (enabled) {
            { onCheckedChange(!isChecked) }
        } else null,
        trailingContent = {
            if (usePrimarySwitch) {
                PrimarySwitch(
                    checked = isChecked,
                    onCheckedChange = onCheckedChange,
                    thumbIcon = thumbIcon,
                    enabled = enabled
                )
            } else {
                SecondarySwitch(
                    checked = isChecked,
                    onCheckedChange = onCheckedChange,
                    enabled = enabled
                )
            }
        }
    )
}
