package com.newoether.agora.ui.chat

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.Refresh
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.model.ChatConversation
import com.newoether.agora.data.replaceCustomProviderIdsForDisplay
import com.newoether.agora.ui.chat.search.rememberDrawerSearchState
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.viewmodel.ChatViewModel
import com.newoether.agora.viewmodel.drawerInteraction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.LazyItemScope

internal val DrawerEdgeFadeTolerance = 2.dp

/** Tonal elevation of the drawer sheet; the header gradient starts from the same colour. */
internal val DrawerTonalElevation = 1.dp

/** Tasks / Remote / New Chat own the first list row, so every list index moves by this much. */
internal const val DrawerActionRows = 1

internal fun drawerConversationKeys(conversations: List<ChatConversation>): List<String> {
    val (pinned, ordinary) = conversations.partition { it.isPinned }
    return buildList {
        if (pinned.isNotEmpty()) add("section:pinned")
        pinned.forEach { add("conversation:${it.id}") }
        if (pinned.isNotEmpty() && ordinary.isNotEmpty()) add("section:conversations")
        ordinary.forEach { add("conversation:${it.id}") }
    }
}

internal fun isDrawerListAtTop(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffsetPx: Int,
    tolerancePx: Int,
): Boolean =
    firstVisibleItemIndex == 0 &&
        firstVisibleItemScrollOffsetPx <= tolerancePx.coerceAtLeast(0)

internal fun isDrawerListAtBottom(
    totalItemsCount: Int,
    lastVisibleItemIndex: Int?,
    lastVisibleItemEndOffsetPx: Int?,
    viewportEndOffsetPx: Int,
    tolerancePx: Int,
): Boolean {
    if (totalItemsCount == 0) return true
    return lastVisibleItemIndex == totalItemsCount - 1 &&
        lastVisibleItemEndOffsetPx != null &&
        lastVisibleItemEndOffsetPx <= viewportEndOffsetPx + tolerancePx.coerceAtLeast(0)
}

