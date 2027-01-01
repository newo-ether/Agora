package com.newoether.agora.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageGenerationBoundaryResolver
import com.newoether.agora.model.RunMessagePresentation
import com.newoether.agora.model.RunUiProjection
import com.newoether.agora.model.presentActions
import com.newoether.agora.ui.chat.message.GroupedSegmentAutoExpansionController
import com.newoether.agora.ui.chat.message.MessageDisclosures
import com.newoether.agora.ui.chat.message.MessageHighlights
import com.newoether.agora.ui.chat.message.MessageItem
import com.newoether.agora.ui.chat.message.MessageRowLayout
import com.newoether.agora.ui.chat.message.MessageRowSelection
import com.newoether.agora.ui.chat.message.MessageRowStatus
import com.newoether.agora.ui.chat.message.MessageSegmentDetailHost
import com.newoether.agora.ui.chat.message.REGENERATION_ABORT_RESTORE_DURATION_MS
import com.newoether.agora.ui.chat.message.REGENERATION_EXIT_DURATION_MS
import com.newoether.agora.ui.chat.message.SegmentAppearanceRegistry
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MessageList(
    timeline: MessageTimeline,
    viewport: MessageViewport,
    run: MessageRun = MessageRun(),
    commands: MessageCommands = MessageCommands.Local(),
    style: MessageStyle = MessageStyle(),
    interaction: ConversationInteractionProjection? = null,
    media: MessageMedia = MessageMedia(),
    modifier: Modifier = Modifier,
    overscrollEffect: OverscrollEffect? = rememberOverscrollEffect(),
    thoughtExpandedStates: SnapshotStateMap<String, Boolean> = remember { mutableStateMapOf() },
    leadingContentLayer: (@Composable androidx.compose.foundation.layout.BoxScope.() -> Unit)? = null,
) {
    val conversationId = timeline.conversationId
    val state = viewport.scroll.listState
    val branch = rememberMessageBranch(timeline, run)
    val turns = branch.turns
    val navigation = viewport.navigation
    SideEffect { navigation?.turns = turns }
    val streamingTailController = viewport.scroll.streamingTailController
    val mutationScope = rememberCoroutineScope()
    val editor = remember(conversationId) { MessageEditor(mutationScope) }
    DisposableEffect(editor, run.sendEdits) {
        val release = conversationId?.let { run.sendEdits?.bind(it, editor::captureCancel) }
        onDispose { release?.invoke() }
    }
    val registry = remember { SegmentAppearanceRegistry() }
    val autoExpansion = remember(conversationId) { GroupedSegmentAutoExpansionController() }
    var listRootY by remember(state) { mutableFloatStateOf(0f) }
    val streamingTailFollowModeState = remember(state, conversationId) {
        mutableStateOf(StreamingTailFollowMode.INACTIVE)
    }
    val userDragInProgressState = remember(state, conversationId) {
        mutableStateOf(false)
    }
    val programmaticScroll = navigation?.seeking == true || viewport.request != null
    val anchors = MessageAnchors(
        viewport, branch, mutationScope, remember(state) { MessageListMutationAnchorLock() },
        remember(state) { mutableMapOf() }, run.isSwitching, programmaticScroll,
        userDragInProgressState, streamingTailFollowModeState,
    )
    LaunchedEffect(programmaticScroll) {
        if (programmaticScroll) anchors.cancel()
    }
    fun setStreamingTailFollowMode(nextMode: StreamingTailFollowMode) {
        streamingTailFollowModeState.value = nextMode
        val attached =
            nextMode == StreamingTailFollowMode.ATTACHED ||
                nextMode == StreamingTailFollowMode.SETTLING
        streamingTailController.isAttached = attached
        if (!attached) streamingTailController.isAutoFollowing = false
    }
    MessageListTailInteractionEffects(
        state = state,
        conversationId = conversationId,
        isSwitching = run.isSwitching,
        streamingTailFollowModeState = streamingTailFollowModeState,
        userDragInProgressState = userDragInProgressState,
        streamingTailController = streamingTailController,
        cancelMutationAnchoring = anchors::cancel,
        setStreamingTailFollowMode = ::setStreamingTailFollowMode,
    )

    MessageListEditScrollEffect(
        conversationId = conversationId,
        editingMessageIdState = editor.editingIdState,
        turns = turns,
        allowProgrammaticScrollMotion = LocalAgoraMotionPolicy.current.allowProgrammaticScrollMotion,
        state = state,
        messageHeights = viewport.scroll.messageHeights,
        cancelMutationAnchoring = anchors::cancel,
    )
    MessageListTailFollowEffects(
        state = state,
        conversationId = conversationId,
        isLoading = run.isLoading,
        streamingAutoFollowEnabled = viewport.follow.enabled && viewport.stickToBottom,
        streamingAutoFollowPaused = viewport.follow.paused,
        lastUserMessageId = branch.lastUserMessageId,
        streamingTailWithinAttachThreshold = viewport.scroll.isWithinAbsoluteBottomAttachThreshold,
        streamingTailFollowModeState = streamingTailFollowModeState,
        userDragInProgressState = userDragInProgressState,
        streamingTailController = streamingTailController,
        cancelMutationAnchoring = anchors::cancel,
        setStreamingTailFollowMode = ::setStreamingTailFollowMode,
    )

    val tailHolderKey = messageListTailHolderKey(turns)
    val highlights = rememberMessageHighlights(
        conversationId, commands, viewport, interaction, turns, { listRootY }, anchors::cancel,
    )
    MessageSegmentDetailHost(
        conversationId = conversationId,
        authoritativeMessages = timeline.authoritativeMessages.list,
        streamingMessage = run.streamingMessage,
        observeMessage = timeline.observeMessage,
        parseInlineDollarMath = style.parseInlineDollarMath,
        autoWrapCodeBlocks = style.autoWrapCodeBlocks,
        onMediaClick = media.open,
        modifier = modifier,
    ) { requestSegmentDetail ->
        val disclosures = MessageDisclosures(registry, autoExpansion, thoughtExpandedStates, requestSegmentDetail)
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coordinates ->
                    listRootY = coordinates.positionInRoot().y
                },
            contentPadding = viewport.contentPadding,
            reverseLayout = false,
            state = state,
            overscrollEffect = overscrollEffect
        ) {
            items(
                turns,
                key = { turn -> branch.visualKey(turn.key) },
                contentType = { turn -> turn.lazyContentType() },
            ) { turn ->
                // Reserve empty space below short turns without changing the constraints
                // of a long Markdown column on every composer height update.
                val tailSpace = if (turn.key == tailHolderKey) Modifier.layout { measurable, constraints ->
                    val content = measurable.measure(constraints)
                    val height = calculateTailLayoutHeightPx(viewport.tailMinHeightPx(turns, this), content.height)
                    layout(content.width, height.coerceAtMost(constraints.maxHeight)) { content.place(0, 0) }
                } else Modifier
                Box(modifier = Modifier) {
                    Column(modifier = Modifier.fillMaxWidth().then(tailSpace)) {
                        turn.messages.forEach { message ->
                            key(branch.visualKey(message.id)) {
                                MessageListRow(
                                    message, timeline, run, branch, anchors, commands, editor,
                                    style, interaction, media, disclosures, highlights,
                                )
                            }
                        }
                    }
                    if (turn.key == turns.firstOrNull()?.key) leadingContentLayer?.invoke(this)
                }
            }
            // A stable physical-end target, deliberately separate from the streaming-tail
            // indicator. Reaching this item and exhausting canScrollForward means the actual
            // LazyColumn maximum extent has been reached.
            item(key = AbsoluteBottomSentinelKey) {
                Spacer(Modifier.fillMaxWidth().height(1.dp))
            }
        }
    }
}

