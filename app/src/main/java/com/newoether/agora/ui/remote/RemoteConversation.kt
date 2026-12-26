package com.newoether.agora.ui.remote

import com.newoether.agora.ui.chat.message.LocalRemotePlayback
import com.newoether.agora.ui.chat.message.MarkdownAudioOverlayHost
import com.newoether.agora.ui.chat.message.rememberRemotePlayback

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.inferModelAlias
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
import com.newoether.agora.ui.common.thinkingControlShortLabel
import com.newoether.agora.ui.common.openAiServiceTierShortLabel
import com.newoether.agora.ui.components.AnimatedBlobBackground
import com.newoether.agora.ui.components.clearFocusOnTap
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.util.gradientBlur
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.AgoraExposedDropdownMenu

// newSession clears the live message groups immediately. Keep the last displayed rows
// and their original hydration bindings only for the lifetime of the outgoing list.
private class RemoteHistoryFrame(
    val owner: String,
    val rows: List<ChatMessage>,
    val messages: List<ChatMessage>,
    val scroll: ChatScrollCoordinator,
    val navigation: MessageNavigation,
    val interaction: ConversationInteractionProjection,
    val streaming: ChatMessage?,
    val loading: Boolean,
    val switching: Boolean,
    val leadingSpace: Int,
    val messageInset: Dp,
    val observe: (String) -> Flow<ChatMessage?>,
    val initialMessage: (String) -> ChatMessage?,
    val loadToolImage: suspend (String, String) -> ToolImageAttachment,
)

internal fun RemoteState.isAnsweringForHaptics(body: ChatMessage?): Boolean {
    val live = runtime ?: return false
    val tail = messageGroups.lastOrNull()?.stub ?: return false
    return hydrationEnabled && verifiedSessionAccess && !error && live.isRunning &&
        !live.compacting && live.question == null && live.activeTurnId != null &&
        tail.runId == live.activeTurnId && tail.status == MessageStatus.SENDING &&
        body != null && body.id == tail.id && body.runId == tail.runId && body.isAnsweringForHaptics()
}

