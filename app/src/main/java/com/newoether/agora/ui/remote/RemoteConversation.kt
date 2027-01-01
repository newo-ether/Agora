package com.newoether.agora.ui.remote

import com.newoether.agora.model.MessageSegment
import com.newoether.agora.ui.chat.message.LocalRemotePlayback
import com.newoether.agora.ui.chat.message.MarkdownAudioOverlayHost
import com.newoether.agora.ui.chat.message.rememberRemotePlayback

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.isContextCompact
import com.newoether.agora.model.ToolImageAttachment
import com.newoether.agora.model.StableMessageList
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.remote.*
import com.newoether.agora.ui.chat.*
import com.newoether.agora.ui.chat.bottombar.*
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.components.AnimatedBlobBackground
import com.newoether.agora.ui.components.clearFocusOnTap
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.util.gradientBlur
import kotlinx.coroutines.flow.filterNotNull

internal fun RemoteState.isAnsweringForHaptics(body: ChatMessage?): Boolean {
    val live = runtime ?: return false
    val tail = messageGroups.lastOrNull()?.stub ?: return false
    return hydrationEnabled && verifiedSessionAccess && !error && live.isRunning &&
        !live.compacting && live.question == null && live.activeTurnId != null &&
        tail.runId == live.activeTurnId && tail.status == MessageStatus.SENDING &&
        body != null && body.id == tail.id && body.runId == tail.runId && body.isAnsweringForHaptics()
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun RemoteConversation(
    state: RemoteState, vm: RemoteViewModel, settings: SettingsRepository, active: Boolean, onBack: () -> Unit,
    onMediaClick: (List<String>, Int) -> Unit,
    onSnackbarOffsetChanged: (androidx.compose.ui.unit.Dp?) -> Unit = {},
) {
    val owner = state.owner ?: return
    val payloadOwner = state.payloadOwner ?: return
    val descriptions = remember(state.messageGroups) { state.messageGroups.actionDescriptions() }
    val actions = rememberRemoteMessageActions(remember(state, vm) {
        RemoteMessageActionBinding(state, descriptions, vm::messageAction)
    })
    val playback = rememberRemotePlayback(state.accessOwner ?: payloadOwner)
    val session = state.session ?: return
    val density = LocalDensity.current
    val motion = LocalAgoraMotionPolicy.current
    val chatWindow = androidx.compose.ui.platform.LocalWindowInfo.current
    val blur by settings.appearance.blurEffectsEnabled.state.collectAsState(initial = false)
    val amoled by settings.appearance.amoledEnabled.state.collectAsState(initial = false)
    val stickToBottom by settings.appearance.stickToBottom.state.collectAsState(initial = true)
    var expanded by remember(owner) { mutableStateOf(false) }
    BackHandler(active && expanded) { expanded = false }
    val spacer = rememberComposerSpacerAnimation(expanded, motion.allowSpatialTransitions, with(density) { 44.dp.toPx() })
    val controls = rememberPageInput(state, vm, owner, active, onSnackbarOffsetChanged)
    val (input, menus, permissions, editor, panels, uncovered, usage, newChatEntry) = controls
    val stopping = state.isStopping
    val messages = remember(state.messageGroups) { state.messageGroups.map { it.stub } }
    val tail = remember(messages, state.runtime?.compacting, state.runtime?.activeTurnId) {
        messages.remoteLiveMessage(state.runtime)
    }
    val generationVisible = tail != null
    val source = rememberHistorySource(vm, owner, payloadOwner)
    val streaming = liveRemoteMessage(state, tail, source)
    val messageState = rememberUpdatedState(messages)
    val ime = WindowInsets.ime.getBottom(density)
    val scroll = rememberChatScrollCoordinator(owner, ime)
    val navigation = remember(owner) { MessageNavigation() }
    val showRail by settings.appearance.messageNavigation.state.collectAsState()
    val historyOverscroll = rememberRemoteHistoryOverscroll(scroll.listState)
    val interaction = rememberRemoteSearch(state, vm, owner, payloadOwner, active, messageState, scroll)
    var barHeightPx by remember { mutableFloatStateOf(0f) }
    // Keep the retained page's row and measured inset until the page finishes exiting.
    val toolsOwner = state.sessionKey(session.parentId ?: session.id).takeIf {
        !state.isDraft && (state.verifiedSessionAccess || session.returnTo != null || session.agents != null)
    }
    var toolsHeight by remember(toolsOwner) { mutableFloatStateOf(0f) }
    var toolsInset by remember(toolsOwner) { mutableFloatStateOf(0f) }
    val selectionSpace = if (interaction.shareSelectionActive) 68.dp else 0.dp
    val messageInset = selectionSpace + with(density) { toolsInset.toDp() }
    val barHeight = with(density) { barHeightPx.toDp() }
    RemoteSnackbarAnchor(active, expanded, barHeight, ime, onSnackbarOffsetChanged)
    val topBarHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 64.dp
    val viewport = rememberHistoryViewport(state, vm, active, controls, messageState, scroll, interaction,
        ime, barHeight, selectionSpace, generationVisible, streaming)
    val switching = viewport.switching
    val entering = viewport.entering
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).clearFocusOnTap()
        .onSizeChanged { scroll.recordViewportHeight(it.height) }) {
        val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
        if (!amoled) AnimatedBlobBackground(centerAlpha = if (dark) 0.02f else 0f,
            quarterAlpha = if (dark) 0.01f else 0f, blurRadius = 40f, dark = dark,
            blurEnabled = blur, motionEnabled = false)
        // Insets are declared explicitly via contentWindowInsets above; the empty
        // content padding is intentional, so the Material3 usage lint does not apply.
        @Suppress("UnusedMaterial3ScaffoldPaddingParameter")
        Scaffold(containerColor = Color.Transparent, contentWindowInsets = WindowInsets(0, 0, 0, 0), topBar = {
            RemoteHeader(state, vm, active, switching, controls, interaction, navigation, messages.isNotEmpty(), onBack)
        }) { _ ->
            Box(Modifier.fillMaxSize()) {
                val windowHeight = with(density) { chatWindow.containerSize.height.toDp().value.coerceAtLeast(1f) }
                val pivotY = chatContentPivotY(windowHeight, topBarHeight, barHeight)
                AnimatedContent(
                    // Remote has no separate launch screen. Only a change of draft mode animates.
                    targetState = state.isDraft to true,
                    transitionSpec = { chatMainContentTransition(motion, pivotY) },
                    modifier = Modifier.fillMaxSize(),
                    label = "RemoteChatContent",
                ) { (draft, _) ->
                    if (!draft) {
                        val retaining = state.isDraft || entering
                        val frame = rememberRemoteHistoryFrame(retaining) {
                            val history = StableMessageList(messages)
                            val timeline = MessageTimeline(
                                owner, StableMessageList(viewport.rows.value), history, history,
                                source.observe, source.initialMessage,
                            )
                            RemoteHistoryFrame(
                                timeline, source, scroll, navigation, interaction,
                                streaming, generationVisible, switching, viewport.leadingSpace, messageInset, actions?.permissions,
                            )
                        } ?: return@AnimatedContent
                        val search = frame.interaction
                        val interactiveOwner = owner.takeIf { active && !retaining }
                        val historyModifier = if (frame.owner == interactiveOwner) Modifier else exitingContent
                        RemoteHistoryProviders(frame.source, vm, state.accessOwner, playback) {
                            MessageList(
                                timeline = frame.timeline,
                                viewport = MessageViewport(
                                    frame.scroll, frame.navigation,
                                    contentPadding = MessageListPadding(top = 140.dp + frame.leadingSpace.dp) {
                                        barHeight + frame.messageInset
                                    },
                                    follow = viewport.follow,
                                    stickToBottom = !state.isDraft && stickToBottom && !navigation.seeking,
                                    request = viewport.request?.takeIf { it.conversationId == frame.owner },
                                ),
                                commands = frame.commands(interactiveOwner, actions),
                                interaction = search,
                                media = MessageMedia(onMediaClick),
                                overscrollEffect = historyOverscroll,
                                run = MessageRun(
                                    sendEdits = input.sendEdits.takeIf { frame.owner == interactiveOwner },
                                    isLoading = frame.loading, isSwitching = frame.switching, streamingMessage = frame.streaming,
                                    isStopping = stopping && frame.owner == owner,
                                    regenerationTransition = viewport.replacement?.takeIf { frame.owner == owner },
                                    onRegenerationFadeOutFinished = vm.regenerationTransitions::acknowledgeFade,
                                    isCompacting = frame.streaming?.isContextCompact() == true,
                                ),
                                style = remoteMessageStyle(settings),
                                modifier = historyModifier.fillMaxSize().gradientBlur(blurAtTopDp = if (blur) 8f else 0f,
                                    blurAtBottomDp = 0f, fadeHeightDp = 40f, bottomOverlayHeight = barHeight + with(density) { spacer.outerHeightPx.toDp() } + 12.dp),
                                leadingContentLayer = { RemoteHistoryProgress(viewport.progress) },
                            )
                        }
                    }
                    if (draft == state.isDraft && (!switching || state.error || newChatEntry)) {
                        RemoteEmptyConversation(
                            state = state,
                            active = active,
                            topBarHeight = topBarHeight,
                            bottomBarHeight = barHeight,
                            onRetry = vm::retryConnection,
                        )
                    }
                }
                RemoteNavigation(state, navigation, scroll, showRail,
                    !active || switching || interaction.searchActive || interaction.shareSelectionActive,
                    barHeight + with(density) { toolsHeight.toDp() }, source, viewport.showBottomButton)
                RemoteShareOverlay(state, vm, active && !switching, interaction, barHeight)
                ChatSwitchingOverlay(
                    isSwitching = viewport.showCover,
                    isTransitioningToNewChat = false,
                    topBarHeight = topBarHeight,
                    bottomBarHeight = barHeight,
                    appearance = viewport.cover,
                    onOpaque = viewport.pendingCoverId?.takeIf { active }?.let { id ->
                        { vm.branchSwitches.acknowledgeCover(id) }
                    },
                )
            }
        }
        MarkdownAudioOverlayHost(hidden = expanded, remotePlayer = playback.audio)
        if (toolsOwner != null) {
            val capsuleDisplayMode by settings.appearance.subagentCapsuleDisplayMode.state.collectAsState()
            RemoteConversationTools(
                state, vm, Modifier.align(Alignment.BottomCenter).padding(bottom = barHeight)
                    .then(if (active) Modifier else exitingContent),
                active = active,
                capsuleDisplayMode = capsuleDisplayMode,
                onHeightChanged = { toolsHeight = it },
                onMessageInsetChanged = { toolsInset = it },
            )
        }
        ChatComposerSurface(expanded, { barHeightPx = it }, Modifier.align(Alignment.BottomCenter), spacer.outerHeightPx) {
            RemoteInputBar(state, vm, active, input, expanded, { expanded = it }, spacer.isRunning,
                scroll::setComposerInputFocused, onMediaClick, uncovered) { submitting ->
                RemoteInputChoices(state, vm, active, submitting, menus, panels, editor, usage) {
                    permissions.value = true
                }
            }
        }
    }
    if (editor != null) {
        key(panels) { RemoteComposerDialogs(editor, active, panels) }
    } else {
        RemoteChoiceSheets(state, vm, active, panels)
    }
}

