package com.newoether.agora.ui.chat.message

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColor
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandIn
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.forDisplay
import com.newoether.agora.data.modelProviderNameShown
import com.newoether.agora.data.replaceCustomProviderIdsForDisplay
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageSource
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.model.isContextCompact
import com.newoether.agora.ui.chat.MessageEditor
import com.newoether.agora.ui.chat.MessageMedia
import com.newoether.agora.ui.chat.MessageRowActions
import com.newoether.agora.ui.chat.MessageStyle
import com.newoether.agora.ui.chat.deletionRemovesEntireConversation
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy

internal data class PendingMessageDeletion(
    val targetMessageId: String,
    val deletesConversation: Boolean,
    val expectedConversationMessageIds: Set<String>,
) {
    constructor(messages: List<ChatMessage>, targetMessageId: String, compactOnly: Boolean) : this(
        targetMessageId = targetMessageId,
        deletesConversation = deletionRemovesEntireConversation(messages, targetMessageId, compactOnly),
        expectedConversationMessageIds = messages.mapTo(linkedSetOf(), ChatMessage::id),
    )
}

internal enum class ContextCompactPillPresentation {
    IN_PROGRESS,
    SUCCESS,
    ERROR,
    STOPPED,
}

internal fun contextCompactPillPresentation(status: MessageStatus): ContextCompactPillPresentation =
    when (status) {
        MessageStatus.SENDING,
        MessageStatus.THINKING,
        MessageStatus.TOOL_CALLING,
        MessageStatus.TRANSCRIBING -> ContextCompactPillPresentation.IN_PROGRESS
        MessageStatus.ERROR -> ContextCompactPillPresentation.ERROR
        MessageStatus.STOPPED -> ContextCompactPillPresentation.STOPPED
        MessageStatus.SUCCESS -> ContextCompactPillPresentation.SUCCESS
    }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun MessageItem(
    message: ChatMessage,
    actions: MessageRowActions = MessageRowActions(message),
    editor: MessageEditor = rememberMessageEditor(),
    status: MessageRowStatus = MessageRowStatus(),
    layout: MessageRowLayout = MessageRowLayout(),
    style: MessageStyle = MessageStyle(),
    disclosures: MessageDisclosures = remember {
        MessageDisclosures(SegmentAppearanceRegistry(), GroupedSegmentAutoExpansionController(), mutableStateMapOf()) { _, _, _ -> }
    },
    selection: MessageRowSelection = MessageRowSelection(),
    media: MessageMedia = MessageMedia(),
    highlights: MessageHighlights = MessageHighlights(),
    modifier: Modifier = Modifier,
) {
    val presentation = actions.presentation
    val permissions = actions.permissions
    val customProviders = style.customProviders
    val modelAliases = style.modelAliases
    val selectionMode = selection.active
    val isEditing = editor.editingId == message.id
    val isEditingAllowed = permissions?.pending != true && !status.retainedExit && !selectionMode &&
        (editor.editingId == null || isEditing) && !status.loading
    val isLoading = status.loading || editor.pendingId == message.id
    val unansweredLabel = stringResource(R.string.message_source_unanswered)
    val displayMessage = remember(message, customProviders, unansweredLabel) {
        message.forDisplay(customProviders).withAskUserDisplayText(unansweredLabel)
    }
    val displayActions = remember(presentation, customProviders, displayMessage) {
        // An ask_user bubble copies exactly what it shows, including the localized label.
        val copyText = presentation.copyText?.let {
            if (displayMessage.source?.kind == MessageSource.Kind.ASK_USER) displayMessage.text
            else replaceCustomProviderIdsForDisplay(it, customProviders)
        }
        if (copyText == presentation.copyText) presentation else presentation.copy(copyText = copyText)
    }
    var showInfoDialog by remember { mutableStateOf(false) }
    var showUserTextSelection by remember(message.id) { mutableStateOf(false) }
    val onShowDelete = rememberMessageDeletion(message, status.conversationId, actions)
    val desktopDetails = !selectionMode && permissions?.agoraDesktop == true
    var showCompactDetail by remember(status.conversationId, message.id, desktopDetails) { mutableStateOf(false) }
    val compactPresentation = contextCompactPillPresentation(message.status)
    val compactInProgress =
        message.isContextCompact() &&
            compactPresentation == ContextCompactPillPresentation.IN_PROGRESS

    if (showInfoDialog) {
        MessageInfoDialog(
            message = displayMessage,
            modelAliases = modelAliases.map,
            showProviderName = modelProviderNameShown(message.modelName, modelAliases.providerNames),
            customProviders = customProviders,
            onDismiss = { showInfoDialog = false }
        )
    }

    val backgroundColor = when (message.participant) {
        Participant.USER -> MaterialTheme.colorScheme.primaryContainer
        Participant.MODEL -> Color.Transparent
        Participant.ERROR -> MaterialTheme.colorScheme.errorContainer
    }

    val textColor = when (message.participant) {
        Participant.USER -> MaterialTheme.colorScheme.onPrimaryContainer
        Participant.MODEL -> MaterialTheme.colorScheme.onSurface
        Participant.ERROR -> MaterialTheme.colorScheme.onErrorContainer
    }

    val shape = when (message.participant) {
        // Three matching large corners (27dp, capped at half the bubble's smaller side) and a 6dp tail;
        // a single-line bubble reads as a capsule.
        Participant.USER -> UserBubbleShape()
        Participant.MODEL -> RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 4.dp, bottomEnd = 20.dp)
        Participant.ERROR -> RoundedCornerShape(12.dp)
    }
    val searchHighlight = highlights.highlight(displayMessage)
    val markdownAssets = rememberChatMarkdownAssets(
        textColor,
        style.parseInlineDollarMath,
        message.markdownImages,
        media.open,
        message.preparedMarkdown,
        style.autoWrapCodeBlocks,
        imageOwnerId = message.id,
    )
    val markdownRenderContext = markdownAssets.renderContext
    val thoughtMarkdownRenderContext = markdownAssets.thoughtRenderContext

    MessageFrame(displayMessage, shape, layout, selection, modifier, status.contextAlpha) { contextAlpha ->
        if (message.isContextCompact()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(contextAlpha),
                contentAlignment = Alignment.Center,
            ) {
                val showDetails = !selectionMode && (permissions == null || desktopDetails)
                val enabled = status.compactActionsEnabled && !compactInProgress && permissions?.pending != true
                ContextCompactPill(
                    presentation = compactPresentation,
                    actionsEnabled = enabled && permissions?.regenerate != false,
                    deleteEnabled = enabled && permissions?.delete != false,
                    actionRevision = permissions?.revision,
                    showDetails = showDetails,
                    onClick = if (showDetails) ({ showCompactDetail = true }) else null,
                    onRecompact = actions::recompact,
                    onDelete = onShowDelete,
                )
            }
        } else if (message.participant == Participant.USER) {
            UserMessageBubble(
                message = displayMessage,
                shape = shape,
                backgroundColor = backgroundColor,
                navigationHighlight = layout.navigationHighlight,
                textColor = textColor,
                contextAlpha = contextAlpha,
                isEditing = isEditing,
                sizeAnimationReady = layout.userBubbleSizeAnimationReady,
                isLoading = isLoading || permissions?.pending == true,
                isEditingAllowed = isEditingAllowed,
                presentation = displayActions,
                allowMutations = permissions?.edit != false,
                allowDelete = permissions?.delete != false,
                onEdit = { id, text ->
                    if (!status.retainedExit) editor.submit(id, text, actions::edit)
                },
                onCancelEdit = editor::cancel,
                onStartEdit = { if (!status.retainedExit) editor.start(message.id) },
                onSelectText = { showUserTextSelection = true },
                onSwitchBranch = actions::switch,
                onMediaClick = media.open,
                onFileContentClick = media.file,
                onPdfPagesClick = media.pdf,
                onShowInfo = { showInfoDialog = true },
                onShowDelete = onShowDelete,
                searchHighlight = searchHighlight,
                onLayoutMutationStarted = layout.onLayoutMutationStarted,
                onLayoutMutationSettled = layout.onLayoutMutationSettled,
            )
        } else MarkdownMediaGalleryHost(displayMessage.remoteFiles) {
            // One viewer pages through every picture and video of this answer.
            AssistantMessageContent(
                message = displayMessage,
                includeOuterSpacing = layout.includeAssistantOuterSpacing,
                segmentAppearanceRegistry = disclosures.registry,
                contextAlpha = contextAlpha,
                isStreaming = status.streaming,
                isLoading = isLoading,
                isStopping = status.stopping,
                isRegenerationExiting = status.exiting,
                isEditingAllowed = isEditingAllowed,
                actions = displayActions,
                permissions = permissions,
                toolCallDisplayMode = style.toolCallDisplayMode,
                thinkingSegmentDisplayMode = style.thinkingSegmentDisplayMode,
                autoExpandActiveGroup = style.autoExpand,
                groupedSegmentAutoExpansionController =
                    disclosures.autoExpansion,
                thoughtExpandedStates = disclosures.thoughts,
                renderContext = markdownRenderContext,
                searchHighlight = searchHighlight,
                onSwitchBranch = actions::switch,
                onRegenerate = actions::regenerate,
                onFork = actions::fork,
                onShare = actions::share,
                onMediaClick = media.open,
                onShowInfo = { showInfoDialog = true },
                onShowDelete = onShowDelete,
                onSegmentSelected = { indices, showListFirst ->
                    disclosures.detail(message, indices, showListFirst)
                },
                onLayoutMutationStarted = layout.onLayoutMutationStarted,
                onLayoutMutationSettled = layout.onLayoutMutationSettled,
                setThoughtBlockHeight = {},
            )
        }
    }

    MessageDetailSheets(
        displayMessage, message.text, desktopDetails, style, status, media, thoughtMarkdownRenderContext,
        searchHighlight, showUserTextSelection, showCompactDetail,
        onDismissText = { showUserTextSelection = false },
        onDismissCompact = { showCompactDetail = false },
    )
}

