package com.newoether.agora.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Switch
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.SyncDisabled
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.lifecycle.viewModelScope
import com.newoether.agora.R
import com.newoether.agora.model.ChatConversation
import com.newoether.agora.sync.PeerSyncService
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.icons.SyncDesktopIcon
import com.newoether.agora.viewmodel.ChatViewModel
import com.newoether.agora.viewmodel.PeerNewChatScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun NewChatSyncItem(draft: PeerNewChatScope, editable: Boolean, dismiss: () -> Unit) {
    val choice = draft.state.collectAsState().value ?: return
    ChatSyncItem(
        device = choice.device,
        checked = choice.enabled && !choice.review,
        enabled = editable && (choice.available || choice.enabled),
        label = if (choice.review) R.string.peer_local else R.string.peer_start,
    ) {
        draft.select(!choice.enabled, choice.device)
        dismiss()
    }
}

@Composable
internal fun ChatSyncItem(
    device: String,
    checked: Boolean,
    enabled: Boolean,
    label: Int = R.string.peer_start,
    onClick: () -> Unit,
) {
    AgoraDropdownMenuItem(
        modifier = Modifier.semantics { toggleableState = ToggleableState(checked) },
        text = {
            Column {
                Text(stringResource(label))
                Text(device, style = MaterialTheme.typography.bodySmall)
            }
        },
        leadingIcon = { Icon(SyncDesktopIcon, null) },
        trailingIcon = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        enabled = enabled,
        onClick = onClick,
    )
}

internal data class ExistingChatSync(val id: String, val device: String, val shared: Boolean, val toggle: () -> Unit)

@Composable
internal fun existingChatSync(viewModel: ChatViewModel, chat: ChatConversation?): ExistingChatSync? {
    if (chat == null || chat.origin != "user" || chat.parentConversationId != null || chat.taskId != null) return null
    val peer = rememberDrawerPeer(true) ?: return null
    if (!peer.state.collectAsState().value.paired) return null
    val pair = peer.pairId ?: return null
    val id = chat.id
    val shared = id in peer.chatStatuses.collectAsState().value
    val error = stringResource(R.string.peer_unsupported)
    return ExistingChatSync(id, peer.audience, shared) {
        changeChatSync(viewModel, peer, id, shared, pair, error)
    }
}

private fun changeChatSync(
    viewModel: ChatViewModel,
    peer: PeerSyncService,
    id: String,
    shared: Boolean,
    audience: String?,
    error: String,
) {
    viewModel.viewModelScope.launch {
        try {
            if (shared) peer.unshare(id, audience) else peer.share(id, audience)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { viewModel.emitSnackbar(error) }
    }
}

@Composable
internal fun DrawerPeerActions(
    viewModel: ChatViewModel,
    peer: PeerSyncService,
    id: String,
    shared: Boolean,
    enabled: Boolean,
    details: () -> Unit,
    dismiss: () -> Unit,
) {
    val error = stringResource(R.string.peer_unsupported)
    val audience = peer.pairId
    AgoraDropdownMenuItem(
        text = { Text(stringResource(if (shared) R.string.peer_stop else R.string.peer_start)) },
        leadingIcon = { Icon(if (shared) Icons.Rounded.SyncDisabled else SyncDesktopIcon, null) },
        enabled = enabled,
        onClick = {
            dismiss()
            changeChatSync(viewModel, peer, id, shared, audience, error)
        },
    )
    if (shared) AgoraDropdownMenuItem(
        text = { Text(stringResource(R.string.peer_details)) },
        leadingIcon = { Icon(Icons.Rounded.Info, null) },
        onClick = { dismiss(); details() },
    )
}