private data class PageInput(
    val input: RemoteDraftInput, val menus: RemoteInputMenus, val permissions: MutableState<Boolean>,
    val editor: RemoteComposerEditor?, val panels: RemoteComposerPanels, val uncovered: Boolean,
    val usage: RemoteRuntime?, val newChatEntry: Boolean,
)

@Composable
private fun rememberPageInput(
    state: RemoteState, vm: RemoteViewModel, owner: String, active: Boolean, onSnackbarOffsetChanged: (Dp?) -> Unit,
): PageInput {
    val haptics = LocalAgoraHaptics.current
    val chatWindow = androidx.compose.ui.platform.LocalWindowInfo.current
    val input = remember(owner) { RemoteDraftInput(state.drafts[owner].orEmpty()) }
    val focus = input.focus
    val ready = state.isDraft || state.runtime?.status in setOf("idle", "active", "running", "ready")
    val newChatEntry = remember(owner) { state.composerFocusOwner == owner }
    ChatLaunchInteractionEffects(
        initialComposerFocusReady = active && ready && state.composerFocusOwner == owner,
        inputFocusRequester = focus,
        onShowLaunchContent = {},
        onInitialFocusRequested = { vm.completeComposerFocus(owner) },
    )
    val menus = remember(owner) { RemoteInputMenus() }
    val permissions = remember(state.accessOwner) { mutableStateOf(false) }
    RemoteInputPermission(state, vm, permissions)
    val editor = state.composer?.let { RemoteComposerEditor(state, it, vm, haptics) }
    val panels = remember(state.accessOwner, state.selectedModel, editor != null) { RemoteComposerPanels() }
    val uncovered = active && chatWindow.isWindowFocused && menus.active.value == null && !permissions.value && !panels.visible
    val draftEstimate = editor?.let { remoteComposerPreview(it, active, panels) }
    val usage = rememberRemoteContext(state, draftEstimate)
    LaunchedEffect(usage != null) {
        if (usage == null && menus.active.value == "context") menus.active.value = null
    }
    LaunchedEffect(state.canChooseModel) {
        if (!state.canChooseModel && menus.active.value == "model") menus.active.value = null
    }
    LaunchedEffect(active) {
        if (!active) {
            menus.active.value = null
            panels.close()
            // Release the snackbar anchor the moment the page stops being current. Waiting for
            // dispose would keep the composer-height padding through the whole exit transition,
            // because GuardedAnimatedContent keeps outgoing pages composed until it finishes.
            onSnackbarOffsetChanged(null)
        }
    }
    return PageInput(input, menus, permissions, editor, panels, uncovered, usage, newChatEntry)
}

