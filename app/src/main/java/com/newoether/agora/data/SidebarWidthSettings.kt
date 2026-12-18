package com.newoether.agora.data

import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal val SIDEBAR_WIDTH_PRESETS = MIN_SIDEBAR_WIDTH_DP..MAX_SIDEBAR_WIDTH_DP step 20

internal val SettingsManager.sidebarWidthDp: Flow<Int>
    get() = context.dataStore.data.map {
        normalizeSidebarWidthDp(it[SIDEBAR_WIDTH_DP] ?: DEFAULT_SIDEBAR_WIDTH_DP)
    }

internal suspend fun SettingsManager.saveSidebarWidthDp(widthDp: Int) {
    context.dataStore.edit { it[SIDEBAR_WIDTH_DP] = normalizeSidebarWidthDp(widthDp) }
}

private fun normalizeSidebarWidthDp(widthDp: Int): Int {
    val step = SIDEBAR_WIDTH_PRESETS.step
    val offset = widthDp.coerceIn(MIN_SIDEBAR_WIDTH_DP, MAX_SIDEBAR_WIDTH_DP) - MIN_SIDEBAR_WIDTH_DP
    return MIN_SIDEBAR_WIDTH_DP + (offset + step / 2) / step * step
}
