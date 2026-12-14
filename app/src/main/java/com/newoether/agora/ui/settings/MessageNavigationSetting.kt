package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.data.messageNavigation
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.data.setMessageNavigation

@Composable
internal fun SettingsRepository.navigationEnabled(): Boolean =
    remember(this) { settingsManager.messageNavigation }.collectAsState(initial = true).value

@Composable
internal fun MessageNavigationSetting(settings: SettingsRepository) {
    val enabled = settings.navigationEnabled()
    SettingsItem(
        headlineContent = { Text(stringResource(R.string.message_navigation_rail)) },
        supportingContent = { Text(stringResource(R.string.message_navigation_rail_desc)) },
        leadingContent = { Icon(Icons.Rounded.SwapVert, null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = { Switch(enabled, { settings.setMessageNavigation(it) }) },
        modifier = Modifier.clickable { settings.setMessageNavigation(!enabled) },
    )
}
