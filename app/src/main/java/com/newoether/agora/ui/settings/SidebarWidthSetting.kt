package com.newoether.agora.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ViewColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.data.DEFAULT_SIDEBAR_WIDTH_DP
import com.newoether.agora.data.SIDEBAR_WIDTH_PRESETS
import com.newoether.agora.data.repository.AppearanceSettings

@Composable
internal fun SidebarWidthSettingsGroup(appearance: AppearanceSettings) {
    SettingsGroup(
        title = stringResource(R.string.appearance_interface),
        items = listOf({ SidebarWidthSetting(appearance) }),
    )
}

@Composable
private fun SidebarWidthSetting(appearance: AppearanceSettings) {
    val sidebarWidthDp by appearance.sidebarWidthDp.state.collectAsState()
    SettingsChoiceItem(
        title = stringResource(R.string.sidebar_width),
        description = stringResource(R.string.sidebar_width_desc),
        icon = Icons.Rounded.ViewColumn,
        selected = sidebarWidthDp,
        selectedLabel = stringResource(R.string.sidebar_width_value, sidebarWidthDp),
        choices = SIDEBAR_WIDTH_PRESETS.map { width ->
            val label = if (width == DEFAULT_SIDEBAR_WIDTH_DP) R.string.sidebar_width_default_value
                else R.string.sidebar_width_value
            width to stringResource(label, width)
        },
    ) { width ->
        if (width != sidebarWidthDp) appearance.sidebarWidthDp.set(width)
    }
}
