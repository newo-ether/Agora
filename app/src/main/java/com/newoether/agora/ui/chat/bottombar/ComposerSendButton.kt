package com.newoether.agora.ui.chat.bottombar

import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.ui.chat.message.COMPOSER_ICON_CROSSFADE_DURATION_MS
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator as CircularProgressIndicator
import com.newoether.agora.viewmodel.ConversationComposerSubmissionSnapshot

private enum class ComposerActionIcon {
    BUSY,
    STOP,
    VOICE,
    SEND,
}

/** State handed to the send button while a voice capture owns the composer. */
internal data class ComposerVoiceSendAction(
    val isActionable: Boolean,
    val isBusy: Boolean,
    val onClick: () -> Unit,
)

/** Entry point state for starting full-duplex Voice Chat when the composer is empty. */
internal data class ComposerVoiceChatEntry(
    val isAvailable: Boolean,
    val isConnecting: Boolean,
    val isExpanded: Boolean,
    val onStart: () -> Unit,
)

@Composable
internal fun ComposerSendButton(
    textFieldState: TextFieldState,
    draft: ComposerDraft,
    run: ComposerRun,
    submission: ConversationComposerSubmissionSnapshot,
    modelReady: Boolean,
    onCollapse: () -> Unit,
    voiceAction: ComposerVoiceSendAction?,
    voiceChatEntry: ComposerVoiceChatEntry,
) {
    val haptics = LocalAgoraHaptics.current
    val empty = textFieldState.text.isBlank() && draft.snapshot.attachments.isEmpty()
    val connecting = voiceAction == null && voiceChatEntry.isConnecting
    val action = run.action(
        empty = empty,
        loaded = draft.snapshot.loaded,
        modelReady = modelReady,
        submission = submission,
        voiceAvailable = voiceAction == null && voiceChatEntry.isAvailable,
        voiceConnecting = connecting,
    )
    val sendClick: () -> Unit = {
        when (action) {
            ComposerAction.VOICE -> {
                haptics.selection()
                if (voiceChatEntry.isExpanded) onCollapse()
                voiceChatEntry.onStart()
            }
            ComposerAction.CANCEL_WAIT -> {
                haptics.selection()
                draft.submissions.cancelWaiting(draft.ownerId)
            }
            ComposerAction.STOP -> run.stop()
            ComposerAction.SEND -> draft.submit(textFieldState)
            ComposerAction.DRAIN -> {
                haptics.selection()
                run.sendQueued()
            }
            ComposerAction.NONE -> Unit
        }
    }
    // One visual call site for both paths. Branching into a second ComposerSendButton call would
    // rebuild the node whenever voice input takes over, and the colour animation would restart
    // from its target instead of fading.
    ComposerSendButton(
        isActionable = voiceAction?.isActionable ?: (action != ComposerAction.NONE),
        isBusy = voiceAction?.isBusy ?: (connecting || run.stopping || submission.isFrozen),
        showStop = voiceAction == null && run.loading && !run.stopping && empty,
        showVoice = action == ComposerAction.VOICE,
        onClick = voiceAction?.onClick ?: sendClick,
    )
}

@Composable
@OptIn(ExperimentalAnimationApi::class)
internal fun ComposerSendButton(
    isActionable: Boolean,
    isBusy: Boolean,
    showStop: Boolean = false,
    showVoice: Boolean = false,
    onBusyShown: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val icon = when {
        isBusy -> ComposerActionIcon.BUSY
        showStop -> ComposerActionIcon.STOP
        showVoice -> ComposerActionIcon.VOICE
        else -> ComposerActionIcon.SEND
    }
    val transition = updateTransition(targetState = icon, label = "composerActionIcon")
    val latestBusyShown by rememberUpdatedState(onBusyShown)
    LaunchedEffect(isBusy, transition.currentState, transition.isRunning) {
        if (isBusy && transition.currentState == ComposerActionIcon.BUSY && !transition.isRunning && latestBusyShown != null) {
            withFrameNanos { }
            latestBusyShown?.invoke()
        }
    }
    val containerColor by animateColorAsState(
        targetValue = if (isActionable) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        animationSpec = tween(durationMillis = 400),
        label = "fabContainer",
    )
    val contentColor by animateColorAsState(
        targetValue = if (isActionable) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(durationMillis = 400),
        label = "fabContent",
    )

    Surface(
        onClick = onClick,
        enabled = isActionable,
        modifier = Modifier.size(COMPOSER_CONTROL_HEIGHT),
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        shadowElevation = 0.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            transition.Crossfade(
                animationSpec = tween(
                    durationMillis = COMPOSER_ICON_CROSSFADE_DURATION_MS,
                    easing = LinearEasing,
                ),
            ) { renderedIcon ->
                when (renderedIcon) {
                    ComposerActionIcon.BUSY -> CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 3.dp,
                        color = contentColor,
                    )
                    ComposerActionIcon.STOP -> Icon(
                        Icons.Rounded.Stop,
                        stringResource(R.string.action),
                        modifier = Modifier.size(24.dp),
                    )
                    ComposerActionIcon.VOICE -> Icon(
                        com.newoether.agora.ui.icons.VoiceWaveformIcon,
                        stringResource(R.string.voice_chat_start),
                        modifier = Modifier.size(24.dp),
                    )
                    ComposerActionIcon.SEND -> Icon(
                        Icons.Rounded.ArrowUpward,
                        stringResource(R.string.action),
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}
