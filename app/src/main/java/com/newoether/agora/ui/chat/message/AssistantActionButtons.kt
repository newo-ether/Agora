package com.newoether.agora.ui.chat.message

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.CitationRecord
import com.newoether.agora.ui.chat.GenerationActivityDot
import com.newoether.agora.ui.chat.shouldShowStreamingTailIndicator
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator
import com.newoether.agora.viewmodel.LocalSpeechOutput
import com.newoether.agora.viewmodel.SpeechOutputState

@Composable
internal fun AssistantActions(
    message: ChatMessage, status: MessageRowStatus, controls: AssistantControls,
    actionAvailability: AssistantActionAvailability, citations: List<CitationRecord>,
    sourcesSummaryVisible: Boolean, showMenu: Boolean, setMenu: (Boolean) -> Unit,
    showSources: () -> Unit, regenerate: () -> Unit,
) {
    val actions = controls.display
    val isStreaming = status.streaming
    val isStopping = status.stopping
    val informationActionsAlpha by animateFloatAsState(
        targetValue = if (actionAvailability.informationVisible) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (actionAvailability.informationVisible) {
                ACTIONS_ENTER_DURATION_MS
            } else {
                ACTIONS_EXIT_DURATION_MS
            },
            easing = LinearEasing,
        ),
        label = "assistantInformationActions:${message.id}",
    )
    val terminalActionsAlpha by animateFloatAsState(
        targetValue = if (actionAvailability.terminalVisible) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (actionAvailability.terminalVisible) {
                ACTIONS_ENTER_DURATION_MS
            } else {
                ACTIONS_EXIT_DURATION_MS
            },
            easing = LinearEasing,
        ),
        label = "assistantActions:${message.id}",
    )
    if (sourcesSummaryVisible || informationActionsAlpha > 0f) {
        CitationSourcesSummaryCapsule(
            messageId = message.id,
            citations = citations,
            searchSpec = null,
            visible = sourcesSummaryVisible,
            enabled = sourcesSummaryVisible,
            onClick = showSources,
            modifier = Modifier
                .offset(x = (-AUXILIARY_CARD_START_EXTENSION_DP).dp)
                .padding(top = 12.dp)
                .graphicsLayer { alpha = informationActionsAlpha },
        )
    }
    val answerTailVisible = shouldShowStreamingTailIndicator(isStreaming, isStopping, message)
    val actionContent: @Composable RowScope.() -> Unit = {
        AssistantActionButtons(
            message, controls, actionAvailability, informationActionsAlpha, terminalActionsAlpha,
            showMenu, setMenu, regenerate,
        )
    }
    Box(
        modifier = Modifier.fillMaxWidth().height(44.dp).padding(top = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (answerTailVisible) GenerationActivityDot()
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = actionContent,
        )
    }
}

