package com.newoether.agora.ui.settings

import androidx.compose.animation.animateColor
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy

@Composable
internal fun SettingsSelectionPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selectedContainerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    selectedContentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
) {
    val colors = MaterialTheme.colorScheme
    val selection = updateTransition(selected, label = "pill-selection")
    val fill by selection.animateColor({ tween(220) }, label = "fill") {
        if (it) selectedContainerColor else selectedContainerColor.copy(alpha = 0f)
    }
    val content by selection.animateColor({ tween(220) }, label = "content") {
        if (it) selectedContentColor else colors.onSurfaceVariant
    }
    val outline by selection.animateColor({ tween(220) }, label = "outline") {
        colors.outline.copy(alpha = if (it) 0f else 1f)
    }
    val spatial = LocalAgoraMotionPolicy.current.allowSpatialTransitions
    val progress by selection.animateFloat(
        { tween(270, easing = LinearEasing) },
        label = "check",
    ) { if (it) 1f else 0f }
    FilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = CircleShape,
        border = BorderStroke(1.dp, if (enabled) outline else outline.copy(alpha = outline.alpha * 0.38f)),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = fill,
            selectedContainerColor = fill,
            labelColor = content,
            selectedLabelColor = content,
            iconColor = content,
            selectedLeadingIconColor = content,
        ),
        leadingIcon = {
            val ink = LocalContentColor.current
            Canvas(
                Modifier.size(FilterChipDefaults.IconSize)
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
            ) {
                val p = if (spatial) progress else if (selected) 1f else 0f
                val unit = size.minDimension / 24f
                // Fill the ring inward, then cut the two strokes out of the disc.
                val width = unit * (2f + 8f * (p / 0.3f).coerceAtMost(1f))
                drawCircle(ink, radius = 10f * unit - width / 2, style = Stroke(width))
                val tick = ((p - 0.25f) / 0.75f).coerceIn(0f, 1f)
                if (tick > 0f) {
                    val start = Offset(6.5f, 12f) * unit
                    val corner = Offset(10f, 15.5f) * unit
                    val end = Offset(17.5f, 8f) * unit
                    fun stroke(from: Offset, to: Offset, fraction: Float) {
                        drawLine(
                            Color.Black, from, lerp(from, to, fraction), 2f * unit,
                            cap = StrokeCap.Round, blendMode = BlendMode.Clear,
                        )
                    }
                    stroke(start, corner, (tick / 0.32f).coerceAtMost(1f))
                    if (tick > 0.32f) stroke(corner, end, (tick - 0.32f) / 0.68f)
                }
            }
        },
        label = { Text(label) },
    )
}