@Composable
private fun rememberHistorySource(vm: RemoteViewModel, owner: String, payloadOwner: String): RemoteHistorySource {
    // The outgoing LazyColumn can measure rows after a different session is selected.
    // Bind every read to this frame's source and session, independently of the shared draft.
    val observe = remember(vm, payloadOwner) { { id: String -> vm.observeMessage(payloadOwner, id) } }
    val loadToolImage: suspend (String, String) -> com.newoether.agora.model.ToolImageAttachment = remember(owner, payloadOwner, vm) {
        { id, revision -> vm.loadToolImage(payloadOwner, id, revision) }
    }
    val initialMessage = remember(vm, payloadOwner) { { id: String -> vm.cachedMessage(payloadOwner, id) } }
    return remember(payloadOwner, observe, initialMessage, loadToolImage) {
        RemoteHistorySource(payloadOwner, observe, initialMessage, loadToolImage)
    }
}

@Composable
private fun liveRemoteMessage(state: RemoteState, tail: ChatMessage?, source: RemoteHistorySource): ChatMessage? {
    val observe = source.observe
    val initialMessage = source.initialMessage
    val payloadOwner = source.payloadOwner
    return tail?.let { message ->
        val marker = message.takeIf { it.isContextCompact() }
        if (marker != null && state.messageGroups.lastOrNull { it.stub.id == marker.id }
                ?.nodes?.singleOrNull()?.hasCompactDetail != true) marker
        else key(payloadOwner, message.id) {
            // A suspended observer does not delete the body already shown during navigation.
            val flow = remember(observe, message.id) { observe(message.id).filterNotNull() }
            val payload by flow.collectAsState(initial = initialMessage(message.id))
            payload ?: marker
        }
    }
}

