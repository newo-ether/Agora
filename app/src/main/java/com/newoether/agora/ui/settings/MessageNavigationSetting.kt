package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.data.repository.AppearanceSettings

@Composable
internal fun MessageNavigationSetting(appearance: AppearanceSettings) {
    val enabled by appearance.messageNavigation.state.collectAsState()
    SettingsItem(
        headlineContent = { Text(stringResource(R.string.message_navigation_rail)) },
        supportingContent = { Text(stringResource(R.string.message_navigation_rail_desc)) },
        leadingContent = { Icon(Icons.Rounded.SwapVert, null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = { Switch(enabled, { appearance.messageNavigation.set(it) }) },
        modifier = Modifier.clickable { appearance.messageNavigation.set(!enabled) },
    )
}