private val exitingContent = Modifier.clearAndSetSemantics {}.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
    }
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
    val actions = rememberRemoteMessageActions(state, vm)
    val playback = rememberRemotePlayback(state.accessOwner ?: payloadOwner)
    val session = state.session ?: return
    val connectionStatus = state.remoteConnectionStatus()
    val density = LocalDensity.current
    val motion = LocalAgoraMotionPolicy.current
    val haptics = LocalAgoraHaptics.current
    val chatWindow = androidx.compose.ui.platform.LocalWindowInfo.current
    val blur by settings.blurEffectsEnabled.collectAsState(initial = false)
    val amoled by settings.amoledEnabled.collectAsState(initial = false)
    val inlineMath by settings.parseInlineDollarMath.collectAsState(initial = false)
    val stickToBottom by settings.stickToBottom.collectAsState(initial = true)
    val autoWrapCodeBlocks by settings.autoWrapCodeBlocks.collectAsState(initial = true)
    val toolCallDisplayMode by settings.toolCallDisplayMode.collectAsState()
    val thinkingSegmentDisplayMode by settings.thinkingSegmentDisplayMode.collectAsState()
    val autoExpandActiveGroup by settings.autoExpandActiveGroup.collectAsState()
    var expanded by remember(owner) { mutableStateOf(false) }
    BackHandler(active && expanded) { expanded = false }
    val spacer = rememberComposerSpacerAnimation(expanded, motion.allowSpatialTransitions, with(density) { 44.dp.toPx() })
    val field = remember(owner) { TextFieldState(state.drafts[owner].orEmpty()) }
    val focus = remember { FocusRequester() }
    val attempt = state.attempts[owner]
    val attachments = state.attachments[owner].orEmpty()
    val running = state.runtime?.isRunning == true
    val stopping = state.isStopping
    val ready = state.isDraft || state.runtime?.status in setOf("idle", "active", "running", "ready")
    val newChatEntry = remember(owner) { state.composerFocusOwner == owner }
    ChatLaunchInteractionEffects(
        initialComposerFocusReady = active && ready && state.composerFocusOwner == owner,
        inputFocusRequester = focus,
        onShowLaunchContent = {},
        onInitialFocusRequested = { vm.completeComposerFocus(owner) },
    )
    val messages = remember(state.messageGroups) { state.messageGroups.map { it.stub } }
    val tail = messages.lastOrNull()?.takeIf {
        it.status in setOf(MessageStatus.SENDING, MessageStatus.THINKING, MessageStatus.TOOL_CALLING)
    }
    val generationVisible = tail != null
    var showPermissions by remember(state.accessOwner) { mutableStateOf(false) }
    val selectedPermission = state.selectedPermission
    if (showPermissions && session.parentId.isNullOrBlank() && session.returnTo == null) {
        val target = state.accessOwner
        RemotePermissionSheet(selectedPermission, remoteSourceName(state.selectedAdapter), { showPermissions = false }) {
            if (vm.state.value.accessOwner == target && vm.state.value.canEditPermission) {
                haptics.selection()
                vm.desktopControl(it)
            }
        }
    }
    var activeMenu by remember(owner) { mutableStateOf<String?>(null) }
    var lastModelDismissTime by remember(owner) { mutableLongStateOf(0L) }
    var lastContextDismissTime by remember(owner) { mutableLongStateOf(0L) }
    var lastToolsDismissTime by remember(owner) { mutableLongStateOf(0L) }
    var showThinkingSheet by remember(owner) { mutableStateOf(false) }
    var showOpenAiServiceTierSheet by remember(owner) { mutableStateOf(false) }
    val uncovered = active && chatWindow.isWindowFocused && activeMenu == null &&
        !showPermissions && !showThinkingSheet && !showOpenAiServiceTierSheet
    val visibleHaptics by rememberUpdatedState(haptics.takeIf { uncovered })
    val effortChoices = state.effortChoices
    val tierChoices = state.settingsModel?.serviceTiers.orEmpty()
    val ultraFastLabel = stringResource(R.string.openai_service_tier_ultrafast)
    val tierLabels = tierChoices.associate { it.id to if (it.id == "ultrafast") ultraFastLabel else it.name }
    val settingsEnabled = active && state.canEditSettings
    val thinkingControlEnabled = settingsEnabled && "effort" in state.capabilities.settings && effortChoices.isNotEmpty()
    val tierSupported = "serviceTier" in state.selectedAdapter.capabilities.settings
    val tierControlEnabled = settingsEnabled && tierSupported && "serviceTier" in state.capabilities.settings && state.settingsModel?.serviceTiers != null
    val thinkingEnabled = state.selectedEffort != null && state.selectedEffort != "none"
    val thinkingLevel = state.selectedEffort.orEmpty()
    val openAiServiceTierEnabled = state.selectedServiceTier != null
    val openAiServiceTier = state.selectedServiceTier.orEmpty()
    val serviceTierKnown = state.serviceTierKnown
    LaunchedEffect(tierSupported) {
        if (!tierSupported) showOpenAiServiceTierSheet = false
    }
    LaunchedEffect(state.canChooseModel) {
        if (!state.canChooseModel && activeMenu == "model") activeMenu = null
    }
    LaunchedEffect(active) {
        if (!active) {
            activeMenu = null
            showThinkingSheet = false
            showOpenAiServiceTierSheet = false
            // Release the snackbar anchor the moment the page stops being current. Waiting for
            // dispose would keep the composer-height padding through the whole exit transition,
            // because GuardedAnimatedContent keeps outgoing pages composed until it finishes.
            onSnackbarOffsetChanged(null)
        }
    }
    LaunchedEffect(owner, field) { snapshotFlow { field.text.toString() }.collect { vm.editDraft(owner, it) } }
    var clearedAttempt by remember(owner) {
        mutableStateOf(attempt?.takeIf { it.delivery == RemoteDelivery.DELIVERED }?.clientId)
    }
    var shownBusyAttempt by remember(owner) { mutableStateOf(clearedAttempt) }
    val acceptedPendingClear = attempt?.delivery == RemoteDelivery.DELIVERED && clearedAttempt != attempt.clientId
    val submitting = attempt?.delivery in setOf(RemoteDelivery.SUBMITTING, RemoteDelivery.ACCEPTED) || acceptedPendingClear
    LaunchedEffect(attempt, shownBusyAttempt) {
        if (attempt?.delivery == RemoteDelivery.DELIVERED && clearedAttempt != attempt.clientId && shownBusyAttempt == attempt.clientId) {
            clearedAttempt = attempt.clientId
            if (state.drafts[owner].isNullOrEmpty() && field.text.toString() == attempt.text) {
                field.edit { replace(0, length, "") }
            }
            expanded = false
            visibleHaptics?.confirm()
        }
    }
    // The outgoing LazyColumn can measure rows after a different session is selected.
    // Bind every read to this frame's source and session, independently of the shared draft.
    val observe = remember(vm, payloadOwner) { { id: String -> vm.observeMessage(payloadOwner, id) } }
    val loadToolImage: suspend (String, String) -> com.newoether.agora.model.ToolImageAttachment = remember(owner, payloadOwner, vm) {
        { id, revision -> vm.loadToolImage(payloadOwner, id, revision) }
    }
    val initialMessage = remember(vm, payloadOwner) { { id: String -> vm.cachedMessage(payloadOwner, id) } }
    val streaming = tail?.takeIf { it.isContextCompact() } ?: tail?.let { message ->
        key(payloadOwner, message.id) {
            // A suspended observer does not delete the body already shown during navigation.
            val flow = remember(observe, message.id) { observe(message.id).filterNotNull() }
            val payload by flow.collectAsState(initial = initialMessage(message.id))
            payload
        }
    }
    val messageState = rememberUpdatedState(messages)
    val ime = WindowInsets.ime.getBottom(density)
    val scroll = rememberChatScrollCoordinator(owner, ime)
    val navigation = remember(owner) { MessageNavigation() }
    val showRail by settings.messageNavigation.collectAsState()
    val historyOverscroll = rememberRemoteHistoryOverscroll(scroll.listState)
    val focusManager = LocalFocusManager.current
    val searchMessages: suspend (String, List<String>) -> List<com.newoether.agora.model.ChatMessage> =
        remember(owner, payloadOwner, state.hydrationRevision) { { _, ids -> vm.searchMessages(payloadOwner, ids) } }
    val searchAllMessages = remember(owner, payloadOwner, vm, state.hydrationEnabled) {
        { query: String -> vm.searchHistory(query) }
    }
    val interaction = rememberConversationInteractionState(owner, messageState, scroll.listState, searchMessages,
        searchAllMessages = searchAllMessages)
    BackHandler(active && interaction.searchActive) {
        interaction.dismissSearch()
        focusManager.clearFocus()
    }
    val animatedScrollRequest by vm.animatedScrollRequest.collectAsState()
    var barHeightPx by remember { mutableFloatStateOf(0f) }
    // Keep the retained page's row and measured inset until the page finishes exiting.
    val toolsOwner = state.sessionKey(session.parentId ?: session.id).takeIf {
        !state.isDraft && (state.verifiedSessionAccess || session.returnTo != null || session.agents != null)
    }
    var toolsHeight by remember(toolsOwner) { mutableFloatStateOf(0f) }
    var toolsInset by remember(toolsOwner) { mutableFloatStateOf(0f) }
    val messageInset = with(density) { toolsInset.toDp() }
    val barHeight = with(density) { barHeightPx.toDp() }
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
    val topBarHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 64.dp
    var initiallyPositioned by remember(owner) { mutableStateOf(state.isDraft) }
    val switching = !initiallyPositioned
    AnsweringHapticEffect(
        active = uncovered && !switching && !stopping && state.isAnsweringForHaptics(streaming),
        haptics = haptics,
    )
    val showBottomButton by rememberAbsoluteBottomButtonVisible(
        conversationId = owner,
        loadedMessagesConversationId = owner.takeIf { initiallyPositioned },
        isNewChatMode = newChatEntry && messages.isEmpty(),
        isSwitching = switching,
        shareSelectionActive = false,
        isNearAbsoluteBottom = scroll.isNearAbsoluteBottom,
        absoluteBottomScrollPhase = scroll.absoluteBottomScrollPhase,
        listState = scroll.listState,
        streamingTailController = scroll.streamingTailController,
        regenerationScrollActive = animatedScrollRequest?.conversationId == owner,
        imeBottomAnchorActive = scroll.imeBottomAnchorState.active,
    )
    scroll.BindLayoutObservation(owner, owner, ime, density)
    scroll.BindImeEffects(owner, messageState, density, barHeight, 0.dp, ime)
    scroll.BindRequestEffects(owner, false, generationVisible, false, switching, interaction.searchActive, false, null, animatedScrollRequest,
        messageState, density, motion, barHeight, 0.dp, onAnimatedScrollFinished = vm::completeAnimatedScroll)
    val renderMessages = rememberScrollIsolatedMessages(owner, messageState, scroll.listState,
        bypassScrollIsolation = scroll.absoluteBottomScrollPhase.isActive || scroll.streamingTailController.isAutoFollowing)
    var initialLeadingSpace by remember(owner) { mutableStateOf<Int?>(null) }
    val leadingSpace = initialLeadingSpace ?: messageListPageLeadingSpacing(renderMessages.value.firstOrNull())
    SideEffect { if (initialLeadingSpace == null && renderMessages.value.isNotEmpty()) initialLeadingSpace = leadingSpace }
    val follow = streamingTailAvailability(
        generationActive = generationVisible,
        blocked = switching || interaction.searchActive || !motion.allowProgrammaticScrollMotion,
        programmaticHandoff = scroll.imeBottomAnchorState.active ||
            scroll.absoluteBottomScrollPhase.isActive || animatedScrollRequest?.conversationId == owner,
    )
    val historyStartId = messages.firstOrNull()?.id
    val atHistoryBoundary by remember(scroll.listState, historyStartId) {
        derivedStateOf {
            historyStartId != null && !scroll.listState.canScrollBackward &&
                scroll.listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 0 }?.key == historyStartId
        }
    }
    val currentHistoryBoundary = rememberUpdatedState(atHistoryBoundary)
    LaunchedEffect(owner, state.hydrationEnabled) {
        if (state.hydrationEnabled && !initiallyPositioned) {
            // Measure the actual collapsed rows under the switching cover. Only when
            // both ends fit, admit one bounded batch before revealing the conversation.
            var settled = scroll.settleOpenedConversation(messageState)
            if (settled && currentHistoryBoundary.value &&
                !scroll.listState.canScrollForward && vm.state.value.historyCursor != null) {
                vm.fillOpeningHistory(owner)
                settled = scroll.settleOpenedConversation(messageState)
            }
            initiallyPositioned = true
            val latest = vm.state.value
            if (settled && latest.owner == owner && latest.hydrationEnabled && !latest.error) {
                visibleHaptics?.confirm()
            }
        }
    }
    var edgeDrag by remember(owner) { mutableStateOf(false) }
    // The list survives a parent/child switch, but the drag flag belongs to one conversation.
    LaunchedEffect(owner, scroll.listState) {
        scroll.listState.interactionSource.interactions.collect { action ->
            if (action is androidx.compose.foundation.interaction.DragInteraction.Start) edgeDrag = true
        }
    }
    LaunchedEffect(owner, active, switching, interaction.searchActive, state.error) {
        if (!active || switching || interaction.searchActive || state.error) return@LaunchedEffect
        // Topology passes through scroll isolation before the list measures it. An old
        // layout is not the boundary of the newly admitted page, even while still at index 0.
        snapshotFlow { currentHistoryBoundary.value to edgeDrag }.collect { (atTop, moving) ->
            if (atTop && moving) {
                edgeDrag = false
                vm.loadMore()
            }
        }
    }
    val historyProgress = remember(owner) { androidx.compose.animation.core.MutableTransitionState(false) }
    SideEffect {
        historyProgress.targetState = active && !switching && !interaction.searchActive &&
            state.loadingMore && atHistoryBoundary
    }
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
            ChatTopBar(
                isNewChatMode = false, conversations = emptyList(),
                currentConversationId = session.id, currentConversationTitle = session.displayTitle(stringResource(R.string.new_chat)),
                totalTokens = state.runtime?.contextTokens ?: 0,
                contextTokenBudget = state.runtime?.contextWindow ?: 0,
                contextAvailable = state.runtime?.contextTokens != null && state.runtime?.contextWindow != null,
                subtitle = stringResource(remoteConnectionStatusLabel(connectionStatus)),
                subtitleLeading = { RemoteStatusDot(connectionStatus) },
                searchActive = interaction.searchActive, searchQuery = interaction.searchQuery,
                searchMatchIndex = interaction.searchMatchIndex, searchMatchCount = interaction.searchMatches.size,
                onSearchQueryChange = interaction::updateSearchQuery,
                onSearchPrevious = { if (interaction.previousSearchMatch()) haptics.selection() },
                onSearchNext = { if (interaction.nextSearchMatch()) haptics.selection() },
                onSearchDismiss = { interaction.dismissSearch(); focusManager.clearFocus() },
                onNavigateBack = onBack, onOpenDrawer = onBack, onSystemPromptClick = {}, onNewChat = vm::newSession,
                newChatEnabled = active && state.canCreate && !state.controlling,
                navigationEnabled = active && !switching && messages.isNotEmpty(),
                onNavigationClick = { navigation.indexOpen = true },
                moreMenuContent = { dismiss ->
                    AgoraDropdownMenuItem(
                        text = { Text(stringResource(R.string.conversation_search)) },
                        leadingIcon = { Icon(Icons.Rounded.Search, null) },
                        enabled = active && !switching,
                        onClick = { dismiss(); interaction.activateSearch() },
                    )
                },
            )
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
                        var lastFrame by remember { mutableStateOf<RemoteHistoryFrame?>(null) }
                        val frame = if (state.isDraft) {
                            lastFrame ?: return@AnimatedContent
                        } else {
                            val current = RemoteHistoryFrame(
                                owner, renderMessages.value, messages, scroll, navigation, interaction,
                                streaming, generationVisible, switching, leadingSpace, messageInset,
                                observe, initialMessage, loadToolImage,
                            )
                            SideEffect { lastFrame = current }
                            current
                        }
                        val search = frame.interaction
                        val historyModifier = if (state.isDraft) exitingContent else Modifier
                        CompositionLocalProvider(com.newoether.agora.ui.chat.message.LocalToolImageLoader provides frame.loadToolImage,
                            LocalRemotePlayback provides playback,
                            com.newoether.agora.ui.chat.message.LocalRemoteFileLoader provides { file, dir, progress ->
                                vm.files.load(payloadOwner, file, dir, progress)
                            },
                            com.newoether.agora.ui.chat.message.LocalToolDetailLoader provides { vm.loadToolDetail(payloadOwner, it) }) {
                            MessageList(messages = StableMessageList(frame.rows), allMessages = StableMessageList(frame.messages),
                                authoritativeMessages = StableMessageList(frame.messages), conversationId = frame.owner,
                                state = frame.scroll.listState, overscrollEffect = historyOverscroll, onMediaClick = onMediaClick,
                                messageActionsEnabled = actions != null && frame.owner == owner, readOnlyActions = true,
                                externalActions = actions?.takeIf { frame.owner == owner }, parseInlineDollarMath = inlineMath,
                                autoWrapCodeBlocks = autoWrapCodeBlocks,
                                isLoading = frame.loading, isSwitching = frame.switching, streamingMessage = frame.streaming,
                                isCompacting = frame.streaming?.isContextCompact() == true,
                                searchQuery = if (search.searchActive) search.searchQuery else "",
                                activeSearchMatch = search.searchMatches.getOrNull(search.searchMatchIndex),
                                searchScrollRequestKey = search.searchScrollRequestKey,
                                onSearchMatchDistance = search::recordSearchMatchDistance,
                                onSearchTurnsChanged = search::recordSearchTurns,
                                navigation = frame.navigation,
                                streamingAutoFollowEnabled = !state.isDraft && follow.enabled && stickToBottom && !navigation.seeking,
                                streamingAutoFollowPaused = follow.paused,
                                streamingTailWithinAttachThreshold = frame.scroll.isWithinAbsoluteBottomAttachThreshold,
                                streamingTailController = frame.scroll.streamingTailController,
                                toolCallDisplayMode = toolCallDisplayMode, thinkingSegmentDisplayMode = thinkingSegmentDisplayMode,
                                autoExpandActiveGroup = autoExpandActiveGroup,
                                modifier = historyModifier.fillMaxSize().gradientBlur(blurAtTopDp = if (blur) 8f else 0f,
                                    blurAtBottomDp = 0f, fadeHeightDp = 40f, bottomOverlayHeight = barHeight + with(density) { spacer.outerHeightPx.toDp() } + 12.dp),
                                bottomBarHeight = barHeight + frame.messageInset, viewportHeight = frame.scroll.viewportHeightPx,
                                messageHeights = frame.scroll.messageHeights, observeMessage = frame.observe, initialMessage = frame.initialMessage,
                                programmaticScrollActive = frame.navigation.seeking || animatedScrollRequest?.conversationId == frame.owner,
                                onMessageHydrated = frame.scroll::recordMessageHydrated,
                                lifecycleAppearanceRegistry = frame.scroll.messageLifecycleAppearanceRegistry,
                                lifecycleEntranceTargetMessageId = animatedScrollRequest?.takeIf { it.conversationId == frame.owner }?.targetMessageId,
                                leadingContentLayer = {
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
                                },
                                contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 140.dp + frame.leadingSpace.dp, bottom = barHeight + frame.messageInset + 8.dp))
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
                MessageNavigator(
                    navigation, scroll, showRail, !active || switching || interaction.searchActive,
                    barHeight + with(density) { toolsHeight.toDp() }, observe,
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
                    barHeight + with(density) { toolsHeight.toDp() },
                ) {
                    scroll.requestAbsoluteBottomScroll()
                }

                key(owner) {
                    ChatSwitchingOverlay(
                        isSwitching = (switching && !state.error && !newChatEntry) ||
                            (messages.isEmpty() && state.loading),
                        isTransitioningToNewChat = false,
                        topBarHeight = topBarHeight,
                        bottomBarHeight = barHeight,
                        animateInitialAppearance = true,
                    )
                }
            }
        }
        MarkdownAudioOverlayHost(hidden = expanded, remotePlayer = playback.audio)
        val voiceCanSend = active && !stopping && !state.controlling && !state.controlPending &&
            (!state.settingsPending || state.canQueueBehindSettings) && !submitting && state.canSend
        val voice = rememberComposerVoice(owner, active && !submitting, field, attachments, voiceCanSend) {
            vm.editDraft(owner, field.text.toString())
            if (vm.state.value.owner == owner) vm.send()
        }
        if (toolsOwner != null) {
            val capsuleDisplayMode by settings.subagentCapsuleDisplayMode.collectAsState()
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
            RemoteImagePaste(
                owner, vm, active && state.capabilities.uploads && !submitting &&
                    attempt?.delivery != RemoteDelivery.UNKNOWN,
            ) { pasteModifier ->
                ChatComposerLayout(field, focus, scroll::setComposerInputFocused, expanded, spacer.isRunning,
                    onExpand = { expanded = true }, onCollapse = { expanded = false },
                    inputModifier = pasteModifier,
                    statusContent = {
                        ComposerStatusColumn(state.queued, { it.id }) { QueuedMessageRow(text = it.text) }
                    },
                    attachmentContent = {
                        if (attachments.isNotEmpty()) AttachmentPreviewRow(
                            attachments = attachments, editable = active && !submitting,
                            onRemove = { vm.removeAttachment(owner, it) }, onRetry = { vm.retryAttachment(owner, it) },
                            onAllMediaClick = onMediaClick, onFileContentClick = null, onPdfPagesClick = null,
                        )
                    },
                    controls = {
                        ComposerVoiceControls(voice = voice, controls = {
                        ComposerControlGroup(voice = voice) {
                            // Keep native model text visible even when switching is unavailable.
                            RemoteAttachmentPicker(owner, active, state.capabilities.uploads && !submitting, vm)
                            val modelChoice = active && state.canChooseModel && state.selectedModel != null &&
                                state.models.isNotEmpty() && !state.modelsLoading && !state.loading &&
                                !submitting && !stopping && !state.controlling
                            val resolvingModel = state.loading || state.modelsLoading ||
                                (!state.isDraft && state.canRead && !state.hydrationEnabled && !state.error && state.runtime == null)
                            ComposerModelSelector(
                                displayText = (state.models.takeIf { state.capabilities.models }
                                    ?.firstOrNull { it.id == state.selectedModel }?.displayName(state.selectedAdapter.family)
                                    ?: state.selectedModel?.let(::inferModelAlias)) ?: stringResource(
                                        if (resolvingModel) R.string.loading_label
                                        else R.string.remote_model_unavailable),
                                isModelValid = state.selectedModel != null, expanded = activeMenu == "model" && modelChoice,
                                enabled = modelChoice,
                                onClick = {
                                    val now = System.currentTimeMillis()
                                    if (activeMenu == "model") activeMenu = null
                                    else if (now - lastModelDismissTime > 200) {
                                        activeMenu = "model"
                                        if (state.capabilities.models) vm.refreshModels()
                                    }
                                },
                                onDismissRequest = {
                                    if (activeMenu == "model") {
                                        activeMenu = null
                                        lastModelDismissTime = System.currentTimeMillis()
                                    }
                                },
                                menuContent = {
                                    val sortedModels = remember(state.models, state.capabilities.models, state.selectedAdapter.family) {
                                        if (state.capabilities.models) state.models.menuOrder(state.selectedAdapter.family) else emptyList()
                                    }
                                    if (!state.capabilities.models) AgoraDropdownMenuItem(
                                        text = { Text(stringResource(R.string.remote_model_unavailable)) },
                                        leadingIcon = { Icon(Icons.Rounded.Block, null) },
                                        enabled = false,
                                        onClick = {},
                                    ) else if (sortedModels.isEmpty()) AgoraDropdownMenuItem(
                                        text = { Text(stringResource(if (state.modelsLoading) R.string.loading_label else R.string.retry)) },
                                        leadingIcon = { Icon(if (state.modelsLoading) Icons.Rounded.HourglassEmpty else Icons.Rounded.Refresh, null) },
                                        enabled = !state.modelsLoading,
                                        onClick = vm::refreshModels,
                                    )
                                    sortedModels.forEach { model ->
                                        ComposerModelMenuItem(
                                            displayText = model.displayName(state.selectedAdapter.family),
                                            selected = model.id == state.selectedModel,
                                            enabled = modelChoice,
                                            onClick = {
                                                haptics.selection()
                                                vm.setModel(model.id)
                                                activeMenu = null
                                                lastModelDismissTime = 0L
                                            },
                                        )
                                    }
                                },
                            )
                            ComposerContextIndicator(
                                estimatedTokens = state.runtime?.contextTokens, tokenBudget = state.runtime?.contextWindow,
                                showBreakdown = false,
                                expanded = activeMenu == "context",
                                onClick = {
                                    val now = System.currentTimeMillis()
                                    if (activeMenu == "context") activeMenu = null
                                    else if (now - lastContextDismissTime > 200) activeMenu = "context"
                                },
                                onDismissRequest = {
                                    if (activeMenu == "context") {
                                        activeMenu = null
                                        lastContextDismissTime = System.currentTimeMillis()
                                    }
                                },
                            )
                            ExposedDropdownMenuBox(
                                expanded = activeMenu == "tools",
                                onExpandedChange = { }
                            ) {
                                IconButton(
                                    onClick = {
                                        val now = System.currentTimeMillis()
                                        if (activeMenu == "tools") {
                                            activeMenu = null
                                        } else if (now - lastToolsDismissTime > 200) {
                                            activeMenu = "tools"
                                        }
                                    },
                                    enabled = active,
                                    modifier = Modifier.size(32.dp).menuAnchor(type = ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = active)
                                ) {
                                    Icon(Icons.Rounded.MoreVert, stringResource(R.string.tools), modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }

                                AgoraExposedDropdownMenu(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                    expanded = activeMenu == "tools",
                                    onDismissRequest = {
                                        if (activeMenu == "tools") {
                                            activeMenu = null
                                            lastToolsDismissTime = System.currentTimeMillis()
                                        }
                                    },
                                    matchAnchorWidth = false,
                                ) {
                                    AgoraDropdownMenuItem(
                                        text = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(androidx.compose.ui.res.painterResource(id = com.newoether.agora.R.drawable.neurology_24), null, modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
                                                Spacer(modifier = Modifier.width(12.dp))
                                                Column {
                                                    Text(stringResource(R.string.thinking))
                                                    Text(
                                                        text = if (state.selectedEffort == null) "" else thinkingControlShortLabel(
                                                            thinkingEnabled,
                                                            thinkingLevel,
                                                            normalizeLevel = false,
                                                        ),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        },
                                        onClick = { activeMenu = null; showThinkingSheet = true },
                                        enabled = thinkingControlEnabled,
                                    )
                                    if (tierSupported) AgoraDropdownMenuItem(
                                        text = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(
                                                    Icons.Rounded.Speed,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp),
                                                )
                                                Spacer(modifier = Modifier.width(12.dp))
                                                Column {
                                                    Text(stringResource(R.string.openai_service_tier_title))
                                                    Text(
                                                        text = if (!serviceTierKnown) "" else openAiServiceTierShortLabel(
                                                            openAiServiceTierEnabled,
                                                            openAiServiceTier,
                                                            nativeLabel = tierLabels[openAiServiceTier]
                                                                ?: openAiServiceTier,
                                                        ),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                            }
                                        },
                                        enabled = tierControlEnabled,
                                        onClick = { activeMenu = null; showOpenAiServiceTierSheet = true },
                                    )
                                    if (state.controls.compact) {
                                        AgoraDropdownMenuItem(
                                            text = {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Icon(Icons.Rounded.Compress, null, Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
                                                    Spacer(Modifier.width(12.dp))
                                                    Text(stringResource(R.string.context_compact))
                                                }
                                            },
                                            enabled = state.canCompact && !state.controlling,
                                            onClick = { activeMenu = null; vm.desktopControl(null) },
                                        )
                                    }
                                    if (state.controls.permission) {
                                        AgoraDropdownMenuItem(
                                            text = {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Icon(Icons.Rounded.Shield, null, Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
                                                    Spacer(Modifier.width(12.dp))
                                                    Column {
                                                        Text(stringResource(R.string.remote_permission))
                                                        selectedPermission?.let {
                                                            Text(
                                                                permissionLabel(it, state.runtime?.pendingPermission != null),
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = if (active && state.canEditPermission)
                                                                    MaterialTheme.colorScheme.onSurfaceVariant else LocalContentColor.current,
                                                            )
                                                        }
                                                    }
                                                }
                                            },
                                            enabled = active && state.canEditPermission,
                                            onClick = { activeMenu = null; showPermissions = true },
                                        )
                                    }
                                }
                            }
                        }
                        }) {
                        val showStop = running && !stopping && field.text.isBlank() && attachments.isEmpty()
                        if (voice?.active == true) ComposerSendButton(
                            isActionable = voice.phase == ComposerVoicePhase.RECORDING && voiceCanSend,
                            isBusy = voice.sendPending || submitting,
                        ) {
                            voice.finishAndSend()
                        } else
                        ComposerSendButton(isActionable = active && !stopping && !state.controlling && !state.controlPending && (showStop || !state.settingsPending || state.canQueueBehindSettings) && !submitting &&
                            (if (showStop) state.canStop else state.canSend && (field.text.isNotBlank() || attachments.isNotEmpty())),
                            isBusy = submitting || stopping, showStop = showStop,
                            onBusyShown = { shownBusyAttempt = attempt?.clientId }) {
                            if (showStop) {
                                haptics.interrupt()
                                vm.stop()
                            } else { vm.editDraft(owner, field.text.toString()); vm.send() }
                        }
                        }
                    })
            }
        }
    }
    if (showThinkingSheet) {
        com.newoether.agora.ui.motion.MotionAwareModalBottomSheet(
            onDismissRequest = { showThinkingSheet = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            com.newoether.agora.ui.components.DialogWindowEdgeToEdge()
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 16.dp)) {
                RemoteThinkingControl(state, thinkingControlEnabled) {
                    haptics.selection()
                    vm.setThinkingLevel(it)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
    if (showOpenAiServiceTierSheet) {
        com.newoether.agora.ui.motion.MotionAwareModalBottomSheet(
            onDismissRequest = { showOpenAiServiceTierSheet = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            com.newoether.agora.ui.components.DialogWindowEdgeToEdge()
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 16.dp)) {
                RemoteServiceTierControl(state, tierControlEnabled, tierLabels) {
                    haptics.selection()
                    vm.setServiceTier(it)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