@Composable
private fun rememberRemoteSearch(
    state: RemoteState, vm: RemoteViewModel, owner: String, payloadOwner: String, active: Boolean,
    messageState: State<List<ChatMessage>>, scroll: ChatScrollCoordinator,
): ConversationInteractionProjection {
    val focusManager = LocalFocusManager.current
    val searchMessages: suspend (String, List<String>) -> List<com.newoether.agora.model.ChatMessage> =
        remember(owner, payloadOwner, state.hydrationRevision) { { _, ids -> vm.searchMessages(payloadOwner, ids) } }
    val searchAllMessages = remember(owner, payloadOwner, vm, state.hydrationEnabled, state.hydrationRevision) {
        { query: String -> vm.searchHistory(query) }
    }
    val interaction = rememberConversationInteractionState(owner, messageState, scroll.listState, searchMessages,
        searchAllMessages = searchAllMessages)
    BackHandler(active && interaction.searchActive) {
        interaction.dismissSearch()
        focusManager.clearFocus()
    }
    return interaction
}

@Composable
private fun RemoteSnackbarAnchor(active: Boolean, expanded: Boolean, barHeight: Dp, ime: Int, onSnackbarOffsetChanged: (Dp?) -> Unit) {
    val density = LocalDensity.current
    // Publish the snackbar anchor to the app root with the same effect chat uses, so the
    // snackbar floats above the chat bottom bar instead of covering it. Leaving the page
    // clears the value (see the LaunchedEffect(active) above, which fires as soon as the
    // back navigation starts); non-conversation Remote pages keep the nav-bar-inset placement.
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    SnackbarOffsetEffect(
        drawerProgress = 0f,
        isExpanded = expanded,
        bottomBarHeight = barHeight,
        settingsButtonTopDp = 80f,
        bottomInset = maxOf(navBarBottom, with(density) { ime.toDp() }),
        active = active,
        onOffsetChanged = { onSnackbarOffsetChanged(it) },
    )
    DisposableEffect(Unit) { onDispose { onSnackbarOffsetChanged(null) } }
}

