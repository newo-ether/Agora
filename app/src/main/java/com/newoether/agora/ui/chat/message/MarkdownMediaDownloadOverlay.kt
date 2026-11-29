package com.newoether.agora.ui.chat.message

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.ui.chat.MEDIA_STATE_CROSSFADE_MILLIS
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator

/** Visual mode for the circular action overlay on embedded Markdown images and videos. */
internal sealed interface MediaOverlayBadgeState {
    data object Play : MediaOverlayBadgeState
    data object Download : MediaOverlayBadgeState
    data class Downloading(val loaded: Long, val total: Long) : MediaOverlayBadgeState
}

private enum class MediaOverlayBadgeKind {
    PLAY,
    DOWNLOAD,
    DOWNLOADING_INDETERMINATE,
    DOWNLOADING_DETERMINATE,
}

private val MEDIA_OVERLAY_BUTTON_SIZE = 56.dp
private val MEDIA_OVERLAY_ICON_SIZE = 32.dp
private val MEDIA_OVERLAY_RING_SIZE = 48.dp
private val MEDIA_OVERLAY_RING_STROKE = 3.dp
private val MEDIA_OVERLAY_INDETERMINATE_SIZE = 34.dp
private val MEDIA_OVERLAY_SCRIM_COLOR = Color.Black.copy(alpha = 0.45f)
private val MEDIA_OVERLAY_RING_TRACK_COLOR = Color.White.copy(alpha = 0.24f)

/**
 * Centered circular badge shared by embedded Markdown images and videos.
 *
 * Uses the same translucent black circle and white foreground across play, download, and
 * in-flight circular progress states so transitions never jump in size or contrast.
 */
@Composable
internal fun MarkdownMediaOverlayBadge(
    visible: Boolean,
    state: MediaOverlayBadgeState,
    modifier: Modifier = Modifier,
    buttonSize: Dp = MEDIA_OVERLAY_BUTTON_SIZE,
) {
    val motionPolicy = LocalAgoraMotionPolicy.current
    val durationMillis = if (motionPolicy.reduceMotion) 0 else MEDIA_STATE_CROSSFADE_MILLIS
    var lastProgress by remember { mutableStateOf(0L to 0L) }
    if (state is MediaOverlayBadgeState.Downloading && state.total > 0L) {
        lastProgress = state.loaded to state.total
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(durationMillis)),
        exit = fadeOut(tween(durationMillis)),
        modifier = modifier,
        label = "markdownMediaOverlayBadgeVisibility",
    ) {
        Box(
            modifier = Modifier
                .size(buttonSize)
                .background(MEDIA_OVERLAY_SCRIM_COLOR, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            val kind = when (state) {
                MediaOverlayBadgeState.Play -> MediaOverlayBadgeKind.PLAY
                MediaOverlayBadgeState.Download -> MediaOverlayBadgeKind.DOWNLOAD
                is MediaOverlayBadgeState.Downloading -> if (state.total > 0L) {
                    MediaOverlayBadgeKind.DOWNLOADING_DETERMINATE
                } else {
                    MediaOverlayBadgeKind.DOWNLOADING_INDETERMINATE
                }
            }
            AnimatedContent(
                targetState = kind,
                transitionSpec = {
                    fadeIn(tween(durationMillis)) togetherWith fadeOut(tween(durationMillis))
                },
                contentAlignment = Alignment.Center,
                label = "markdownMediaOverlayBadgeContent",
            ) { currentKind ->
                when (currentKind) {
                    MediaOverlayBadgeKind.PLAY -> {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.play),
                            modifier = Modifier.size(MEDIA_OVERLAY_ICON_SIZE),
                            tint = Color.White,
                        )
                    }
                    MediaOverlayBadgeKind.DOWNLOAD -> {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = stringResource(R.string.speech_model_download),
                            modifier = Modifier.size(MEDIA_OVERLAY_ICON_SIZE),
                            tint = Color.White,
                        )
                    }
                    MediaOverlayBadgeKind.DOWNLOADING_INDETERMINATE -> {
                        MotionAwareCircularProgressIndicator(
                            modifier = Modifier.size(MEDIA_OVERLAY_INDETERMINATE_SIZE),
                            strokeWidth = MEDIA_OVERLAY_RING_STROKE,
                            color = Color.White,
                        )
                    }
                    MediaOverlayBadgeKind.DOWNLOADING_DETERMINATE -> {
                        val (loaded, total) = (state as? MediaOverlayBadgeState.Downloading)
                            ?.takeIf { it.total > 0L }
                            ?.let { it.loaded to it.total }
                            ?: lastProgress
                        val fraction = if (total > 0L) {
                            (loaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        } else 0f
                        val percent = if (total > 0L) {
                            (loaded * 100L / total).coerceIn(0L, 100L)
                        } else 0L
                        DeterminateDownloadRing(
                            progress = fraction,
                            percent = percent,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeterminateDownloadRing(
    progress: Float,
    percent: Long,
) {
    val motionPolicy = LocalAgoraMotionPolicy.current
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = if (motionPolicy.allowContinuousMotion) {
            tween(durationMillis = 140, easing = FastOutSlowInEasing)
        } else {
            snap()
        },
        label = "markdownMediaDownloadProgress",
    )
    Box(
        modifier = Modifier
            .size(MEDIA_OVERLAY_RING_SIZE)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(progress.coerceIn(0f, 1f), 0f..1f)
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(MEDIA_OVERLAY_RING_SIZE)) {
            val strokePx = MEDIA_OVERLAY_RING_STROKE.toPx().coerceAtMost(size.minDimension / 2f)
            val inset = strokePx / 2f
            val arcSize = Size(
                width = (size.width - strokePx).coerceAtLeast(0f),
                height = (size.height - strokePx).coerceAtLeast(0f),
            )
            val topLeft = Offset(inset, inset)
            drawArc(
                color = MEDIA_OVERLAY_RING_TRACK_COLOR,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx),
            )
            val sweep = 360f * animatedProgress.coerceIn(0f, 1f)
            if (sweep > 0.5f) {
                drawArc(
                    color = Color.White,
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
            }
        }
        Text(
            text = "$percent%",
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            maxLines = 1,
        )
    }
}
