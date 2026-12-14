package com.newoether.agora.ui.chat.bottombar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy

/** Original chat bar surface and inset ownership, shared by both transports. */
@Composable
internal fun ChatComposerSurface(
    isExpanded: Boolean,
    onBarHeightChanged: (Float) -> Unit,
    modifier: Modifier = Modifier,
    outerSpacerHeightPx: Float = 0f,
    backdrop: @Composable () -> Unit = {},
    contentMaxWidth: Dp = Dp.Unspecified,
    voiceChatActive: Boolean = false,
    voiceChatLeading: @Composable () -> Unit = {},
    voiceChatTrailing: @Composable () -> Unit = {},
    voiceChatCapsule: @Composable () -> Unit = {},
    voiceChatDebugLabel: String? = null,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val allowSpatialTransitions = LocalAgoraMotionPolicy.current.allowSpatialTransitions
    val expandedGradientTopPaddingPx = with(density) { 20.dp.toPx() }
    val gradientWidthPx = with(density) { 40.dp.toPx() }
    val bgColor = MaterialTheme.colorScheme.background
    val effectiveExpanded = isExpanded && !voiceChatActive

    Surface(
        modifier = Modifier
            .then(modifier)
            .fillMaxWidth()
            .then(if (effectiveExpanded) Modifier.fillMaxHeight().statusBarsPadding() else Modifier)
            .drawBehind {
                val totalH = size.height
                if (effectiveExpanded && totalH > 0f) {
                    val h = expandedGradientTopPaddingPx.coerceAtMost(totalH * 0.12f)
                    val w = gradientWidthPx.coerceAtMost(totalH * 0.24f)
                    val transparentEnd = h / totalH
                    val fadeEnd = (h + w) / totalH
                    drawRect(
                        brush = Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to bgColor.copy(alpha = 0f),
                                transparentEnd to bgColor.copy(alpha = 0f),
                                fadeEnd to bgColor,
                            ),
                            startY = 0f,
                            endY = totalH,
                        ),
                    )
                }
            },
        color = Color.Transparent,
    ) {
        Column {
            if (!effectiveExpanded) Spacer(modifier = Modifier.height(12.dp))
            if (outerSpacerHeightPx > 0f) {
                Spacer(modifier = Modifier.height(with(density) { outerSpacerHeightPx.toDp() }))
            }
            Column(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = contentMaxWidth)
                    .fillMaxWidth()
                    .then(if (effectiveExpanded) Modifier.fillMaxHeight() else Modifier)
                    .onSizeChanged {
                        if (!effectiveExpanded) onBarHeightChanged(it.height.toFloat())
                    }
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                backdrop()

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (effectiveExpanded) Modifier.weight(1f) else Modifier),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    val capsuleWidth = voiceChatCapsuleWidth
                    val capsuleHeight = voiceChatCapsuleHeight
                    val buttonSize = voiceChatButtonSize
                    val groupWidth = (
                        buttonSize * 4 +
                            VOICE_CHAT_BUTTON_GAP * 2 +
                            VOICE_CHAT_CAPSULE_GAP * 2 +
                            capsuleWidth
                        ).coerceAtMost(maxWidth)

                    val targetSurfaceWidth = if (voiceChatActive) {
                        capsuleWidth.coerceAtMost(maxWidth)
                    } else {
                        maxWidth
                    }
                    val animatedSurfaceWidth by animateDpAsState(
                        targetValue = targetSurfaceWidth,
                        animationSpec = if (allowSpatialTransitions) {
                            spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)
                        } else {
                            snap()
                        },
                        label = "voiceChatMorphWidth",
                    )

                    // Left and right Voice Chat circular buttons slide in from both sides as the
                    // outer rounded rectangle shrinks into the centered horizontal capsule.
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .width(groupWidth)
                            .height(capsuleHeight)
                            .zIndex(1f),
                    ) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = voiceChatActive,
                            modifier = Modifier.align(Alignment.CenterStart),
                            enter = if (allowSpatialTransitions) {
                                slideInHorizontally(
                                    animationSpec = spring(
                                        dampingRatio = 0.82f,
                                        stiffness = Spring.StiffnessMediumLow,
                                    ),
                                    initialOffsetX = { -it - 24 },
                                ) + fadeIn(tween(durationMillis = 220))
                            } else {
                                fadeIn(tween(durationMillis = 120))
                            },
                            exit = if (allowSpatialTransitions) {
                                slideOutHorizontally(
                                    animationSpec = tween(durationMillis = 200),
                                    targetOffsetX = { -it - 24 },
                                ) + fadeOut(tween(durationMillis = 160))
                            } else {
                                fadeOut(tween(durationMillis = 100))
                            },
                        ) {
                            voiceChatLeading()
                        }

                        androidx.compose.animation.AnimatedVisibility(
                            visible = voiceChatActive,
                            modifier = Modifier.align(Alignment.CenterEnd),
                            enter = if (allowSpatialTransitions) {
                                slideInHorizontally(
                                    animationSpec = spring(
                                        dampingRatio = 0.82f,
                                        stiffness = Spring.StiffnessMediumLow,
                                    ),
                                    initialOffsetX = { it + 24 },
                                ) + fadeIn(tween(durationMillis = 220))
                            } else {
                                fadeIn(tween(durationMillis = 120))
                            },
                            exit = if (allowSpatialTransitions) {
                                slideOutHorizontally(
                                    animationSpec = tween(durationMillis = 200),
                                    targetOffsetX = { it + 24 },
                                ) + fadeOut(tween(durationMillis = 160))
                            } else {
                                fadeOut(tween(durationMillis = 100))
                            },
                        ) {
                            voiceChatTrailing()
                        }
                    }

                    // Gated by BuildConfig.VOICE_DEBUG_LABEL: show the live VoiceChatPhase just
                    // above the capsule so state-machine transitions can be followed by eye.
                    if (!voiceChatDebugLabel.isNullOrBlank()) {
                        Text(
                            text = voiceChatDebugLabel,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .offset(y = -(capsuleHeight + 2.dp))
                                .zIndex(3f),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .zIndex(2f)
                            .width(animatedSurfaceWidth)
                            .then(if (effectiveExpanded) Modifier.fillMaxHeight() else Modifier),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 2.dp,
                        shadowElevation = 8.dp,
                        shape = CHAT_BOTTOM_BAR_OUTER_SHAPE,
                    ) {
                        // Bottom-anchored morph: both states and the height change are aligned to
                        // BottomCenter so the bar's bottom edge never moves while the top resizes.
                        // Each state is measured at its own final width (requiredWidth), so while
                        // the outer shape resizes it only clips the content and never reflows it.
                        AnimatedContent(
                            targetState = voiceChatActive,
                            contentAlignment = Alignment.BottomCenter,
                            transitionSpec = {
                                (fadeIn(tween(durationMillis = 220)) togetherWith
                                    // clip = false: the Surface shape is the only clip. AnimatedContent's
                                    // own size runs on a different spring than the Surface width, so
                                    // clipping here too cut the content to a narrower inner window.
                                    fadeOut(tween(durationMillis = 220))) using SizeTransform(clip = false) { _, _ ->
                                    if (allowSpatialTransitions) {
                                        spring(dampingRatio = 1f, stiffness = Spring.StiffnessMediumLow)
                                    } else {
                                        snap()
                                    }
                                }
                            },
                            label = "composerVoiceChatMorph",
                        ) { inVoiceChat ->
                            if (inVoiceChat) {
                                Box(
                                    modifier = Modifier.requiredWidth(capsuleWidth.coerceAtMost(maxWidth)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    voiceChatCapsule()
                                }
                            } else {
                                Box(
                                    modifier = Modifier.requiredWidth(maxWidth),
                                    contentAlignment = Alignment.BottomCenter,
                                ) {
                                    content()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