@Composable
private fun rememberHistoryBoundary(
    owner: String, state: RemoteState, vm: RemoteViewModel, scroll: ChatScrollCoordinator,
    messageState: State<List<ChatMessage>>, entering: Boolean, initiallyPositioned: Boolean,
    active: Boolean, switching: Boolean, searchActive: Boolean, positioned: (Boolean) -> Unit,
): Boolean {
    val onPositioned by rememberUpdatedState(positioned)
    val historyStartId = messageState.value.firstOrNull()?.id
    val atHistoryBoundary by remember(scroll.listState, historyStartId) {
        derivedStateOf {
            historyStartId != null && !scroll.listState.canScrollBackward &&
                scroll.listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 0 }?.key == historyStartId
        }
    }
    val currentHistoryBoundary = rememberUpdatedState(atHistoryBoundary)
    LaunchedEffect(owner, state.hydrationEnabled, entering) {
        if (state.hydrationEnabled && !initiallyPositioned && !entering) {
            // Measure the actual collapsed rows under the switching cover. Only when
            // both ends fit, admit one bounded batch before revealing the conversation.
            var settled = scroll.settleOpenedConversation(messageState)
            if (settled && currentHistoryBoundary.value &&
                !scroll.listState.canScrollForward && vm.state.value.historyCursor != null) {
                vm.fillOpeningHistory(owner)
                settled = scroll.settleOpenedConversation(messageState)
            }
            onPositioned(settled)
        }
    }
    var edgeDrag by remember(owner) { mutableStateOf(false) }
    // The list survives a parent/child switch, but the drag flag belongs to one conversation.
    LaunchedEffect(owner, scroll.listState) {
        scroll.listState.interactionSource.interactions.collect { action ->
            if (action is androidx.compose.foundation.interaction.DragInteraction.Start) edgeDrag = true
        }
    }
    LaunchedEffect(owner, active, switching, searchActive, state.error) {
        if (!active || switching || searchActive || state.error) return@LaunchedEffect
        // Topology passes through scroll isolation before the list measures it. An old
        // layout is not the boundary of the newly admitted page, even while still at index 0.
        snapshotFlow { currentHistoryBoundary.value to edgeDrag }.collect { (atTop, moving) ->
            if (atTop && moving) {
                edgeDrag = false
                vm.loadMore()
            }
        }
    }
    return atHistoryBoundary
}

