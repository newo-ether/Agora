package com.newoether.agora.ui.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.util.noOpBringIntoView
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.CitationPolicy
import com.newoether.agora.model.CitationRecord
import com.newoether.agora.model.RunMessagePresentation
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.model.citationRecords
import com.newoether.agora.ui.chat.MessageMedia
import com.newoether.agora.ui.chat.MessageRowActions
import com.newoether.agora.ui.chat.MessageStyle
import com.newoether.agora.ui.chat.GenerationActivityDot
import com.newoether.agora.ui.chat.shouldShowStreamingTailIndicator
import com.newoether.agora.ui.common.LocalAgoraHaptics

internal val AssistantMessageHorizontalInset = 8.dp
private val FormerAssistantStatusSpacerHeight = 6.dp

/** The localized display model is separate from the source row that owns commands. */
internal class AssistantControls(
    val commands: MessageRowActions, val display: RunMessagePresentation,
    val canEdit: Boolean, val info: () -> Unit, val delete: () -> Unit,
)

@Composable
internal fun AssistantMessageContent(
    message: ChatMessage, controls: AssistantControls, status: MessageRowStatus,
    layout: MessageRowLayout, style: MessageStyle, disclosures: MessageDisclosures,
    media: MessageMedia, contextAlpha: Modifier, renderContext: ChatMarkdownRenderContext,
    searchHighlight: SearchHighlightSpec?, onSegmentSelected: (List<Int>, Boolean) -> Unit,
) {
    val actions = controls.display
    val permissions = controls.commands.permissions
    val isRegenerationExiting = status.exiting
    val isLoading = status.loading
    val isStreaming = status.streaming
    val isStopping = status.stopping
    val toolCallDisplayMode = style.toolCallDisplayMode
    val thinkingSegmentDisplayMode = style.thinkingSegmentDisplayMode
    val includeOuterSpacing = layout.includeAssistantOuterSpacing
    val onMediaClick = media.open
    val haptics = LocalAgoraHaptics.current
    val uriHandler = LocalUriHandler.current
    val citations = remember(message.text, message.segments) {
        message.citationRecords()
    }
    var selectedCitation by remember(message.id) { mutableStateOf<CitationRecord?>(null) }
    var showCitationSources by remember(message.id) { mutableStateOf(false) }
    var groupedCitationSources by remember(message.id) {
        mutableStateOf<List<CitationRecord>?>(null)
    }
    val onSingleCitationActivate: (CitationRecord) -> Unit = { source ->
        val safeUrl = CitationPolicy.safeHttpUrl(source.url)
        if (safeUrl == null || runCatching { uriHandler.openUri(safeUrl) }.isFailure) {
            selectedCitation = source
        }
    }
    val onCitationActivate: (List<CitationRecord>) -> Unit = { sources ->
        if (sources.size > 1) {
            showCitationSources = false
            groupedCitationSources = sources
        } else {
            sources.singleOrNull()?.let(onSingleCitationActivate)
        }
    }
    selectedCitation?.let { source ->
        CitationSourceDetailDialog(
            source = source,
            onDismiss = { selectedCitation = null },
        )
    }
    var showMenu by remember(message.id) { mutableStateOf(false) }
    var regenerateRequested by rememberRegenerationRequest(message.id, isRegenerationExiting)
    val regenerationActionsExiting = regenerateRequested || isRegenerationExiting
    val actionAvailability = assistantActionAvailability(
        isStreaming = isStreaming,
        isLoading = isLoading || permissions?.pending == true,
        regenerateRequested = regenerationActionsExiting,
    )
    val sourcesSummaryVisible = citationSummaryVisible(
        showActions = actions.showActions,
        informationVisible = actionAvailability.informationVisible,
        sourceCount = citations.size,
    )
    LaunchedEffect(regenerationActionsExiting, sourcesSummaryVisible) {
        if (regenerationActionsExiting) showMenu = false
        if (!sourcesSummaryVisible) showCitationSources = false
    }
    if (showCitationSources) {
        CitationSourcesBottomSheet(
            messageId = message.id,
            citations = citations,
            searchSpec = null,
            onActivate = { source ->
                haptics.confirm()
                onSingleCitationActivate(source)
            },
            onDismiss = { showCitationSources = false },
        )
    }
    groupedCitationSources?.let { groupedSources ->
        CitationSourcesBottomSheet(
            messageId = message.id,
            citations = groupedSources,
            searchSpec = null,
            onActivate = { source ->
                haptics.confirm()
                onSingleCitationActivate(source)
            },
            onDismiss = { groupedCitationSources = null },
        )
    }
    // During generation, eat horizontal nested-scroll so code blocks
    // cannot be panned. Vertical scroll and taps (thinking header,
    // stop button) pass through normally. Text selection is already
    // prevented during streaming by the stable Markdown selection host.
    val horizontalScrollEater = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                Offset(available.x, 0f)
        }
    }
    val failedToGenerateText = stringResource(R.string.failed_to_generate)
    val presentation = remember(
        message,
        isStreaming,
        toolCallDisplayMode,
        thinkingSegmentDisplayMode,
        failedToGenerateText,
    ) {
        assistantContentPresentation(
            message = message,
            isStreaming = isStreaming,
            toolCallDisplayMode = toolCallDisplayMode,
            thinkingSegmentDisplayMode = thinkingSegmentDisplayMode,
            failedToGenerateText = failedToGenerateText,
        )
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AssistantMessageHorizontalInset)
            .then(contextAlpha)
            .then(if (isStreaming) Modifier.nestedScroll(horizontalScrollEater) else Modifier)
    ) {
        Column {
            if (includeOuterSpacing) Spacer(modifier = Modifier.height(FormerAssistantStatusSpacerHeight))

            // GenerationManager already publishes a bounded stream cadence. A second UI debounce
            // delayed every chunk, retained a stale text job through Stop, and then replaced the
            // whole document at terminalization. Feed the latest immutable snapshot directly to
            // the off-main Markdown parser.
            val renderedText = message.text

            Column {
                AssistantSegments(
                    message, presentation, isStreaming, style, disclosures, layout, media,
                    renderContext, searchHighlight, citations, onCitationActivate, onSegmentSelected,
                )
                AssistantAnswer(
                    message, presentation, status, disclosures.registry, layout, renderContext,
                    searchHighlight, citations, onCitationActivate,
                )
            }
            Column {
                if (message.participant == Participant.MODEL && message.images.isNotEmpty()) {
                    val genImages = message.images
                    // Generated images are primary output, not input references:
                    // render as a full-width square card, image cropped to fill
                    // with rounded corners, tap to view fullscreen.
                    Column(
                        modifier = Modifier.padding(top = if (renderedText.isNotEmpty()) 8.dp else 0.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        genImages.forEachIndexed { idx, path ->
                            coil.compose.AsyncImage(
                                model = path,
                                contentDescription = null,
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .combinedClickable(
                                        onClick = { onMediaClick(genImages, idx) },
                                        onLongClick = { haptics.longPress() },
                                        hapticFeedbackEnabled = false,
                                    )
                            )
                        }
                    }
                }
                // Remote suppresses the action row but still owns the streaming tail.
                if (!actions.showActions && message.displayPageId != null && message.status == MessageStatus.SENDING &&
                    shouldShowStreamingTailIndicator(isStreaming, isStopping, message)) {
                    Box(Modifier.fillMaxWidth().height(44.dp).padding(top = 12.dp), contentAlignment = Alignment.CenterStart) {
                        GenerationActivityDot()
                    }
                }
                if (message.participant == Participant.MODEL && actions.showActions) {
                    AssistantActions(
                        message, status, controls, actionAvailability, citations, sourcesSummaryVisible,
                        showMenu, { showMenu = it },
                        showSources = {
                            groupedCitationSources = null
                            showCitationSources = true
                        },
                        regenerate = {
                            if (controls.commands.regenerate(message.id)) {
                                regenerateRequested = permissions == null
                                showMenu = false
                            }
                        },
                    )
                }

                if (includeOuterSpacing) Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun AssistantSegments(
    message: ChatMessage, presentation: AssistantContentPresentation, isStreaming: Boolean,
    style: MessageStyle, disclosures: MessageDisclosures, layout: MessageRowLayout, media: MessageMedia,
    renderContext: ChatMarkdownRenderContext, searchHighlight: SearchHighlightSpec?,
    citations: List<CitationRecord>, onCitationActivate: (List<CitationRecord>) -> Unit,
    onSegmentSelected: (List<Int>, Boolean) -> Unit,
) {
    val segmentAppearanceRegistry = disclosures.registry
    val groupedSegmentAutoExpansionController = disclosures.autoExpansion
    val thoughtExpandedStates = disclosures.thoughts
    val autoExpandActiveGroup = style.autoExpand
    val onLayoutMutationStarted = layout.onLayoutMutationStarted
    val onLayoutMutationSettled = layout.onLayoutMutationSettled
    val onMediaClick = media.open
    val mergedSegments = presentation.mergedSegments
    val generationActive = presentation.generationActive
    val hasAnswerContent = presentation.hasAnswerContent
    val orderedSegments = presentation.orderedSegments
    val useThinkingSheet = presentation.useThinkingSheet
    val groupAdjacentTimelineTools = presentation.groupAdjacentTimelineTools
    val groupOrderedInfoBlocks = presentation.groupOrderedInfoBlocks
    val useTimelineSegments = presentation.useTimelineSegments
    val detailSegments = presentation.detailSegments
    val compactVisible = presentation.compactVisible
    val sheetCollapsedStates = remember(message.id) {
        mutableStateMapOf<String, Boolean>()
    }
    val compactAppearanceKey = compactSegmentBlockAppearanceKey(message.id)
    val compactCardAppearanceKey = "$compactAppearanceKey:card"
    if (useTimelineSegments) {
        TimelineSegmentsContent(
            segments = orderedSegments,
            detailSegments = detailSegments,
            message = message,
            isStreaming = isStreaming,
            generationActive = generationActive,
            groupAdjacentBlocks = groupOrderedInfoBlocks,
            autoExpandActiveGroup =
                groupAdjacentTimelineTools && autoExpandActiveGroup,
            autoExpansionController = groupedSegmentAutoExpansionController,
            expandedStates =
                if (useThinkingSheet) sheetCollapsedStates else thoughtExpandedStates,
            renderContext = renderContext,
            searchHighlight = searchHighlight,
            citations = citations,
            onCitationActivate = onCitationActivate,
            segmentAppearanceRegistry = segmentAppearanceRegistry,
            onLayoutMutationStarted = onLayoutMutationStarted,
            onLayoutMutationSettled = onLayoutMutationSettled,
            onMediaClick = onMediaClick,
            opensDetailSheet = useThinkingSheet,
            preserveInitialCompactIdentity = useThinkingSheet,
            onGroupHeaderClick = if (useThinkingSheet) {
                { indices -> onSegmentSelected(indices, true) }
            } else {
                null
            },
            onSegmentClick = { indices ->
                onSegmentSelected(indices, false)
            }
        )
    }

    // Shared Thinking card for Bottom Sheet and legacy segment presentation.
    if (compactVisible) {
        AnimatedTimelineBlockAppearance(
            animationKey = compactAppearanceKey,
            appearanceRegistry = segmentAppearanceRegistry,
            isStreaming = isStreaming,
            forceOpaque = detailSegments.any { it.type == "tool" },
        ) {
            CompactSegmentBlock(
                segs = detailSegments,
                segmentIndices = detailSegments.indices.toList(),
                message = message,
                isStreaming = isStreaming,
                useLiveStatus = true,
                generationActive = generationActive,
                isCurrentCard = !hasAnswerContent,
                expandedStates = if (useThinkingSheet) sheetCollapsedStates else thoughtExpandedStates,
                expansionKey = message.id,
                cardAppearanceKey = compactCardAppearanceKey,
                segmentAppearanceRegistry = segmentAppearanceRegistry,
                onExpansionStarted = onLayoutMutationStarted,
                onExpansionSettled = onLayoutMutationSettled,
                onSegmentClick = { index ->
                    if (useThinkingSheet) {
                        onSegmentSelected(detailSegments.indices.toList(), true)
                    } else {
                        onSegmentSelected(listOf(index), false)
                    }
                },
                onHeaderClick = if (useThinkingSheet) {
                    {
                        onSegmentSelected(
                            detailSegments.indices.toList(),
                            true,
                        )
                    }
                } else {
                    null
                },
                opensDetailSheet = useThinkingSheet,
                onBlockHeightChanged = {},
            )
        }
    }
}

@Composable
private fun AssistantAnswer(
    message: ChatMessage, presentation: AssistantContentPresentation, status: MessageRowStatus,
    segmentAppearanceRegistry: SegmentAppearanceRegistry, layout: MessageRowLayout,
    renderContext: ChatMarkdownRenderContext, searchHighlight: SearchHighlightSpec?,
    citations: List<CitationRecord>, onCitationActivate: (List<CitationRecord>) -> Unit,
) {
    val isStreaming = status.streaming
    val isStopping = status.stopping
    val onLayoutMutationStarted = layout.onLayoutMutationStarted
    val onLayoutMutationSettled = layout.onLayoutMutationSettled
    val errorContent = presentation.errorContent
    val useTimelineSegments = presentation.useTimelineSegments
    val mergedSegments = presentation.mergedSegments
    val answerTextDeltas = remember(mergedSegments) {
        mergedSegments
            .filter { it.isVisibleAnswerSegment() }
            .flatMap { it.streamingTextDeltas }
    }
    val answerFadeTracker =
        segmentAppearanceRegistry.streamingFadeTracker("${message.id}:answer")
    val generationActive = presentation.generationActive
    val hasAnswerContent = presentation.hasAnswerContent
    val inlineActivityPresentation = assistantInlineActivityPresentation(
        generationActive = generationActive,
        isStopping = isStopping,
        hasAnswer = hasAnswerContent,
        hasVisibleInfoSegment = mergedSegments.any { it.isInfoSegment() },
        retryText = message.retryText,
    )
    val inlineActivityMode = inlineActivityPresentation.mode
    val inlineActivityTransition = updateTransition(
        targetState = inlineActivityMode != AssistantInlineActivityMode.NONE ||
            inlineActivityPresentation.retainLayout,
        label = "AssistantInlineActivityVisibility",
    )
    val inlineActivityOpacity by inlineActivityTransition.animateFloat(
        transitionSpec = { snap() },
        label = "AssistantInlineActivityOpacity",
    ) { visible ->
        if (visible) 1f else 0f
    }
    val latestVisibleAnswerIndex =
        mergedSegments.indexOfLast { it.isVisibleAnswerSegment() }
    val latestVisibleAnswer = mergedSegments.getOrNull(latestVisibleAnswerIndex)
    val compactAnswerAppearanceKey = latestVisibleAnswer?.let { segment ->
        "${segmentAppearanceKey(
            message.id,
            latestVisibleAnswerIndex,
            segment,
        )}:compact-answer"
    }
    val answerBodyText = presentation.answerBodyText
    val answerProjection = remember(answerBodyText, citations, isStreaming) {
        citationMarkdownProjection(
            answerText = answerBodyText.orEmpty(),
            citations = citations,
            isStreaming = isStreaming,
        )
    }
    val answerContent = answerProjection?.markdown ?: answerBodyText.orEmpty()
    val terminalImmediatelyFollowsCard =
        presentation.terminalImmediatelyFollowsCard(answerContent)
    val inlineTerminalText = presentation.inlineTerminalText(
        message = message,
        isStreaming = isStreaming,
        stoppedText = stringResource(R.string.generation_stopped),
    )
    if (message.participant == Participant.MODEL) {
        AssistantInlineActivity(
            mode = inlineActivityMode,
            retryText = message.retryText,
            visibilityTransition = inlineActivityTransition,
            activityOpacity = inlineActivityOpacity,
            retainExitLayout = inlineActivityPresentation.retainLayout,
            terminalText = inlineTerminalText,
            terminalIsError = errorContent != null,
            terminalShowLocalContextHelp =
                errorContent?.showLocalContextHelp == true,
            precededByCard = terminalImmediatelyFollowsCard,
        )
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .noOpBringIntoView()
    ) {
        if (answerContent.isNotEmpty() && !useTimelineSegments) {
            CitationTerminalProjectionHost(
                animationKey = "${message.id}:answer",
                projection = answerProjection,
                isStreaming = isStreaming,
                onLayoutMutationStarted = onLayoutMutationStarted,
                onLayoutMutationSettled = onLayoutMutationSettled,
                modifier = Modifier.fillMaxWidth(),
            ) { presentedProjection, presentedIsStreaming ->
                val presentedContent =
                    presentedProjection?.markdown ?: answerBodyText.orEmpty()
                CitationInlineContentHost(
                    projection = presentedProjection,
                    onActivate = onCitationActivate,
                ) {
                    CompositionLocalProvider(
                        LocalSearchHighlightSpec provides searchHighlight,
                    ) {
                    if (compactAnswerAppearanceKey != null) {
                        AnimatedTimelineBlockAppearance(
                            animationKey = compactAnswerAppearanceKey,
                            appearanceRegistry = segmentAppearanceRegistry,
                            isStreaming = isStreaming,
                        ) {
                            StreamingMarkdownMessage(
                                content = presentedContent,
                                isStreaming = presentedIsStreaming,
                                renderContext = renderContext,
                                modifier = Modifier.fillMaxWidth(),
                                selectionEnabled = !presentedIsStreaming,
                                textDeltas = answerTextDeltas,
                                fadeTracker = answerFadeTracker,
                            )
                        }
                    } else {
                        StreamingMarkdownMessage(
                            content = presentedContent,
                            isStreaming = presentedIsStreaming,
                            renderContext = renderContext,
                            modifier = Modifier.fillMaxWidth(),
                            selectionEnabled = !presentedIsStreaming,
                            textDeltas = answerTextDeltas,
                            fadeTracker = answerFadeTracker,
                        )
                    }
                }
            }
        }
    }
    }
    if (message.remoteFiles.isNotEmpty()) RemoteFileCards(message.remoteFiles.mapNotNull {
        when {
            it.inlineLink == null -> it
            it.mime == "text/html" -> it.copy(inlineLink = null)
            else -> null
        }
    })
    var retainedErrorText by remember { mutableStateOf("") }
    var retainedShowLocalContextHelp by remember { mutableStateOf(false) }
    LaunchedEffect(errorContent) {
        errorContent?.let {
            retainedErrorText = it.errorText
            retainedShowLocalContextHelp = it.showLocalContextHelp
        }
    }
    AnimatedVisibility(
        visible = presentation.showsErrorBar,
        enter = fadeIn(tween(durationMillis = 180, easing = LinearEasing)),
        exit = fadeOut(tween(durationMillis = 180, easing = LinearEasing)),
    ) {
        GenerationErrorBar(
            errorText = errorContent?.errorText ?: retainedErrorText,
            precededByCard = terminalImmediatelyFollowsCard,
            showLocalContextHelp =
                errorContent?.showLocalContextHelp
                    ?: retainedShowLocalContextHelp,
        )
    }
    AnimatedVisibility(
        visible = presentation.showsStoppedBar(message, isStreaming),
        enter = fadeIn(tween(durationMillis = 180, easing = LinearEasing)),
        exit = fadeOut(tween(durationMillis = 180, easing = LinearEasing)),
    ) {
        StoppedGenerationBar(
            precededByCard = terminalImmediatelyFollowsCard,
        )
    }
}

@Composable
private fun rememberRegenerationRequest(id: String, isRegenerationExiting: Boolean): androidx.compose.runtime.MutableState<Boolean> {
    val request = remember(id) { mutableStateOf(false) }
    var observedRegenerationExit by remember(id) { mutableStateOf(false) }
    LaunchedEffect(isRegenerationExiting) {
        if (isRegenerationExiting) {
            observedRegenerationExit = true
        } else if (observedRegenerationExit) {
            // An aborted transition keeps the old answer composed. Restore its controls only
            // after the externally-owned regeneration state has genuinely ended.
            request.value = false
            observedRegenerationExit = false
        }
    }
    return request
}