/** Own placement, selection affordances and entrance motion for every participant. */
@Composable
private fun MessageFrame(
    displayMessage: ChatMessage,
    shape: Shape,
    layout: MessageRowLayout,
    selection: MessageRowSelection,
    modifier: Modifier,
    alpha: Float,
    content: @Composable (Modifier) -> Unit,
) {
    val motionPolicy = LocalAgoraMotionPolicy.current
    val selectionMode = selection.active
    val alignment = when (displayMessage.participant) {
        Participant.USER -> Alignment.End
        Participant.MODEL -> Alignment.Start
        Participant.ERROR -> Alignment.CenterHorizontally
    }

    val selectionRippleShape = when (displayMessage.participant) {
        Participant.MODEL -> RoundedCornerShape(20.dp)
        else -> shape
    }

    val entranceModifier = generationLifecycleAppearanceModifier(
        animationKey = "message:${displayMessage.id}",
        animate = layout.animateEntrance,
        durationMillis = MESSAGE_ENTER_DURATION_MS,
        forceOpaque = displayMessage.segments.orEmpty().any { it.type == "tool" },
    )

    Row(
        modifier = modifier
            .background(
                navigationFill(layout.navigationHighlight && displayMessage.participant == Participant.MODEL, Color.Transparent),
                selectionRippleShape,
            )
            .fillMaxWidth()
            .onSizeChanged {
                layout.onHeightChanged(it.height)
            }
            .padding(layout.outerPadding)
            .then(entranceModifier),
        verticalAlignment = Alignment.Top,
    ) {
        AnimatedVisibility(
            visible = selectionMode,
            enter = if (motionPolicy.allowSpatialTransitions) {
                fadeIn() + expandIn()
            } else {
                fadeIn()
            },
            exit = if (motionPolicy.allowSpatialTransitions) {
                shrinkOut() + fadeOut()
            } else {
                fadeOut()
            },
        ) {
            Checkbox(
                checked = selection.selected,
                onCheckedChange = { selection.toggle() },
                modifier = Modifier.padding(top = 2.dp, end = 4.dp),
            )
        }
        Box(modifier = Modifier.weight(1f)) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = alignment,
            ) {
                val contextAlphaValue by animateFloatAsState(
                    targetValue = alpha,
                    animationSpec = tween(durationMillis = 240),
                    label = "contextRolloutAlpha",
                )
                val contextAlpha = Modifier.alpha(contextAlphaValue)
                content(contextAlpha)
            }
            if (selectionMode) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clip(selectionRippleShape)
                        .clickable(onClick = selection.toggle),
                )
            }
        }
    }
}

