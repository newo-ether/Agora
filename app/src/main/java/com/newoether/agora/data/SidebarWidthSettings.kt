package com.newoether.agora.data

internal val SIDEBAR_WIDTH_PRESETS = MIN_SIDEBAR_WIDTH_DP..MAX_SIDEBAR_WIDTH_DP step 20

internal fun normalizeSidebarWidthDp(widthDp: Int): Int {
    val step = SIDEBAR_WIDTH_PRESETS.step
    val offset = widthDp.coerceIn(MIN_SIDEBAR_WIDTH_DP, MAX_SIDEBAR_WIDTH_DP) - MIN_SIDEBAR_WIDTH_DP
    return MIN_SIDEBAR_WIDTH_DP + (offset + step / 2) / step * step
}