/**
 * The conversation navigation drawer: search box, new-chat button, conversation list with
 * per-item context menu, and the settings button. Reads its own flows from [viewModel];
 * shared host state (drawer slide progress, settings-button position, dialog requests) is
 * written back through callbacks so [ChatApp] keeps owning it.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ChatDrawerContent(
    viewModel: ChatViewModel,
    drawerWidth: Dp,
    scope: CoroutineScope,
    inputFocusRequester: FocusRequester,
    drawerVisible: Boolean,
    onRequestClose: suspend () -> Unit,
    onSettingsButtonTop: (Float) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenTasks: () -> Unit,
    onOpenRemote: () -> Unit,
    onRequestRename: (String, String) -> Unit,
    onRequestDelete: (String) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val conversationList by viewModel.conversations.collectAsState()
    val peer = rememberDrawerPeer(drawerVisible && conversationList != null)
    val peerStatuses = peer?.chatStatuses?.collectAsState()
    val peerReady = peer?.state?.collectAsState()?.value?.paired == true && peer.pairId != null
    var peerDetails by remember { mutableStateOf<String?>(null) }
    if (peerReady) peerDetails?.let { id ->
        PeerChatDetails(viewModel.peerCommands, peer, id) { peerDetails = null }
    }
    val conversations = conversationList.orEmpty()
    val conversationKeys = remember(conversations) { drawerConversationKeys(conversations) }
    val conversationsByKey = remember(conversations) {
        conversations.associateBy { "conversation:${it.id}" }
    }
    val isConversationListLoading = conversationList == null
    val currentConversationId by viewModel.selection.currentConversationId.collectAsState()
    val selectedConversation by viewModel.currentConversation.collectAsState()
    val drawerConversationId = selectedConversation?.takeIf { it.id == currentConversationId }
        ?.parentConversationId ?: currentConversationId
    val isSwitching by viewModel.selection.isSwitching.collectAsState()
    val generatingConversationIds by viewModel.drawer.generatingConversationIds.collectAsState()
    val drawerInteractions by viewModel.drawer.drawerInteractions.collectAsState()
    val customProviders by viewModel.settings.providers.customProviders.collectAsState()
    val searchMethod by viewModel.settings.search.manualSearchMethod.state.collectAsState()
    val embedding by viewModel.ragManager.activeEmbeddingModel.collectAsState()
    val search = androidx.compose.runtime.key(viewModel) {
        rememberDrawerSearchState(searchMethod, embedding != null, { viewModel.semanticSearch(it) }, { viewModel.searchMessages(it) })
    }

    ModalDrawerSheet(
        drawerShape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp),
        drawerContainerColor = MaterialTheme.colorScheme.surface,
        drawerTonalElevation = DrawerTonalElevation,
        modifier = Modifier
            .width(drawerWidth)
            .graphicsLayer {
                clip = true
            }
    ) {
        val conversationListState = rememberLazyListState()
        val searchListState = rememberLazyListState()
        val submittingConversationIds by viewModel.conversationComposerSubmission
            .activeOwnerIds
            .collectAsState()
        val requestPinScroll = rememberDrawerListScroll(
            viewModel.firstMessageCommitted, viewModel.selection.currentConversationId,
            conversationListState, conversations, conversationKeys, search,
        )

        fun openConversation(id: String) {
            if (id != drawerConversationId) viewModel.selectConversation(id)
            scope.launch { onRequestClose() }
        }

        DrawerListPresentation(
            conversationListState, searchListState, search, drawerVisible, isConversationListLoading,
            conversationsByKey, customProviders, ::openConversation, onSettingsButtonTop,
            onSettingsClick = {
                focusManager.clearFocus()
                onOpenSettings()
                scope.launch { onRequestClose() }
            },
        ) {
            item(key = "drawer:actions", contentType = "actions") {
                DrawerPrimaryActions(
                    isSwitching = isSwitching,
                    onTasks = {
                        focusManager.clearFocus()
                        onOpenTasks()
                        scope.launch { onRequestClose() }
                    },
                    onRemote = {
                        focusManager.clearFocus()
                        onOpenRemote()
                        scope.launch { onRequestClose() }
                    },
                    onNewChat = {
                        if (!isSwitching) {
                            viewModel.createNewChat()
                            scope.launch {
                                onRequestClose()
                                inputFocusRequester.requestFocus()
                            }
                        }
                    },
                )
            }
            items(
                conversationKeys,
                key = { it },
            ) { key ->
                if (key.startsWith("section:")) {
                    Text(
                        stringResource(if (key == "section:pinned") {
                            R.string.pinned_conversations
                        } else {
                            R.string.conversations
                        }),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            // Extra top space separates Conversations from the Pinned group.
                            .padding(
                                start = 16.dp,
                                end = 16.dp,
                                top = if (key == "section:pinned") 8.dp else 12.dp,
                                bottom = 8.dp,
                            )
                            .semantics { heading() },
                    )
                    return@items
                }
                val conversation = conversationsByKey.getValue(key)
                val isSelected = conversation.id == drawerConversationId
                val visibleConversationTitle = replaceCustomProviderIdsForDisplay(
                    conversation.title,
                    customProviders,
                )
                val isGenerating = conversation.id in generatingConversationIds
                val indicator = resolveDrawerConversationIndicator(
                    isGenerating = isGenerating,
                    isSelected = isSelected,
                    hasUnreadGeneration = conversation.hasUnreadGeneration,
                    interaction = drawerInteractions.drawerInteraction(conversation.id),
                )
                val menuEnabled = !isSwitching
                val deleteEnabled = menuEnabled &&
                    conversation.id !in submittingConversationIds
                val shared = peerStatuses?.value?.containsKey(conversation.id) == true
                DrawerConversationRow(
                    visibleConversationTitle, isSelected, indicator, menuEnabled,
                    peerStatuses?.value?.get(conversation.id),
                    onOpen = {
                        if (!isSelected) viewModel.selectConversation(conversation.id)
                        scope.launch { onRequestClose() }
                    },
                ) { dismiss ->
                    if (peerReady) DrawerPeerActions(
                        viewModel.peerCommands, peer, conversation.id, shared, enabled = menuEnabled,
                        details = { peerDetails = conversation.id }, dismiss = dismiss,
                    )
                    DrawerConversationMenu(
                        conversation, menuEnabled, deleteEnabled, peerReady && shared, dismiss,
                        onPin = {
                            if (!conversation.isPinned) {
                                requestPinScroll(conversation.id)
                            }
                            viewModel.conversationCommands.setConversationPinned(
                                conversation.id, !conversation.isPinned,
                            )
                        },
                        onGenerateTitle = { viewModel.conversationCommands.generateTitle(conversation.id) },
                        onRequestRename = onRequestRename,
                        onRequestDelete = onRequestDelete,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun LazyItemScope.DrawerConversationRow(
    visibleConversationTitle: String,
    isSelected: Boolean,
    indicator: DrawerConversationIndicator,
    menuEnabled: Boolean,
    peerStatus: String?,
    onOpen: () -> Unit,
    menu: @Composable (dismiss: () -> Unit) -> Unit,
) {
    val haptics = LocalAgoraHaptics.current
    val motionPolicy = LocalAgoraMotionPolicy.current
    var showMenu by remember { mutableStateOf(false) }
    var pressOffset by remember { mutableStateOf(DpOffset.Zero) }
    var lastPosition by remember {
        mutableStateOf(androidx.compose.ui.geometry.Offset.Zero)
    }
    val density = LocalDensity.current
    val selectionContainerColor by animateColorAsState(
        targetValue = if (isSelected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            Color.Transparent
        },
        animationSpec = tween(durationMillis = 250),
        label = "drawerConversationSelectionContainer",
    )
    val selectionContentColor by animateColorAsState(
        targetValue = if (isSelected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        animationSpec = tween(durationMillis = 250),
        label = "drawerConversationSelectionContent",
    )
    val selectionIndicatorColor by animateColorAsState(
        targetValue = if (isSelected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.primary
        },
        animationSpec = tween(durationMillis = 250),
        label = "drawerConversationSelectionIndicator",
    )

    Box(
        modifier = Modifier.animateItem(
            fadeInSpec = null,
            placementSpec = if (
                motionPolicy.allowSpatialTransitions
            ) {
                tween(400)
            } else {
                null
            },
            fadeOutSpec = tween(180),
        ),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .padding(vertical = 2.dp)
                .clip(CircleShape)
                .pointerInput(showMenu) {
                    if (!showMenu) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(
                                    PointerEventPass.Initial,
                                )
                                lastPosition =
                                    event.changes.first().position
                            }
                        }
                    }
                }
                .combinedClickable(
                    enabled = menuEnabled,
                    hapticFeedbackEnabled = false,
                    onClick = onOpen,
                    onLongClick = {
                        haptics.longPress()
                        pressOffset = with(density) {
                            val x = lastPosition.x
                                .toDp()
                                .coerceIn(16.dp, 200.dp)
                            DpOffset(
                                x,
                                lastPosition.y.toDp() - 28.dp,
                            )
                        }
                        showMenu = true
                    }
                ),
            color = selectionContainerColor,
            shape = CircleShape
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Crossfade(
                    targetState = visibleConversationTitle,
                    animationSpec = tween(
                        durationMillis = 200,
                        easing = FastOutSlowInEasing,
                    ),
                    modifier = Modifier.weight(1f),
                    label = "DrawerConversationTitleCrossfade",
                ) { title ->
                    Text(
                        text = title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyLarge,
                        color = selectionContentColor,
                    )
                }
                DrawerTrailingStatus(
                    peerStatus, indicator, selectionIndicatorColor,
                )
            }
        }

        AgoraDropdownMenu(
            containerColor =
                MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 16.dp,
            expanded = showMenu,
            onDismissRequest = { showMenu = false },
            offset = pressOffset
        ) {
            menu { showMenu = false }
        }
    }
}

@Composable
private fun DrawerConversationMenu(
    conversation: ChatConversation,
    menuEnabled: Boolean,
    deleteEnabled: Boolean,
    shared: Boolean,
    dismiss: () -> Unit,
    onPin: () -> Unit,
    onGenerateTitle: () -> Unit,
    onRequestRename: (String, String) -> Unit,
    onRequestDelete: (String) -> Unit,
) {
    AgoraDropdownMenuItem(
        text = { Text(stringResource(if (conversation.isPinned) {
            R.string.unpin_conversation
        } else {
            R.string.pin_conversation
        })) },
        leadingIcon = {
            Icon(
                if (conversation.isPinned) Icons.Outlined.PushPin
                else Icons.Rounded.PushPin,
                contentDescription = null,
            )
        },
        enabled = menuEnabled,
        onClick = {
            dismiss()
            onPin()
        },
    )
    AgoraDropdownMenuItem(
        text = {
            Text(stringResource(R.string.generate_title))
        },
        leadingIcon = {
            Icon(
                Icons.Rounded.Refresh,
                contentDescription = null,
            )
        },
        enabled = menuEnabled,
        onClick = {
            dismiss()
            onGenerateTitle()
        }
    )
    AgoraDropdownMenuItem(
        text = { Text(stringResource(R.string.rename)) },
        leadingIcon = {
            Icon(
                Icons.Rounded.Edit,
                contentDescription = null,
            )
        },
        enabled = menuEnabled,
        onClick = {
            dismiss()
            onRequestRename(
                conversation.id,
                conversation.title,
            )
        }
    )
    AgoraDropdownMenuItem(
        text = {
            Text(
                stringResource(
                    if (shared)
                        R.string.peer_trash_action else R.string.delete,
                ),
                color = if (deleteEnabled) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.error.copy(
                        alpha = 0.5f,
                    )
                },
            )
        },
        leadingIcon = {
            Icon(
                Icons.Rounded.Delete,
                contentDescription = null,
                tint = if (deleteEnabled) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.error.copy(
                        alpha = 0.5f,
                    )
                },
            )
        },
        enabled = deleteEnabled,
        onClick = {
            dismiss()
            onRequestDelete(conversation.id)
        }
    )
}
