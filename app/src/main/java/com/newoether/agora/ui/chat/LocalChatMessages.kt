package com.newoether.agora.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.forDisplay
import com.newoether.agora.model.StableModelAliases
import com.newoether.agora.ui.chat.bottombar.ComposerPreviews
import com.newoether.agora.ui.chat.message.chatMediaGallery
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.util.gradientBlur
import com.newoether.agora.viewmodel.ChatViewModel
import com.newoether.agora.viewmodel.ConversationContextProjection

/** Pass live measurements to layout and drawing without subscribing the row factory to IME frames. */
internal fun LocalChatInsets.messagePadding(density: Density, selectionSpace: Dp) =
    MessageListPadding(top = 140.dp) {
        with(density) { barHeightPx.toDp() + selectionSpace + messageToolsInsetPx.toDp() }
    }

@Composable
internal fun LocalChatMessages(
    viewModel: ChatViewModel,
    selection: LocalChatSelection,
    viewport: LocalChatViewport,
    projection: ConversationContextProjection,
    customProviders: List<CustomProviderConfig>,
    thoughtExpandedStates: androidx.compose.runtime.snapshots.SnapshotStateMap<String, Boolean>,
    onFork: (ForkConversationRequest) -> Unit,
    previews: ComposerPreviews,
    onFileContentClick: (String, String) -> Unit,
    insets: LocalChatInsets,
    outerSpacerHeightPx: Float,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptics = LocalAgoraHaptics.current
    val motionPolicy = LocalAgoraMotionPolicy.current
    val currentConversationId = selection.id
    val isSwitching = selection.switching
    val conversationInteraction = viewport.interaction
    val shareSelectionActive = conversationInteraction.shareSelectionActive
    val conversationSearchActive = conversationInteraction.searchActive
    val shareSelectionBarSpace = viewport.selectionBarSpace
    val displayMessagesState = viewport.displayed
    val scrollCoordinator = viewport.scroll
    val navigation = viewport.navigation
    val regenerationTransition = viewport.regeneration
    val animatedScrollRequest = viewport.animatedRequest
    val contextProjectionReady = selection.accepts(projection)
    val isLoading by viewModel.content.isLoading.collectAsState()
    val isCompacting by viewModel.compactUi.isCompacting.collectAsState()
    val isStopping by viewModel.queue.isStopping.collectAsState()
    val generationSnapshot by viewModel.content.generationSnapshot.collectAsState()
    val modelAliases by viewModel.settings.models.aliases.collectAsState()
    val modelProviderNames by viewModel.settings.models.providerNames.collectAsState()
    val visualizeContextRollout by viewModel.settings.generation.visualizeContextRollout.state.collectAsState()
    val toolCallDisplayMode by viewModel.settings.appearance.toolCallDisplayMode.state.collectAsState()
    val thinkingSegmentDisplayMode by viewModel.settings.appearance.thinkingSegmentDisplayMode.state.collectAsState()
    val autoExpandActiveGroup by viewModel.settings.appearance.autoExpandActiveGroup.state.collectAsState()

    val parseInlineDollarMath by viewModel.settings.appearance.parseInlineDollarMath.state.collectAsState()
    val autoWrapCodeBlocks by viewModel.settings.appearance.autoWrapCodeBlocks.state.collectAsState()
    val blurEffectsEnabled by viewModel.settings.appearance.blurEffectsEnabled.state.collectAsState()
    val stickToBottom by viewModel.settings.appearance.stickToBottom.state.collectAsState()
    val absoluteBottomScrollPhase = scrollCoordinator.absoluteBottomScrollPhase
    val imeAnchorActive by remember(scrollCoordinator) {
        derivedStateOf { scrollCoordinator.imeBottomAnchorState.active }
    }
    val streamingFollowAvailability = streamingTailAvailability(
        generationActive = isLoading,
        blocked =
            isStopping ||
                isSwitching ||
                conversationSearchActive ||
                shareSelectionActive ||
                !motionPolicy.allowProgrammaticScrollMotion,
        programmaticHandoff =
            imeAnchorActive ||
                absoluteBottomScrollPhase.isActive ||
                animatedScrollRequest?.conversationId ==
                    currentConversationId ||
                regenerationTransition?.conversationId ==
                    currentConversationId,
    )
    Box(modifier = Modifier.fillMaxSize()) {
        MessageList(
            timeline = viewport.timeline(currentConversationId),
            viewport = MessageViewport(
                scrollCoordinator, navigation,
                contentPadding = insets.messagePadding(density, shareSelectionBarSpace),
                follow = streamingFollowAvailability,
                stickToBottom = stickToBottom && !navigation.seeking,
                request = animatedScrollRequest?.takeIf { it.conversationId == currentConversationId },
            ),
            // Freeze only the open conversation, never a background generation.
            run = MessageRun(
                sendEdits = viewModel.conversationComposerSubmission.sendEdits,
                isLoading = isLoading,
                isCompacting = isCompacting,
                compactPreview = viewModel.compactUi.compactPreview,
                isStopping = isStopping,
                isSwitching = isSwitching,
                streamingMessage = generationSnapshot.streamingMessage?.forDisplay(customProviders),
                regenerationTransition = regenerationTransition,
                onRegenerationFadeOutFinished = viewModel.regenerationTransitions::acknowledgeFade,
            ),
            style = MessageStyle(
                visualizeContextRollout = visualizeContextRollout && contextProjectionReady,
                toolCallDisplayMode = toolCallDisplayMode,
                thinkingSegmentDisplayMode = thinkingSegmentDisplayMode,
                autoExpandActiveGroup = autoExpandActiveGroup,
                parseInlineDollarMath = parseInlineDollarMath,
                autoWrapCodeBlocks = autoWrapCodeBlocks,
                contextRetainedMessageIds = projection.retainedMessageIds.orEmpty(),
                modelAliases = StableModelAliases(modelAliases, modelProviderNames),
                customProviders = customProviders,
            ),
            commands = MessageCommands.Local(
                edit = { id, text ->
                    val accepted = viewModel.messageCommands.editMessage(id, text)
                    if (accepted) haptics.confirm()
                    accepted
                },
                switch = { parentId, currentMessageId, direction ->
                    haptics.selection()
                    viewModel.messageCommands.switchBranch(parentId, currentMessageId, direction)
                },
                regenerate = { id ->
                    val accepted = viewModel.messageCommands.regenerate(id)
                    if (accepted) haptics.confirm()
                    accepted
                },
                fork = { id -> onFork(ForkConversationRequest(messageId = id)) },
                share = { id -> viewModel.conversationCommands.shareGeneration(id) },
                recompact = { id -> viewModel.compactUi.startRecompact(id) },
                delete = { id, result ->
                    viewModel.messageCommands.deleteMessage(id, result) > 0
                },
                deleteConversation = { expectedIds, result ->
                    currentConversationId?.let { id ->
                        viewModel.conversationCommands.deleteConversation(id, expectedIds, result)
                    } ?: false
                },
            ),
            interaction = conversationInteraction,
            media = MessageMedia(
                open = { urls, index ->
                    // Open the viewer on the whole chat, not just the tapped message,
                    // so a swipe reaches every other image in the conversation.
                    val gallery = chatMediaGallery(displayMessagesState.value, context.filesDir)
                    val at = urls.getOrNull(index)?.let { gallery.indexOf(it) } ?: -1
                    if (at >= 0 && gallery.size > 1) previews.media(gallery, at)
                    else previews.media(urls, index)
                },
                file = onFileContentClick,
                pdf = previews.pdf,
            ),
            thoughtExpandedStates = thoughtExpandedStates,
            modifier = Modifier.align(Alignment.Center)
                .fillMaxHeight().widthIn(max = 840.dp).fillMaxWidth()
                .gradientBlur(
                    blurAtTopDp = if (blurEffectsEnabled) 8f else 0f,
                    blurAtBottomDp = 0f,
                    fadeHeightDp = 40f,
                ) {
                    with(density) { insets.barHeightPx.toDp() + outerSpacerHeightPx.toDp() + 12.dp }
                },
        )
    }
}