package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.data.repository.SettingsRepository

@Composable
internal fun MessageNavigationSetting(settings: SettingsRepository) {
    val enabled by settings.appearance.messageNavigation.state.collectAsState()
    SettingsItem(
        headlineContent = { Text(stringResource(R.string.message_navigation_rail)) },
        supportingContent = { Text(stringResource(R.string.message_navigation_rail_desc)) },
        leadingContent = { Icon(Icons.Rounded.SwapVert, null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = { Switch(enabled, { settings.appearance.messageNavigation.set(it) }) },
        modifier = Modifier.clickable { settings.appearance.messageNavigation.set(!enabled) },
    )
}
