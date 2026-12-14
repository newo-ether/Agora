package com.newoether.agora.ui.chat.message

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import kotlinx.coroutines.delay

@Composable
internal fun navigationFlash(active: Boolean, bubble: Shape? = null): Modifier {
    if (!active) return Modifier
    val color = MaterialTheme.colorScheme.primary
    val animate = LocalAgoraMotionPolicy.current.allowSpatialTransitions
    val intensity = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(animate) {
        if (animate) {
            intensity.animateTo(1f, tween(140))
            delay(300)
            intensity.animateTo(0f, tween(460))
        } else intensity.snapTo(1f)
    }
    return Modifier.drawWithContent {
        drawContent()
        val accent = color.copy(alpha = intensity.value * .88f)
        if (bubble != null) {
            drawOutline(bubble.createOutline(size, layoutDirection, this), accent, style = Stroke(4.dp.toPx()))
        } else {
            val x = if (layoutDirection == LayoutDirection.Ltr) 2.dp.toPx() else size.width - 2.dp.toPx()
            drawLine(accent, Offset(x, 0f), Offset(x, size.height), 3.dp.toPx())
        }
    }
}