@Composable
internal fun rememberMessageEditor(): MessageEditor {
    val scope = rememberCoroutineScope()
    return remember(scope) { MessageEditor(scope) }
}

@Composable
private fun rememberMessageDeletion(
    message: ChatMessage,
    conversationId: String?,
    actions: MessageRowActions,
): () -> Unit {
    val permissions = actions.permissions
    val haptics = LocalAgoraHaptics.current
    var pendingDelete by remember(message.id, permissions?.revision) { mutableStateOf<PendingMessageDeletion?>(null) }
    var confirmedDelete by remember(message.id, permissions?.revision) { mutableStateOf<PendingMessageDeletion?>(null) }
    LaunchedEffect(confirmedDelete) {
        val confirmed = confirmedDelete ?: return@LaunchedEffect
        // Draw the loading action in the blocking confirmation before dispatch.
        withFrameNanos { }
        val onResult: (Boolean) -> Unit = { deleted ->
            pendingDelete = if (deleted) null else confirmed
            if (deleted) haptics.destructiveConfirmed()
            confirmedDelete = null
        }
        if (!actions.delete(confirmed, onResult)) onResult(false)
    }

    pendingDelete?.let { pending ->
        val target = com.newoether.agora.ui.chat.rememberDeleteTarget(conversationId.takeIf { permissions == null }) {
            pendingDelete = null
        } ?: return@let
        // Removing even the last visible shared branch must leave its root available for unseen siblings.
        val request = if (target.record == null) pending else pending.copy(deletesConversation = false)
        val scopeNote = when {
            target.record == null -> null
            message.isContextCompact() -> stringResource(R.string.peer_local_delete_desc)
            else -> stringResource(R.string.peer_branch_desc, target.devices)
        }
        val onConfirmDelete = {
            if (target.peer?.pairId != target.audience) {
                pendingDelete = null
            } else if (confirmedDelete == null) {
                confirmedDelete = request
            }
            Unit
        }
        if (request.deletesConversation) {
            MessageDeleteDialog(
                deletesConversation = true,
                scopeNote = scopeNote,
                pending = confirmedDelete != null,
                onConfirm = onConfirmDelete,
                onDismiss = { if (confirmedDelete == null) pendingDelete = null },
            )
        } else if (message.isContextCompact()) {
            ContextCompactDeleteDialog(
                scopeNote = scopeNote,
                pending = confirmedDelete != null,
                onConfirm = onConfirmDelete,
                onDismiss = { if (confirmedDelete == null) pendingDelete = null },
            )
        } else {
            MessageDeleteDialog(
                scopeNote = scopeNote,
                pending = confirmedDelete != null,
                onConfirm = onConfirmDelete,
                onDismiss = { if (confirmedDelete == null) pendingDelete = null },
            )
        }
    }
    return { pendingDelete = actions.requestDeletion() }
}

