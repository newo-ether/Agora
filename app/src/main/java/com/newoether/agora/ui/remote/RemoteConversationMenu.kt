package com.newoether.agora.ui.remote

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import com.newoether.agora.R
import com.newoether.agora.remote.*
import com.newoether.agora.ui.chat.*
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import kotlinx.coroutines.launch

private data class PathFork(val row: String, val grant: RemoteMessageActions)

@Composable
internal fun remoteConversationMenu(
    state: RemoteState, vm: RemoteViewModel, available: Boolean,
    interaction: ConversationInteractionProjection, onPrompt: () -> Unit, clearFocus: () -> Unit,
): @Composable ColumnScope.(() -> Unit) -> Unit {
    val owner = state.accessOwner.orEmpty()
    val session = state.session
    val haptics = LocalAgoraHaptics.current
    val ready = available && !interaction.shareSelectionActive
    val managed = !state.isDraft && state.verifiedSessionAccess && state.controls.messageActions
    val row = state.messageGroups.lastOrNull()
    val path = row?.actionGrant()?.takeIf { managed && it.forkConversation }?.let { PathFork(row.stub.id, it) }
    var fork by remember(owner) { mutableStateOf<PathFork?>(null) }
    var busy by remember(owner) { mutableStateOf(false) }
    var renaming by remember(owner, session?.title) { mutableStateOf(false) }
    val renameAllowed = ready && state.canRenameCurrent
    LaunchedEffect(ready, path, busy, renameAllowed) {
        if (!busy && (!ready || path != fork)) fork = null
        if (!renameAllowed) renaming = false
    }
    if (renaming && session != null && renameAllowed) {
        ChatRenameDialog(
            initialName = session.title,
            initialDisplayName = session.displayTitle(stringResource(R.string.new_chat)),
            onDismiss = { renaming = false },
            onSave = {
                if (vm.state.value.session?.title == session.title) vm.renameCurrent(owner, it)
                renaming = false
            },
        )
    }
    fork?.let { target ->
        ChatForkConfirmDialog(fromMessage = false, pending = busy, onDismiss = { fork = null }, onConfirm = {
            if (!busy && ready && target == path) {
                busy = vm.messageAction(owner, target.row, target.grant, "forkConversation") {
                    if (it) haptics.confirm()
                    busy = false
                    fork = null
                }
                if (!busy) fork = null
            }
        })
    }
    return { dismiss ->
        ConversationMenuItems(
            search = ChatMenuAction(ready) { dismiss(); interaction.activateSearch() },
            prompt = if (state.composer?.systemPromptId != null)
                ChatMenuAction(ready && state.canEditSystemPrompt) { dismiss(); onPrompt() } else null,
            fork = path?.let { target ->
                ChatMenuAction(ready && !busy && state.admitsMessageAction(owner, target.row, target.grant)) {
                    dismiss()
                    fork = target
                }
            },
            share = if (managed) ChatMenuAction(ready && state.canShareCurrent) {
                dismiss()
                clearFocus()
                interaction.activateShareSelection()
            } else null,
            rename = if (managed && state.capabilities.rename)
                ChatMenuAction(renameAllowed) { dismiss(); renaming = true } else null,
        )
    }
}

@Composable
internal fun BoxScope.RemoteShareOverlay(
    state: RemoteState, vm: RemoteViewModel, active: Boolean,
    interaction: ConversationInteractionProjection, bottom: Dp,
) {
    val context = LocalContext.current
    val haptics = LocalAgoraHaptics.current
    val usable = active && state.canShareCurrent
    val selecting = interaction.shareSelectionActive
    val scope = key(state.accessOwner, usable) { rememberCoroutineScope() }
    val owner = remember(selecting) { state.accessOwner }
    LaunchedEffect(selecting, owner, state.accessOwner, usable) {
        if (selecting && (!usable || owner != state.accessOwner)) interaction.dismissShareSelection()
    }
    BackHandler(active && selecting) { interaction.dismissShareSelection() }
    ChatSelectionOverlay(
        selecting && usable && owner == state.accessOwner, LocalAgoraMotionPolicy.current, bottom,
        interaction.selectableShareMessageIds, interaction.selectedShareMessageIds, interaction, haptics,
    ) { ids ->
        scope.launch {
            shareRemoteText(context) { RemoteShareSelection(state, ids).text(vm) }
        }
    }
}
