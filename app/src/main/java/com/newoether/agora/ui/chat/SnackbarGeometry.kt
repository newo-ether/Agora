package com.newoether.agora.ui.chat

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal fun drawerSnackbarAnchor(heightPx: Int, topPx: Float, density: Float): Float {
    if (heightPx <= 0 || !topPx.isFinite() || !density.isFinite() || density <= 0f) return 0f
    return (heightPx - topPx.coerceIn(0f, heightPx.toFloat())) / density
}

internal fun Dp.safeSnackbarInset(): Dp = if (value.isFinite() && value > 0f) this else 0.dp

internal fun chatSnackbarAnchor(
    drawerProgress: Float,
    expanded: Boolean,
    bottomBar: Dp,
    settingsButton: Float,
    bottomInset: Dp,
): Dp {
    val bar = bottomBar.safeSnackbarInset()
    if (!drawerProgress.isFinite() || drawerProgress <= 0.5f) {
        return if (expanded) bottomInset.safeSnackbarInset() + 74.dp else (bar - 4.dp).safeSnackbarInset()
    }
    val t = ((drawerProgress - 0.5f) * 2f).coerceAtMost(1f)
    return (bar * (1f - t) + settingsButton.dp.safeSnackbarInset() * t).safeSnackbarInset()
}