@Composable
private fun AssistantActionButtons(
    message: ChatMessage, controls: AssistantControls, actionAvailability: AssistantActionAvailability,
    informationActionsAlpha: Float, terminalActionsAlpha: Float, showMenu: Boolean,
    setMenu: (Boolean) -> Unit, regenerate: () -> Unit,
) {
    val actions = controls.display
    val permissions = controls.commands.permissions
    val actionCopyText = actions.copyText
    @Suppress("DEPRECATION")
    val clipboardManager = LocalClipboardManager.current
    val haptics = LocalAgoraHaptics.current
    val enabledActionTint =
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    val regenerateEnabled = actionAvailability.terminalEnabled && permissions?.regenerate != false
    val forkEnabled = actionAvailability.terminalEnabled && permissions?.fork != false
    val deleteEnabled = actionAvailability.terminalEnabled && permissions?.delete != false
    val disabledActionTint = enabledActionTint.copy(alpha = 0.3f)
    val destructiveActionTint =
        MaterialTheme.colorScheme.error.copy(
            alpha = if (deleteEnabled) 1f else 0.38f
        )
    val speechOutput = LocalSpeechOutput.current
    val ttsSettings = speechOutput?.settings?.collectAsState()?.value
    val ttsState = speechOutput?.state?.collectAsState()?.value ?: SpeechOutputState.Idle
    if (!actionCopyText.isNullOrBlank()) {
        IconButton(
            onClick = {
                clipboardManager.setText(AnnotatedString(actionCopyText))
                haptics.confirm()
            },
            enabled = actionAvailability.informationEnabled,
            modifier = Modifier
                .size(32.dp)
                .graphicsLayer { alpha = informationActionsAlpha },
        ) {
            Icon(
                Icons.Rounded.ContentCopy,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = enabledActionTint,
            )
        }
    }
    if (permissions?.showRegenerate != false) IconButton(
        onClick = regenerate,
        enabled = regenerateEnabled,
        modifier = Modifier
            .size(32.dp)
            .graphicsLayer { alpha = terminalActionsAlpha },
    ) {
        Icon(
            Icons.Rounded.Refresh,
            contentDescription = null,
            modifier = Modifier.size(19.dp),
            tint = if (regenerateEnabled) enabledActionTint else disabledActionTint,
        )
    }
    if (permissions?.showFork != false) IconButton(
        onClick = controls.commands::fork,
        enabled = forkEnabled,
        modifier = Modifier
            .size(32.dp)
            .graphicsLayer { alpha = terminalActionsAlpha },
    ) {
        Icon(
            Icons.Rounded.CallSplit,
            contentDescription = stringResource(R.string.conversation_fork_from_here),
            modifier = Modifier.size(18.dp),
            tint = if (forkEnabled) enabledActionTint else disabledActionTint,
        )
    }
    IconButton(
        onClick = controls.commands::share,
        enabled = actionAvailability.terminalEnabled,
        modifier = Modifier
            .size(32.dp)
            .graphicsLayer { alpha = terminalActionsAlpha },
    ) {
        Icon(
            Icons.Rounded.Share,
            contentDescription = stringResource(R.string.conversation_share),
            modifier = Modifier.size(16.dp),
            tint = if (actionAvailability.terminalEnabled) enabledActionTint else disabledActionTint,
        )
    }
    if (speechOutput != null && ttsSettings?.usable == true && !actionCopyText.isNullOrBlank()) {
        val isThisLoading = ttsState is SpeechOutputState.Loading && ttsState.messageId == message.id
        val isThisSpeaking = ttsState is SpeechOutputState.Speaking && ttsState.messageId == message.id
        IconButton(
            onClick = {
                haptics.confirm()
                speechOutput.toggleSpeak(message.id, actionCopyText)
            },
            enabled = actionAvailability.informationEnabled,
            modifier = Modifier
                .size(32.dp)
                .graphicsLayer { alpha = informationActionsAlpha },
        ) {
            when {
                isThisLoading -> MotionAwareCircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                isThisSpeaking -> Icon(
                    Icons.Rounded.StopCircle,
                    contentDescription = stringResource(R.string.tts_stop),
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                else -> Icon(
                    Icons.Rounded.VolumeUp,
                    contentDescription = stringResource(R.string.tts_speak),
                    modifier = Modifier.size(18.dp),
                    tint = enabledActionTint,
                )
            }
        }
    }
    Box {
        IconButton(
            onClick = {
                setMenu(true)
            },
            enabled = actionAvailability.informationEnabled,
            modifier = Modifier
                .size(32.dp)
                .graphicsLayer { alpha = informationActionsAlpha },
        ) {
            Icon(
                Icons.Rounded.MoreVert,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = enabledActionTint,
            )
        }
        AgoraDropdownMenu(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 16.dp,
            expanded = showMenu && actionAvailability.informationVisible,
            onDismissRequest = { setMenu(false) },
        ) {
            AgoraDropdownMenuItem(
                text = { Text(stringResource(R.string.info)) },
                onClick = {
                    setMenu(false)
                    controls.info()
                },
                enabled = actionAvailability.informationEnabled,
                leadingIcon = { Icon(Icons.Rounded.Info, null) },
            )
            if (permissions?.showDelete != false) AgoraDropdownMenuItem(
                text = {
                    Text(
                        stringResource(R.string.delete),
                        color = destructiveActionTint,
                    )
                },
                onClick = {
                    if (deleteEnabled) {
                        setMenu(false)
                        controls.delete()
                    }
                },
                enabled = deleteEnabled,
                leadingIcon = {
                    Icon(
                        Icons.Rounded.Delete,
                        contentDescription = null,
                        tint = destructiveActionTint,
                    )
                },
            )
        }
    }

    if (actions.showBranchSelector && actions.totalBranches > 1) {
        AssistantBranchSelector(
            branchIndex = actions.branchIndex,
            totalBranches = actions.totalBranches,
            terminalActionsAlpha = terminalActionsAlpha,
            terminalEnabled = actionAvailability.terminalEnabled,
            isEditingAllowed = controls.canEdit,
            onSwitchBranch = controls.commands::switch,
        )
    }
}