@Composable
private fun MessageDetailSheets(
    displayMessage: ChatMessage,
    originalText: String,
    desktopDetails: Boolean,
    style: MessageStyle,
    status: MessageRowStatus,
    media: MessageMedia,
    thoughtMarkdownRenderContext: ChatMarkdownRenderContext,
    searchHighlight: SearchHighlightSpec?,
    showUserTextSelection: Boolean,
    showCompactDetail: Boolean,
    onDismissText: () -> Unit,
    onDismissCompact: () -> Unit,
) {
    val compactPresentation = contextCompactPillPresentation(displayMessage.status)
    val compactInProgress = displayMessage.isContextCompact() &&
        compactPresentation == ContextCompactPillPresentation.IN_PROGRESS
    val customProviders = style.customProviders
    val failedToGenerateText = stringResource(com.newoether.agora.R.string.failed_to_generate)
    val detailErrorText = remember(
        displayMessage.text,
        displayMessage.status,
        displayMessage.participant,
        displayMessage.segments,
        failedToGenerateText,
    ) {
        assistantErrorContent(
            message = displayMessage,
            mergedSegments = mergeAdjacentSegments(displayMessage.segments.orEmpty()),
            fallbackErrorText = failedToGenerateText,
        )?.errorText
    }

    if (showUserTextSelection) {
        SegmentDetailSheet(
            message = displayMessage,
            selectedSegmentIndex = 0,
            selectedSegmentIndices = listOf(0),
            isStreaming = false,
            markdownRenderContext = thoughtMarkdownRenderContext,
            onMediaClick = media.open,
            titleOverride = stringResource(R.string.select_text),
            directSelectableTextContent = displayMessage.text,
            selectionSearch = searchHighlight,
            onDismiss = onDismissText,
        )
    }
    if (showCompactDetail) {
        val rawCompactDetailText = status.compactPreview
            ?.takeIf { compactInProgress }
            ?.collectAsState()
            ?.value
            ?: originalText
        val compactDetailText = remember(rawCompactDetailText, customProviders) {
            replaceCustomProviderIdsForDisplay(rawCompactDetailText, customProviders)
        }
        SegmentDetailSheet(
            message = displayMessage,
            selectedSegmentIndex = 0,
            selectedSegmentIndices = listOf(0),
            isStreaming = compactInProgress,
            markdownRenderContext = thoughtMarkdownRenderContext,
            onMediaClick = media.open,
            titleOverride = stringResource(com.newoether.agora.R.string.context_compact),
            directMarkdownContent = if (desktopDetails && !compactInProgress && compactDetailText.isBlank())
                stringResource(when (compactPresentation) {
                    ContextCompactPillPresentation.STOPPED -> R.string.context_compact_stopped
                    ContextCompactPillPresentation.ERROR -> R.string.context_compact_failed
                    else -> R.string.remote_compact_detail_unavailable
                }) else compactDetailText,
            emptyStreamingText = stringResource(R.string.context_compact_streaming),
            errorText = detailErrorText.takeUnless { desktopDetails },
            handleBackInternally = true,
            onDismiss = onDismissCompact,
        )
    }
}

