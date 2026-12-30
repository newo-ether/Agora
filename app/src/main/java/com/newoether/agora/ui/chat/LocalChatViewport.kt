package com.newoether.agora.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.newoether.agora.TopLevelPresentation
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.forDisplay
import com.newoether.agora.model.ChatConversation
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.StableMessageList
import com.newoether.agora.ui.common.AgoraHaptics
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.viewmodel.AnimatedScrollRequest
import com.newoether.agora.viewmodel.BranchReplacementTransitionRequest
import com.newoether.agora.viewmodel.ChatViewModel
import com.newoether.agora.viewmodel.ConversationContextProjection
import com.newoether.agora.viewmodel.NEW_CHAT_WORKSPACE_ID

/** Selection transitions may temporarily expose an older graph. Keep the two owners distinct. */
internal data class LocalChatSelection(
    val id: String?,
    val current: ChatConversation?,
    val loaded: String?,
    val isNew: Boolean,
    val newEntry: Long,
    val switching: Boolean,
    val transitioningToNew: Boolean,
) {
    val draftOwner = if (isNew) NEW_CHAT_WORKSPACE_ID else id ?: NEW_CHAT_WORKSPACE_ID

    fun accepts(projection: ConversationContextProjection): Boolean =
        projection.completed && !projection.loading && !projection.failed &&
            projection.conversationId == id && projection.selectedBranchesJson == current?.selectedBranchesJson
}

@Composable
internal fun localChatSelection(viewModel: ChatViewModel) = LocalChatSelection(
    viewModel.selection.currentConversationId.collectAsState().value,
    viewModel.currentConversation.collectAsState().value,
    viewModel.indicators.loadedMessagesConversationId.collectAsState().value,
    viewModel.selection.isNewChatMode.collectAsState().value,
    viewModel.selection.newChatEntryId.collectAsState().value,
    viewModel.selection.isSwitching.collectAsState().value,
    viewModel.selection.isTransitioningToNewChat.collectAsState().value,
)

/** All position requests and the rail resolve against this one coordinator. */
internal class LocalChatViewport(
    val scroll: ChatScrollCoordinator,
    val navigation: MessageNavigation,
    val interaction: ConversationInteractionProjection,
    val hydration: ChatMessageHydrationBindings,
    val messages: State<List<ChatMessage>>,
    val displayed: State<List<ChatMessage>>,
    val visible: State<List<ChatMessage>>,
    val all: State<List<ChatMessage>>,
    val regeneration: BranchReplacementTransitionRequest?,
    val animatedRequest: AnimatedScrollRequest?,
) {
    val selectionBarSpace get() = if (interaction.shareSelectionActive) 68.dp else 0.dp

    fun timeline(id: String?) = MessageTimeline(
        id, StableMessageList(visible.value), StableMessageList(displayed.value),
        StableMessageList(all.value), hydration.observeMessage,
    )
}

@Composable
internal fun rememberLocalChatViewport(
    viewModel: ChatViewModel,
    selection: LocalChatSelection,
    customProviders: List<CustomProviderConfig>,
    initialScrollToTop: Boolean,
): LocalChatViewport {
    val currentConversationId = selection.id
    val loadedMessagesConversationId = selection.loaded
    val density = LocalDensity.current
    // Defer value reads to the narrow composition regions that actually render messages. The
    // State objects themselves are stable, so stream snapshots no longer recompose all ChatApp.
    val messagesState = viewModel.content.messages.collectAsState()
    val allMessagesState = viewModel.content.allMessages.collectAsState()
    val displayMessagesState = remember(messagesState, customProviders) { derivedStateOf { messagesState.value.map { it.forDisplay(customProviders) } } }
    val ime = WindowInsets.ime
    val initialImePx = remember(currentConversationId, ime, density) { ime.getBottom(density) }
    val scrollCoordinator = rememberChatScrollCoordinator(currentConversationId, initialImePx)
    val listState = scrollCoordinator.listState
    val navigation = remember(currentConversationId) { MessageNavigation() }
    ScreenshotInitialScrollEffect(initialScrollToTop, currentConversationId, loadedMessagesConversationId, listState)
    val absoluteBottomScrollPhase = scrollCoordinator.absoluteBottomScrollPhase
    val streamingTailController = scrollCoordinator.streamingTailController
    val renderMessagesState = rememberScrollIsolatedMessages(
        conversationId = currentConversationId,
        upstream = messagesState,
        listState = listState,
        bypassScrollIsolation =
            streamingTailController.isAutoFollowing || absoluteBottomScrollPhase.isActive,
    )
    val messageHydration = rememberChatMessageHydrationBindings(viewModel.messagePayloadHydration, customProviders)
    val conversationInteraction = rememberConversationInteractionState(
        currentConversationId = currentConversationId,
        messages = displayMessagesState,
        listState = listState,
        searchMessages = messageHydration.searchMessages,
    )
    val regeneration by viewModel.regenerationTransitions.request.collectAsState()
    val animated by viewModel.scrollRequests.request.collectAsState()
    return remember(scrollCoordinator, navigation, conversationInteraction, messageHydration,
        messagesState, displayMessagesState, renderMessagesState, allMessagesState, regeneration, animated) {
        LocalChatViewport(
            scrollCoordinator, navigation, conversationInteraction, messageHydration, messagesState,
            displayMessagesState, renderMessagesState, allMessagesState, regeneration, animated,
        )
    }
}