@Composable
private fun rememberMessageHighlights(
    conversationId: String?,
    commands: MessageCommands,
    viewport: MessageViewport,
    interaction: ConversationInteractionProjection?,
    turns: List<MessageListTurn>,
    listRootY: () -> Float,
    cancelMutationAnchoring: () -> Unit,
): MessageHighlights {
    val motionPolicy = LocalAgoraMotionPolicy.current
    val density = LocalDensity.current
    val state = viewport.scroll.listState
    val messageHeights = viewport.scroll.messageHeights
    val latestSearchTurns by rememberUpdatedState(turns)
    val searchQuery = interaction?.takeIf { it.searchActive }?.searchQuery.orEmpty()
    val activeSearchMatch = interaction?.run { searchMatches.getOrNull(searchMatchIndex) }
    val searchScrollRequestKey: Any? = when (commands) {
        is MessageCommands.Remote -> interaction?.searchScrollRequestKey
        is MessageCommands.Local -> activeSearchMatch?.key
    }
    val searchMatchCentersInTurn = remember(state, activeSearchMatch?.key) {
        mutableStateMapOf<String, Float>()
    }
    LaunchedEffect(conversationId, turns, searchQuery) { interaction?.recordSearchTurns(turns) }
    // One progressive actor owns the complete search movement. Far-away turns are approached in
    // bounded per-frame steps; once composed, the same actor retargets against exact glyph
    // geometry. There is no animateScrollToItem teleport and no second correction animation.
    LaunchedEffect(conversationId, searchScrollRequestKey, motionPolicy.allowProgrammaticScrollMotion) {
        if (searchScrollRequestKey == null) return@LaunchedEffect
        val match = activeSearchMatch ?: return@LaunchedEffect
        val turnIndex = messageListTurnIndex(turns, match.messageId)
        if (turnIndex < 0) return@LaunchedEffect
        cancelMutationAnchoring()
        val targetCenterY = viewport.centerY(density)
        val fallbackHeightPx = with(density) { 160.dp.toPx() }
        val estimatedTurnHeights = FloatArray(turns.size) { index ->
            estimateMessageListTurnHeightPx(
                turn = turns[index],
                messageHeights = messageHeights,
                fallbackHeightPx = fallbackHeightPx,
            )
        }
        val heightPrefix = FloatArray(turns.size + 1)
        for (index in estimatedTurnHeights.indices) {
            heightPrefix[index + 1] = heightPrefix[index] + estimatedTurnHeights[index]
        }
        val estimatedAnchorInTurn = estimateSearchMatchCenterInTurnPx(
            turn = turns[turnIndex],
            match = match,
            messageHeights = messageHeights,
            fallbackHeightPx = fallbackHeightPx,
        )
        if (!motionPolicy.allowProgrammaticScrollMotion) {
            state.scrollToItem(
                index = turnIndex,
                scrollOffset = searchMatchScrollOffsetPx(
                    matchCenterInTurnPx = estimatedAnchorInTurn,
                    viewportCenterInListPx = targetCenterY,
                ),
            )
            val exactCenterInTurn = snapshotFlow {
                searchMatchCentersInTurn[match.key]
            }
                .first { it != null }!!
            state.scrollToItem(
                index = messageListTurnIndex(latestSearchTurns, match.messageId).coerceAtLeast(0),
                scrollOffset = searchMatchScrollOffsetPx(
                    matchCenterInTurnPx = exactCenterInTurn,
                    viewportCenterInListPx = targetCenterY,
                ),
            )
            return@LaunchedEffect
        }

        state.smoothSeekToItem(
            targetIndex = { messageListTurnIndex(latestSearchTurns, match.messageId) },
            targetErrorPx = { visibleTarget ->
                searchMatchScrollErrorPx(
                    turnOffsetInListPx = visibleTarget.offset.toFloat(),
                    matchCenterInTurnPx =
                        searchMatchCentersInTurn[match.key] ?: estimatedAnchorInTurn,
                    viewportCenterInListPx = targetCenterY,
                )
            },
            estimatedErrorPx = {
                // The old prefix cannot describe a newly prepended page. The same seek
                // actor can approach the current target using its bounded viewport step.
                if (latestSearchTurns !== turns) return@smoothSeekToItem null
                val firstVisible = state.layoutInfo.visibleItemsInfo
                    .minByOrNull { item -> item.index }
                    ?: return@smoothSeekToItem null
                val firstIndex = firstVisible.index.coerceIn(0, turns.size)
                val distanceFromFirstToTarget =
                    heightPrefix[turnIndex] - heightPrefix[firstIndex]
                firstVisible.offset +
                    distanceFromFirstToTarget +
                    estimatedAnchorInTurn -
                    targetCenterY
            },
            exactTargetReady = {
                searchMatchCentersInTurn.containsKey(match.key)
            },
            minimumStepPx = with(density) { 2.dp.toPx() },
        )
    }
    return MessageHighlights(searchQuery, activeSearchMatch) { messageId, key, measurementEpoch, centerY ->
        val activeKey = activeSearchMatch?.key
        if (!acceptsSearchMatchMeasurement(activeKey, key, measurementEpoch)) {
            return@MessageHighlights
        }
        val turnIndex = messageListTurnIndex(turns, messageId)
        val visibleTurn = state.layoutInfo.visibleItemsInfo
            .firstOrNull { it.index == turnIndex }
        if (activeKey != null && visibleTurn != null) {
            searchMatchCentersInTurn[key] = searchMatchCenterInTurnPx(
                glyphCenterInRootPx = centerY,
                listRootInRootPx = listRootY(),
                turnOffsetInListPx = visibleTurn.offset.toFloat(),
            )
        }
        interaction?.recordSearchMatchDistance(key, kotlin.math.abs(centerY - listRootY() - viewport.centerY(density)))
    }
}

