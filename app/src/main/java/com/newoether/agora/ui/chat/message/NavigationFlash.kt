package com.newoether.agora.ui.chat.message

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

/** Tint the surface only. A newly hydrated target starts lit, with no entrance delay. */
@Composable
internal fun navigationFill(active: Boolean, base: Color): Color {
    val colors = MaterialTheme.colorScheme
    val target = when {
        base == Color.Transparent -> colors.primary.copy(alpha = if (active) 0.105f else 0f)
        !active -> base
        base.luminance() > 0.92f -> lerp(base, colors.primary, 0.12f)
        else -> lerp(base, Color.White, if (base.luminance() > 0.55f) 0.42f else 0.14f)
    }
    return animateColorAsState(target, tween(if (active) 85 else 410), label = "navigationFill").value
}