@OptIn(ExperimentalAnimationApi::class)
@Composable
internal fun ContextCompactPill(
    presentation: ContextCompactPillPresentation,
    showDetails: Boolean = true,
    actionsEnabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    onRecompact: () -> Unit = {},
    onDelete: () -> Unit = {},
    deleteEnabled: Boolean = actionsEnabled,
    actionRevision: String? = null,
) {
    var actionsExpanded by remember(showDetails, actionRevision) { mutableStateOf(false) }
    val motionPolicy = LocalAgoraMotionPolicy.current
    val pillShape = RoundedCornerShape(100.dp)
    val sideSlot = 32.dp
    // Desktop shares the native stopped state. Other adapters keep their
    // read-only failed presentation without exposing local actions.
    val presentationTransition = updateTransition(
        targetState = if (!showDetails && presentation == ContextCompactPillPresentation.STOPPED)
            ContextCompactPillPresentation.ERROR else presentation,
        label = "compactPillPresentation",
    )
    val containerColor by presentationTransition.animateColor(
        transitionSpec = { tween(durationMillis = 240) },
        label = "compactPillContainer",
    ) { renderedPresentation ->
        if (renderedPresentation == ContextCompactPillPresentation.ERROR) {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        }
    }
    val contentColor by presentationTransition.animateColor(
        transitionSpec = { tween(durationMillis = 240) },
        label = "compactPillContent",
    ) { renderedPresentation ->
        if (renderedPresentation == ContextCompactPillPresentation.ERROR) {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
        } else {
            MaterialTheme.colorScheme.onSecondaryContainer
        }
    }
    val iconColor by presentationTransition.animateColor(
        transitionSpec = { tween(durationMillis = 240) },
        label = "compactPillIcon",
    ) { renderedPresentation ->
        if (renderedPresentation == ContextCompactPillPresentation.ERROR) {
            MaterialTheme.colorScheme.onSurfaceVariant
        } else {
            MaterialTheme.colorScheme.onSecondaryContainer
        }
    }
    val presentationCrossfadeSpec = tween<Float>(durationMillis = 240)
    Surface(
        modifier = if (onClick != null) {
            Modifier
                .clip(pillShape)
                .clickable(onClick = onClick)
        } else {
            Modifier
        },
        shape = pillShape,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 42.dp)
                .padding(horizontal = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                modifier = Modifier.size(sideSlot),
                contentAlignment = Alignment.Center,
            ) {
                presentationTransition.Crossfade(
                    animationSpec = presentationCrossfadeSpec,
                ) { renderedPresentation ->
                    if (renderedPresentation == ContextCompactPillPresentation.IN_PROGRESS) {
                        com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = iconColor,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = when (renderedPresentation) {
                                ContextCompactPillPresentation.ERROR ->
                                    androidx.compose.material.icons.Icons.Rounded.Error
                                ContextCompactPillPresentation.STOPPED ->
                                    androidx.compose.material.icons.Icons.Rounded.StopCircle
                                else -> androidx.compose.material.icons.Icons.Rounded.Compress
                            },
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = iconColor,
                        )
                    }
                }
            }
            presentationTransition.AnimatedContent(
                transitionSpec = {
                    val fade = fadeIn(animationSpec = presentationCrossfadeSpec) togetherWith
                        fadeOut(animationSpec = presentationCrossfadeSpec)
                    fade.using(
                        SizeTransform(
                            clip = false,
                            sizeAnimationSpec = { _, _ ->
                                if (motionPolicy.allowSpatialTransitions) {
                                    tween(durationMillis = 240)
                                } else {
                                    snap()
                                }
                            },
                        )
                    )
                },
                contentAlignment = Alignment.CenterStart,
            ) { renderedPresentation ->
                Text(
                    when (renderedPresentation) {
                        ContextCompactPillPresentation.ERROR ->
                            stringResource(if (showDetails) R.string.context_compact_error else R.string.context_compact_failed)
                        ContextCompactPillPresentation.STOPPED ->
                            stringResource(R.string.context_compact_stopped)
                        ContextCompactPillPresentation.IN_PROGRESS ->
                            stringResource(R.string.context_compacting)
                        ContextCompactPillPresentation.SUCCESS ->
                            stringResource(R.string.context_compact)
                    },
                    maxLines = 1,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            if (showDetails) Box {
                IconButton(
                    onClick = { actionsExpanded = true },
                    modifier = Modifier.size(sideSlot),
                ) {
                    Icon(
                        imageVector = androidx.compose.material.icons.Icons.Rounded.MoreVert,
                        contentDescription = stringResource(R.string.more),
                        modifier = Modifier.size(18.dp),
                    )
                }
                CompactActionsMenu(
                    expanded = actionsExpanded,
                    actionsEnabled = actionsEnabled,
                    deleteEnabled = deleteEnabled,
                    onDismiss = { actionsExpanded = false },
                    onRecompact = onRecompact,
                    onDelete = onDelete,
                )
            } else {
                // The row already contributes a 7dp gap and a 7dp end inset.
                Spacer(Modifier.width(10.dp))
            }
        }
    }
}

@Composable
private fun CompactActionsMenu(
    expanded: Boolean,
    actionsEnabled: Boolean,
    deleteEnabled: Boolean,
    onDismiss: () -> Unit,
    onRecompact: () -> Unit,
    onDelete: () -> Unit,
) {
    val destructiveActionTint = MaterialTheme.colorScheme.error.copy(
        alpha = if (deleteEnabled) 1f else 0.38f,
    )
    AgoraDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 16.dp,
    ) {
        AgoraDropdownMenuItem(
            text = {
                Text(
                    text = stringResource(com.newoether.agora.R.string.recompact),
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = androidx.compose.material.icons.Icons.Rounded.Refresh,
                    contentDescription = null,
                )
            },
            enabled = actionsEnabled,
            onClick = {
                onDismiss()
                onRecompact()
            },
        )
        AgoraDropdownMenuItem(
            text = {
                Text(
                    text = stringResource(com.newoether.agora.R.string.delete),
                    color = destructiveActionTint,
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = androidx.compose.material.icons.Icons.Rounded.Delete,
                    contentDescription = null,
                    tint = destructiveActionTint,
                )
            },
            enabled = deleteEnabled,
            onClick = {
                onDismiss()
                onDelete()
            },
        )
    }
}