private class MessageBranch(
    val turns: List<MessageListTurn>,
    val pageSpacing: Map<String, Int>,
    val lastUserMessageId: String?,
    val cache: HydratedMessagePayloadLru,
    val visualKey: (String) -> String,
    private val exitIds: Set<String>,
    private val activeIds: Set<String>,
    private val projected: Map<String, RunMessagePresentation>,
    private val retained: Map<String, RunMessagePresentation>,
    private val exitAlpha: () -> Float,
) {
    fun exiting(id: String) = id in exitIds
    fun retainedExit(id: String) = exiting(id) && id !in activeIds
    fun fade(id: String) = if (exiting(id)) Modifier.graphicsLayer { alpha = exitAlpha() } else Modifier

    // Preserve the outgoing action row until the fade hands off to the new branch.
    fun presentation(id: String) = projected[id] ?: retained[id]
}

@Composable
private fun rememberMessageBranch(timeline: MessageTimeline, run: MessageRun): MessageBranch {
    val conversationId = timeline.conversationId
    val messages = timeline.messages
    val allMessages = timeline.allMessages
    val regenerationTransition = run.regenerationTransition
    val hydratedPayloads = remember(conversationId) { HydratedMessagePayloadLru() }
    val editVisualKeyAliases = remember(conversationId) {
        mutableStateMapOf<String, String>()
    }
    var branchReplacementExitIds by remember(conversationId) {
        mutableStateOf<Set<String>>(emptySet())
    }
    var retainedBranchReplacementExitMessages by remember(conversationId) {
        mutableStateOf<List<ChatMessage>>(emptyList())
    }
    var retainedBranchReplacementPresentations by remember(conversationId) {
        mutableStateOf<Map<String, RunMessagePresentation>>(emptyMap())
    }
    val branchReplacementExitAlpha = remember(conversationId) { Animatable(1f) }
    val latestBranchReplacementFadeFinished by rememberUpdatedState(run.onRegenerationFadeOutFinished)
    val visibleProjectionKey = remember(messages) {
        messages.list.map(ChatMessage::toRunProjectionKey)
    }
    val allProjectionKey = remember(allMessages) {
        allMessages.list.map(ChatMessage::toRunProjectionKey)
    }

    val activeMessageIds = remember(messages) { messages.list.mapTo(hashSetOf()) { message -> message.id } }
    val presentationMessages = remember(messages, retainedBranchReplacementExitMessages) {
        mergeBranchReplacementPresentationMessages(
            activeMessages = messages.list,
            retainedExitMessages = retainedBranchReplacementExitMessages,
        )
    }
    val turnCache = remember { MessageListTurnCache() }
    val turns = remember(presentationMessages) { turnCache.update(presentationMessages) }
    val pageSpacing = remember(presentationMessages) { messageListPageTrailingSpacing(presentationMessages) }
    val lastUserMessage =
        messages.list.lastOrNull(MessageGenerationBoundaryResolver::isRealUser)

    fun stableVisualKey(messageId: String): String = branchReplacementVisualKey(
        messageId = messageId,
        sourceUserMessageId = regenerationTransition?.sourceUserMessageId,
        targetUserMessageId = regenerationTransition?.targetUserMessageId,
        aliases = editVisualKeyAliases,
    )

    SideEffect {
        val sourceUserMessageId = regenerationTransition?.sourceUserMessageId
        val targetUserMessageId = regenerationTransition?.targetUserMessageId
        if (sourceUserMessageId != null && targetUserMessageId != null) {
            editVisualKeyAliases[targetUserMessageId] =
                editVisualKeyAliases[sourceUserMessageId] ?: sourceUserMessageId
        }
    }

    LaunchedEffect(regenerationTransition?.id) {
        val transition = regenerationTransition
        if (transition == null) {
            if (branchReplacementExitIds.any { exitId ->
                    messages.list.any { message -> message.id == exitId }
                }
            ) {
                branchReplacementExitAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = REGENERATION_ABORT_RESTORE_DURATION_MS,
                        easing = LinearEasing,
                    ),
                )
            } else {
                branchReplacementExitAlpha.snapTo(1f)
            }
            retainedBranchReplacementExitMessages = emptyList()
            retainedBranchReplacementPresentations = emptyMap()
            branchReplacementExitIds = emptySet()
            return@LaunchedEffect
        }

        retainedBranchReplacementExitMessages = branchReplacementExitMessages(
            messages = messages.list.map { message -> hydratedPayloads[message.id] ?: message },
            oldMessageId = transition.oldMessageId,
        )
        branchReplacementExitIds =
            retainedBranchReplacementExitMessages.mapTo(linkedSetOf()) { message -> message.id }
        retainedBranchReplacementPresentations =
            RunUiProjection.project(messages.list, allMessages.list)
                .filterKeys(branchReplacementExitIds::contains)
        if (retainedBranchReplacementExitMessages.isEmpty()) {
            branchReplacementExitAlpha.snapTo(1f)
            latestBranchReplacementFadeFinished(transition.id)
            return@LaunchedEffect
        }
        if (transition.stage != com.newoether.agora.viewmodel.BranchReplacementTransitionStage.ANIMATING) {
            branchReplacementExitAlpha.snapTo(0f)
            return@LaunchedEffect
        }
        branchReplacementExitAlpha.snapTo(1f)
        branchReplacementExitAlpha.animateTo(
            targetValue = 0f,
            animationSpec = tween(
                durationMillis = REGENERATION_EXIT_DURATION_MS,
                easing = LinearEasing,
            ),
        )
        latestBranchReplacementFadeFinished(transition.id)
    }

    // Text/status/tool deltas do not change branch/run structure. Cache this O(n) projection by its
    // structural fields; copy text is read from the live MessageItem below.
    val runPresentation = remember(visibleProjectionKey, allProjectionKey) {
        RunUiProjection.project(messages.list, allMessages.list)
    }
    return MessageBranch(
        turns, pageSpacing, lastUserMessage?.id, hydratedPayloads, ::stableVisualKey,
        branchReplacementExitIds, activeMessageIds, runPresentation, retainedBranchReplacementPresentations,
    ) { branchReplacementExitAlpha.value }
}

