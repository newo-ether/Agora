package com.newoether.agora.data.repository

import com.newoether.agora.data.DEFAULT_SIDEBAR_WIDTH_DP
import com.newoether.agora.data.saveSidebarWidthDp
import com.newoether.agora.data.sidebarWidthDp
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

internal fun SettingsRepository.sidebarWidthDpFlow(): StateFlow<Int> =
    publication.hot(settingsManager.sidebarWidthDp, DEFAULT_SIDEBAR_WIDTH_DP)

internal fun SettingsRepository.setSidebarWidthDp(widthDp: Int) = scope.launch {
    settingsManager.saveSidebarWidthDp(widthDp)
}