@Composable
private fun RemoteHeader(
    state: RemoteState, vm: RemoteViewModel, active: Boolean, switching: Boolean, controls: PageInput,
    interaction: ConversationInteractionProjection, navigation: MessageNavigation, hasMessages: Boolean, onBack: () -> Unit,
) {
    val session = state.session ?: return
    val panels = controls.panels
    val usage = controls.usage
    val focusManager = LocalFocusManager.current
    val haptics = LocalAgoraHaptics.current
    val connectionStatus = state.remoteConnectionStatus()
    val pageMenu = remoteConversationMenu(
        state, vm, active && !switching, interaction,
        onPrompt = { panels.prompt = true }, clearFocus = { focusManager.clearFocus() },
    )
    ChatTopBar(
        isNewChatMode = false, conversations = emptyList(),
        currentConversationId = session.id, currentConversationTitle = session.displayTitle(stringResource(R.string.new_chat)),
        totalTokens = usage?.contextTokens ?: 0,
        contextTokenBudget = usage?.contextWindow ?: 0,
        contextAvailable = usage != null,
        subtitle = state.conversationStatusText(connectionStatus),
        subtitleLeading = { RemoteStatusDot(connectionStatus) },
        searchActive = interaction.searchActive, searchQuery = interaction.searchQuery,
        searchMatchIndex = interaction.searchMatchIndex, searchMatchCount = interaction.searchMatches.size,
        onSearchQueryChange = interaction::updateSearchQuery,
        onSearchPrevious = { if (interaction.previousSearchMatch()) haptics.selection() },
        onSearchNext = { if (interaction.nextSearchMatch()) haptics.selection() },
        onSearchDismiss = { interaction.dismissSearch(); focusManager.clearFocus() },
        onNavigateBack = onBack, onOpenDrawer = onBack, onSystemPromptClick = { panels.prompt = true },
        onNewChat = {
            if (active && !state.controlling && !state.isDraft && state.canCreate) vm.newSession()
        },
        newChatEnabled = state.isDraft || state.canCreate,
        navigationEnabled = active && !switching && !interaction.shareSelectionActive && hasMessages,
        onNavigationClick = { navigation.indexOpen = true },
        moreMenuKey = state.accessOwner,
        moreMenuContent = pageMenu,
    )
}

@Composable
private fun RemoteHistoryProviders(
    source: RemoteHistorySource, vm: RemoteViewModel, accessOwner: String?,
    playback: com.newoether.agora.ui.chat.message.RemotePlayback, content: @Composable () -> Unit,
) {
    val detailOwner = source.payloadOwner
    val loadDetail = remember<suspend (MessageSegment) -> MessageSegment>(
        vm, detailOwner, accessOwner,
    ) { { segment -> vm.loadToolDetail(detailOwner, segment) } }
    CompositionLocalProvider(com.newoether.agora.ui.chat.message.LocalToolImageLoader provides source.loadToolImage,
        LocalRemotePlayback provides playback,
        com.newoether.agora.ui.chat.message.LocalRemoteFileLoader provides { file, dir, progress ->
            vm.files.load(source.payloadOwner, file, dir, progress)
        },
        com.newoether.agora.ui.chat.message.LocalToolDetailLoader provides loadDetail) {
        content()
    }
}