/** Preserve the measured anchor while a body is hydrating or a disclosure changes height. */
private class MessageAnchors(
    val viewport: MessageViewport,
    private val branch: MessageBranch,
    private val scope: CoroutineScope,
    private val lock: MessageListMutationAnchorLock,
    private val pending: MutableMap<String, Job>,
    private val switching: Boolean,
    private val programmaticScroll: Boolean,
    private val userDrag: State<Boolean>,
    private val followMode: State<StreamingTailFollowMode>,
) {
    private val state = viewport.scroll.listState

    private fun stable() = messageListLayoutMode(
        isSwitching = switching,
        isScrollInProgress = state.isScrollInProgress || programmaticScroll,
        isUserDragging = userDrag.value,
    ) == MessageListLayoutMode.STABLE

    private fun begin(key: String) {
        val anchor = lock.begin(
            key = key,
            candidate = state.captureMessageListViewportAnchor(branch.turns, branch.visualKey),
        )
        if (anchor != null) state.restoreMessageListViewportAnchor(branch.turns, anchor)
    }

    fun cancel() {
        pending.values.forEach { it.cancel() }
        pending.clear()
        lock.cancel()
    }

    fun heightChanged(id: String, height: Int) {
        val heights = viewport.scroll.messageHeights
        if (height <= 0 || heights[id] == height) return
        heights[id] = height
        if (stable() && followMode.value != StreamingTailFollowMode.ATTACHED) {
            lock.anchor?.let { state.restoreMessageListViewportAnchor(branch.turns, it) }
        }
    }

    fun start(key: String) {
        pending.remove(key)?.cancel()
        // Pre-arm the first remeasure, even if AnimatedVisibility reverses on a rapid tap.
        if (followMode.value != StreamingTailFollowMode.ATTACHED && stable()) begin(key)
    }

    fun settle(key: String) {
        pending.remove(key)?.cancel()
        pending[key] = scope.launch {
            // Keep the anchor through LazyColumn's final measurement. onSizeChanged already
            // held the anchor, so an extra scroll on this frame would visibly correct it.
            withFrameNanos { }
            withFrameNanos { }
            lock.finish(key)
            pending.remove(key)
        }
    }

    @Composable
    fun HydrationEffect(conversationId: String?, id: String, payload: MessageTimeline.Payload) {
        val key = "hydrate:$id"
        LaunchedEffect(id, payload.hydrated, payload.overlay) {
            viewport.scroll.recordMessageHydration(conversationId, id, !payload.pending)
            if (!payload.pending) {
                payload.hydrated?.let(branch.cache::put)
                if (lock.isActive(key)) {
                    withFrameNanos { }
                    withFrameNanos { }
                    lock.finish(key)?.let { state.restoreMessageListViewportAnchor(branch.turns, it) }
                }
            } else if (stable()) begin(key)
        }
        DisposableEffect(key) { onDispose { lock.finish(key) } }
    }
}

