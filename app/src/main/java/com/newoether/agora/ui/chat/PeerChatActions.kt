package com.newoether.agora.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.SyncDisabled
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewModelScope
import com.newoether.agora.R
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
    AgoraDropdownMenuItem(
        text = {
            Column {
                Text(stringResource(if (choice.review) R.string.peer_local else R.string.peer_start))
                Text(choice.device, style = MaterialTheme.typography.bodySmall)
            }
        },
        leadingIcon = { Icon(SyncDesktopIcon, null) },
        trailingIcon = { if (choice.enabled && !choice.review) Icon(Icons.Rounded.Check, null) },
        enabled = editable && (choice.available || choice.enabled),
        onClick = {
            draft.select(!choice.enabled, choice.device)
            dismiss()
        },
    )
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
            viewModel.viewModelScope.launch {
                try {
                    if (shared) peer.unshare(id, audience) else peer.share(id, audience)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { viewModel.emitSnackbar(error) }
            }
        },
    )
    if (shared) AgoraDropdownMenuItem(
        text = { Text(stringResource(R.string.peer_details)) },
        leadingIcon = { Icon(Icons.Rounded.Info, null) },
        onClick = { dismiss(); details() },
    )
}