/** Keep transient measurements out of the model. Only the last measured composer height is saved. */
@Stable
internal class LocalChatInsets(private val barPx: MutableFloatState) {
    var barHeightPx by barPx
    var interactionBarHeightPx by mutableFloatStateOf(0f)
    var messageToolsInsetPx by mutableFloatStateOf(0f)
    var drawerProgress by mutableFloatStateOf(0f)
    var settingsButtonTopDp by mutableFloatStateOf(80f)
}

@Composable
internal fun rememberLocalChatInsets(): LocalChatInsets {
    val bar = rememberSaveable { mutableFloatStateOf(0f) }
    return remember(bar) { LocalChatInsets(bar) }
}

@Composable
internal fun LocalChatViewportEffects(
    viewModel: ChatViewModel,
    selection: LocalChatSelection,
    viewport: LocalChatViewport,
    insets: LocalChatInsets,
    isExpanded: Boolean,
    topLevelPresentation: TopLevelPresentation,
    haptics: AgoraHaptics,
    onSnackbarOffsetChanged: (Dp) -> Unit,
) {
    val density = LocalDensity.current
    val barHeight = remember(insets, density) { derivedStateOf { with(density) { insets.barHeightPx.toDp() } } }
    val ime = WindowInsets.ime
    val motionPolicy = LocalAgoraMotionPolicy.current
    val isLoading by viewModel.content.isLoading.collectAsState()
    val isStopping by viewModel.queue.isStopping.collectAsState()
    ChatViewportEffects(ime, barHeight) { imeBottomPx, measuredBarHeight ->
        val bottomInset = if (isExpanded) {
            with(density) { maxOf(imeBottomPx, WindowInsets.navigationBars.getBottom(this)).toDp() }
        } else 0.dp
        SnackbarOffsetEffect(
            drawerProgress = insets.drawerProgress,
            isExpanded = isExpanded,
            bottomBarHeight = measuredBarHeight,
            settingsButtonTopDp = insets.settingsButtonTopDp,
            bottomInset = bottomInset,
            onOffsetChanged = onSnackbarOffsetChanged,
        )
        viewport.scroll.BindLayoutObservation(
            currentConversationId = selection.id,
            loadedMessagesConversationId = selection.loaded,
            imeBottomPx = imeBottomPx,
            density = density,
        )
        viewport.scroll.BindTransitionEffects(
            selection = selection,
            messages = viewport.messages,
            density = density,
            motionPolicy = motionPolicy,
            bottomBarHeight = measuredBarHeight,
            shareSelectionBarSpace = viewport.selectionBarSpace,
            imeBottomPx = imeBottomPx,
            switching = viewModel.switchingScroll,
            projection = viewModel.conversationContextProjection,
            scrollRequests = viewModel.scrollRequests,
            haptics = haptics,
            chatPresented = topLevelPresentation == TopLevelPresentation.CHAT,
        )
        viewport.scroll.BindRequestEffects(
            currentConversationId = selection.id,
            isNewChatMode = selection.isNew,
            isLoading = isLoading,
            isStopping = isStopping,
            isSwitching = selection.switching,
            conversationSearchActive = viewport.interaction.searchActive,
            shareSelectionActive = viewport.interaction.shareSelectionActive,
            regenerationTransition = viewport.regeneration,
            animatedScrollRequest = viewport.animatedRequest,
            messages = viewport.messages,
            density = density,
            motionPolicy = motionPolicy,
            bottomBarHeight = measuredBarHeight,
            shareSelectionBarSpace = viewport.selectionBarSpace,
            onRegenerationScrollFinished = viewModel.regenerationTransitions::acknowledgeScroll,
            onRegenerationTransitionFinished = viewModel.regenerationTransitions::complete,
            onAnimatedScrollFinished = viewModel.scrollRequests::complete,
        )
    }
}