@Composable
private fun remoteMessageStyle(settings: SettingsRepository): MessageStyle {
    val inlineMath by settings.appearance.parseInlineDollarMath.state.collectAsState(initial = false)
    val autoWrapCodeBlocks by settings.appearance.autoWrapCodeBlocks.state.collectAsState(initial = true)
    val toolCallDisplayMode by settings.appearance.toolCallDisplayMode.state.collectAsState()
    val thinkingSegmentDisplayMode by settings.appearance.thinkingSegmentDisplayMode.state.collectAsState()
    val autoExpandActiveGroup by settings.appearance.autoExpandActiveGroup.state.collectAsState()
    return MessageStyle(
        parseInlineDollarMath = inlineMath, autoWrapCodeBlocks = autoWrapCodeBlocks,
        toolCallDisplayMode = toolCallDisplayMode, thinkingSegmentDisplayMode = thinkingSegmentDisplayMode,
        autoExpandActiveGroup = autoExpandActiveGroup,
    )
}

@Composable
private fun BoxScope.RemoteHistoryProgress(historyProgress: MutableTransitionState<Boolean>) {
    Box(
        modifier = Modifier.matchParentSize().offset(y = (-30).dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        AnimatedVisibility(
            visibleState = historyProgress,
            enter = fadeIn(tween(300)),
            exit = fadeOut(tween(300)),
        ) {
            MotionAwareCircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun BoxScope.RemoteNavigation(
    state: RemoteState, navigation: MessageNavigation, scroll: ChatScrollCoordinator, showRail: Boolean, hidden: Boolean,
    bottom: Dp, source: RemoteHistorySource, showBottomButton: Boolean,
) {
    MessageNavigator(
        navigation, scroll, showRail, hidden,
        bottom, source.observe,
        // Classify interrupted replies from admitted nodes without fetching remote history.
        terminalAnswerIds = if (navigation.indexOpen) remember(state.messageGroups) {
            state.messageGroups.filter { group ->
                group.stub.status == MessageStatus.ERROR && group.nodes.any {
                    !it.error && it.activity == null && (it.hasContent ?: (it.textLength > 0))
                }
            }.mapTo(mutableSetOf()) { it.stub.id }
        } else null,
    )
    ChatBottomScrollButton(
        showBottomButton && !navigation.visible,
        bottom,
    ) {
        scroll.requestAbsoluteBottomScroll()
    }
}

private class RemoteViewport(
    val switching: Boolean, val entering: Boolean, val showCover: Boolean, val cover: MutableTransitionState<Boolean>,
    val showBottomButton: Boolean, val rows: State<List<ChatMessage>>, val leadingSpace: Int,
    val follow: StreamingTailAvailability, val progress: MutableTransitionState<Boolean>,
    val request: com.newoether.agora.viewmodel.AnimatedScrollRequest?,
    val replacement: com.newoether.agora.viewmodel.BranchReplacementTransitionRequest?,
    val pendingCoverId: Long?,
)

@Composable
private fun rememberHistoryViewport(
    state: RemoteState, vm: RemoteViewModel, active: Boolean, controls: PageInput,
    messageState: State<List<ChatMessage>>, scroll: ChatScrollCoordinator, interaction: ConversationInteractionProjection,
    ime: Int, barHeight: Dp, selectionSpace: Dp, generationVisible: Boolean, streaming: ChatMessage?,
): RemoteViewport {
    val owner = requireNotNull(state.owner)
    val messages = messageState.value
    val stopping = state.isStopping
    val density = LocalDensity.current
    val motion = LocalAgoraMotionPolicy.current
    val haptics = LocalAgoraHaptics.current
    val uncovered = controls.uncovered
    val newChatEntry = controls.newChatEntry
    val visibleHaptics by rememberUpdatedState(haptics.takeIf { uncovered })
    val animatedScrollRequest by vm.animatedScrollRequest.collectAsState()
    val replacements = vm.regenerationTransitions
    val transition by replacements.request.collectAsState()
    val replacement = transition?.takeIf { it.conversationId == owner }
    var initiallyPositioned by remember(owner) { mutableStateOf(state.isDraft) }
    val branches = vm.branchSwitches
    val selection by branches.request.collectAsState()
    val branch = selection?.takeIf { it.conversationId == owner }
    val switching = !initiallyPositioned || branch != null
    // One cover belongs to the mounted chat, even when the first page replaces a
    // provisional child identity with a canonical access grant during the fade.
    val cover = remember { MutableTransitionState(false) }
    val showCover = branch != null || (!initiallyPositioned && !state.error && !newChatEntry) ||
        (messages.isEmpty() && state.loading)
    val entering = switching && showCover && !(cover.currentState && cover.isIdle)
    AnsweringHapticEffect(
        active = uncovered && !switching && !stopping && state.isAnsweringForHaptics(streaming),
        haptics = haptics,
    )
    val showBottomButton by rememberAbsoluteBottomButtonVisible(
        conversationId = owner,
        loadedMessagesConversationId = owner.takeIf { initiallyPositioned },
        isNewChatMode = newChatEntry && messages.isEmpty(),
        isSwitching = switching,
        shareSelectionActive = interaction.shareSelectionActive,
        isNearAbsoluteBottom = scroll.isNearAbsoluteBottom,
        absoluteBottomScrollPhase = scroll.absoluteBottomScrollPhase,
        listState = scroll.listState,
        streamingTailController = scroll.streamingTailController,
        regenerationScrollActive = animatedScrollRequest?.conversationId == owner || replacement?.scrollFinished == false,
        imeBottomAnchorActive = scroll.imeBottomAnchorState.active,
    )
    scroll.BindLayoutObservation(owner, owner, ime, density)
    scroll.BindImeEffects(owner, messageState, density, barHeight, selectionSpace, ime)
    scroll.BindRequestEffects(owner, state.isDraft, generationVisible, stopping, switching, interaction.searchActive,
        interaction.shareSelectionActive, replacement, animatedScrollRequest, messageState, density, motion, barHeight, selectionSpace,
        onRegenerationScrollFinished = replacements::acknowledgeScroll,
        onRegenerationTransitionFinished = replacements::complete,
        onAnimatedScrollFinished = vm::completeAnimatedScroll)
    val renderMessages = rememberScrollIsolatedMessages(owner, messageState, scroll.listState,
        bypassScrollIsolation = switching || scroll.absoluteBottomScrollPhase.isActive || scroll.streamingTailController.isAutoFollowing)
    LaunchedEffect(owner, branch, entering) {
        val request = branch ?: return@LaunchedEffect
        if (entering || !request.readyForUi) return@LaunchedEffect
        var settled = false
        try {
            settled = scroll.settleSelectedBranch(renderMessages, request.targetMessageId)
        } finally {
            branches.finish(request.id, settled)
        }
    }
    var initialLeadingSpace by remember(owner) { mutableStateOf<Int?>(null) }
    val leadingSpace = initialLeadingSpace ?: messageListPageLeadingSpacing(renderMessages.value.firstOrNull())
    SideEffect { if (initialLeadingSpace == null && renderMessages.value.isNotEmpty()) initialLeadingSpace = leadingSpace }
    val follow = streamingTailAvailability(
        generationActive = generationVisible,
        blocked = stopping || switching || interaction.searchActive || interaction.shareSelectionActive || !motion.allowProgrammaticScrollMotion,
        programmaticHandoff = scroll.imeBottomAnchorState.active ||
            scroll.absoluteBottomScrollPhase.isActive || animatedScrollRequest?.conversationId == owner || replacement != null,
    )
    val atHistoryBoundary = rememberHistoryBoundary(owner, state, vm, scroll, messageState, entering, initiallyPositioned,
        active, switching, interaction.searchActive) { settled ->
        initiallyPositioned = true
        val latest = vm.state.value
        if (settled && latest.owner == owner && latest.hydrationEnabled && !latest.error) visibleHaptics?.confirm()
    }
    val historyProgress = remember(owner) { androidx.compose.animation.core.MutableTransitionState(false) }
    SideEffect {
        historyProgress.targetState = active && !switching && !interaction.searchActive &&
            state.loadingMore && atHistoryBoundary
    }
    return RemoteViewport(switching, entering, showCover, cover, showBottomButton, renderMessages,
        leadingSpace, follow, historyProgress, animatedScrollRequest, replacement,
        branch?.takeUnless { it.readyForUi }?.id)
}
