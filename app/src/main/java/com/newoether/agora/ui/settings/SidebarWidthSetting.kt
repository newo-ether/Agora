package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ViewColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.DEFAULT_SIDEBAR_WIDTH_DP
import com.newoether.agora.data.SIDEBAR_WIDTH_PRESETS
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.data.repository.setSidebarWidthDp
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem

@Composable
internal fun SidebarWidthSettingsGroup(settings: SettingsRepository) {
    SettingsGroup(
        title = stringResource(R.string.appearance_interface),
        items = listOf({ SidebarWidthSetting(settings) }),
    )
}

@Composable
private fun SidebarWidthSetting(settings: SettingsRepository) {
    val sidebarWidthDp by settings.sidebarWidthDp.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    SettingsItem(
        headlineContent = { Text(stringResource(R.string.sidebar_width)) },
        supportingContent = { Text(stringResource(R.string.sidebar_width_desc)) },
        leadingContent = { Icon(Icons.Rounded.ViewColumn, null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = {
            Box {
                Text(
                    stringResource(R.string.sidebar_width_value, sidebarWidthDp),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.width(96.dp).padding(end = 4.dp),
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                AgoraDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 16.dp,
                ) {
                    for (widthDp in SIDEBAR_WIDTH_PRESETS) {
                        val isSelected = widthDp == sidebarWidthDp
                        val labelRes = if (widthDp == DEFAULT_SIDEBAR_WIDTH_DP) {
                            R.string.sidebar_width_default_value
                        } else {
                            R.string.sidebar_width_value
                        }
                        AgoraDropdownMenuItem(
                            text = { Text(stringResource(labelRes, widthDp)) },
                            modifier = Modifier.semantics { selected = isSelected },
                            leadingIcon = {
                                if (isSelected) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                            },
                            onClick = {
                                if (!isSelected) settings.setSidebarWidthDp(widthDp)
                                expanded = false
                            },
                        )
                    }
                }
            }
        },
        modifier = Modifier.clickable(role = Role.Button) { expanded = true },
    )
}
