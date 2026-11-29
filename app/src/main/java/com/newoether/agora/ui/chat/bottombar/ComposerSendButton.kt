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
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.ui.chat.message.COMPOSER_ICON_CROSSFADE_DURATION_MS
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator as CircularProgressIndicator
import com.newoether.agora.viewmodel.ConversationComposerSnapshot
import com.newoether.agora.viewmodel.ConversationComposerSubmissionController
import com.newoether.agora.viewmodel.ConversationComposerSubmissionSnapshot

private enum class ComposerActionIcon {
    BUSY,
    STOP,
    VOICE,
    SEND,
}

internal fun composerSendActionEnabled(
    submission: ConversationComposerSubmissionSnapshot,
    isSwitching: Boolean,
    isStopping: Boolean,
    showStop: Boolean,
    canSend: Boolean,
    canSendQueued: Boolean = false,
): Boolean = when {
    isSwitching || isStopping || submission.isSubmitting || submission.isAcceptedPendingClear -> false
    submission.isWaiting -> true
    else -> showStop || canSend || canSendQueued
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
    ownerId: String,
    snapshot: ConversationComposerSnapshot,
    submissionController: ConversationComposerSubmissionController,
    submission: ConversationComposerSubmissionSnapshot,
    isLoading: Boolean,
    isSwitching: Boolean,
    isStopping: Boolean = false,
    isModelValid: Boolean,
    hasQueuedSends: Boolean = false,
    onSendQueued: () -> Unit = {},
    onStopGeneration: () -> Unit,
    onCollapse: () -> Unit,
    /** Replaces the button's own state while recording; null leaves the normal behaviour intact. */
    voiceAction: ComposerVoiceSendAction? = null,
    /** Replaces the idle disabled send button with an active Voice Chat button when configured. */
    voiceChatEntry: ComposerVoiceChatEntry? = null,
) {
    val haptics = LocalAgoraHaptics.current

    val textIsEmpty = textFieldState.text.isBlank()
    val attachmentsIsEmpty = snapshot.attachments.isEmpty()
    val showStop = isLoading && !isStopping && textIsEmpty && attachmentsIsEmpty
    val canSend = snapshot.loaded &&
        (textFieldState.text.isNotBlank() || snapshot.attachments.isNotEmpty()) &&
        isModelValid && !isSwitching && !isStopping && !submission.isFrozen
    // Idle with a non-empty queue: the button sends the queue instead of staying dead, so a batch
    // left behind by a failed drain can be delivered without typing a new message.
    val canSendQueued = hasQueuedSends && !isLoading && !isSwitching && !isStopping &&
        textIsEmpty && attachmentsIsEmpty && isModelValid && !submission.isFrozen
    val voiceChatConnecting = voiceAction == null && voiceChatEntry?.isConnecting == true
    val showVoiceChat = voiceAction == null &&
        !voiceChatConnecting &&
        voiceChatEntry?.isAvailable == true &&
        snapshot.loaded &&
        textIsEmpty &&
        attachmentsIsEmpty &&
        !isLoading &&
        !isStopping &&
        !isSwitching &&
        !hasQueuedSends &&
        !submission.isFrozen &&
        isModelValid
    val isActionable = if (voiceChatConnecting) {
        false
    } else if (showVoiceChat) {
        true
    } else {
        composerSendActionEnabled(
            submission = submission,
            isSwitching = isSwitching,
            isStopping = isStopping,
            showStop = showStop,
            canSend = canSend,
            canSendQueued = canSendQueued,
        )
    }
    val sendClick: () -> Unit = {
        if (isActionable) {
            when {
                showVoiceChat -> {
                    haptics.selection()
                    if (voiceChatEntry?.isExpanded == true) {
                        onCollapse()
                    }
                    voiceChatEntry?.onStart?.invoke()
                }
                submission.isWaiting -> {
                    haptics.selection()
                    submissionController.cancelWaiting(ownerId)
                }
                showStop -> onStopGeneration()
                canSend -> submissionController.submit(
                    ownerId = ownerId,
                    text = textFieldState.text.toString(),
                    attachmentIds = snapshot.attachments.map(SelectedAttachment::localId),
                )
                canSendQueued -> {
                    haptics.selection()
                    onSendQueued()
                }
            }
        }
    }
    // One visual call site for both paths. Branching into a second ComposerSendButton call would
    // rebuild the node whenever voice input takes over, and the colour animation would restart
    // from its target instead of fading.
    ComposerSendButton(
        isActionable = voiceAction?.isActionable ?: isActionable,
        isBusy = voiceAction?.isBusy ?: (voiceChatConnecting || isStopping || submission.isFrozen),
        showStop = voiceAction == null && showStop,
        showVoice = showVoiceChat,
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