@Composable
private fun MessageListRow(
    stub: ChatMessage,
    timeline: MessageTimeline,
    run: MessageRun,
    branch: MessageBranch,
    anchors: MessageAnchors,
    commands: MessageCommands,
    editor: MessageEditor,
    style: MessageStyle,
    interaction: ConversationInteractionProjection?,
    media: MessageMedia,
    disclosures: MessageDisclosures,
    highlights: MessageHighlights,
) {
    val viewport = anchors.viewport
    val payload = timeline.payload(stub, run.streamingMessage, branch.cache)
    anchors.HydrationEffect(timeline.conversationId, stub.id, payload)
    val message = payload.message
    val id = message.id
    val retainedExit = branch.retainedExit(id)
    val streaming = run.streaming(message)
    val local = branch.presentation(id)
    val permissions = commands.permissions(id)
    val selectionMode = interaction?.shareSelectionActive == true
    val presentation = remember(message, local, permissions, selectionMode) {
        message.presentActions(local, permissions, selectionMode)
    }
    val registry = viewport.scroll.messageLifecycleAppearanceRegistry
    val animate = !retainedExit && id != run.regenerationTransition?.targetUserMessageId &&
        shouldAnimateMessageLifecycleEntrance(
            message = message,
            isKnown = registry.isKnown(id),
            isLoading = run.isLoading,
            isStreaming = streaming,
            lastUserMessageId = branch.lastUserMessageId,
            requestedTargetMessageId = viewport.request?.targetMessageId,
        )
    // Mark the actual lazy composition, never the whole projection before first display.
    SideEffect { registry.markKnown(id) }
    val density = LocalDensity.current
    val reserved = viewport.scroll.messageHeights[id]
        ?.takeIf { payload.pending && it > 0 }
        ?.let { with(density) { Modifier.heightIn(min = it.toDp()) } } ?: Modifier
    val haptics = LocalAgoraHaptics.current
    MessageItem(
        message = message,
        actions = MessageRowActions(message, presentation, commands, permissions) { timeline.allMessages.list },
        editor = editor,
        status = MessageRowStatus(
            conversationId = timeline.conversationId,
            streaming = streaming,
            loading = run.isLoading,
            stopping = run.isStopping,
            exiting = branch.exiting(id),
            retainedExit = retainedExit,
            contextAlpha = style.contextAlpha(id, streaming, retainedExit),
            compactActionsEnabled = run.compactActionsEnabled,
            compactPreview = run.preview(message),
        ),
        layout = MessageRowLayout(
            outerPadding = branch.pageSpacing[stub.id]?.let { PaddingValues(bottom = it.dp) } ?: PaddingValues(vertical = 8.dp),
            includeAssistantOuterSpacing = stub.displayPageId == null,
            navigationHighlight = viewport.navigation?.flash == id,
            animateEntrance = animate && !run.isSwitching,
            userBubbleSizeAnimationReady = userBubbleSizeAnimationReady(payload.pending),
            onHeightChanged = { anchors.heightChanged(id, it) },
            onLayoutMutationStarted = anchors::start,
            onLayoutMutationSettled = anchors::settle,
        ),
        style = style,
        disclosures = disclosures,
        selection = MessageRowSelection(selectionMode, !retainedExit && interaction?.selectedShareMessageIds?.contains(id) == true) {
            if (!retainedExit && interaction != null) {
                haptics.selection()
                interaction.toggleShareMessage(id)
            }
        },
        media = media,
        highlights = highlights,
        modifier = branch.fade(id).then(reserved)
            .then(viewport.navigation?.placement(id, !payload.pending || message.text.isNotEmpty()) ?: Modifier),
    )
}
