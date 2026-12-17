package com.newoether.agora.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.SyncDisabled
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.newoether.agora.R
import com.newoether.agora.sync.PeerSyncService
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.icons.SyncDesktopIcon
import com.newoether.agora.ui.settings.peerStatus
import com.newoether.agora.viewmodel.ChatViewModel
import com.newoether.agora.viewmodel.PeerNewChatScope
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun NewChatAudience(draft: PeerNewChatScope) {
    val choice = draft.state.collectAsState().value ?: return
    Text(
        when {
            choice.review -> stringResource(R.string.peer_review)
            choice.enabled -> choice.device
            else -> stringResource(R.string.peer_local)
        },
        style = MaterialTheme.typography.labelMedium,
        color = if (choice.review) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = 144.dp),
    )
}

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

@Composable
internal fun PeerChatDetails(peer: PeerSyncService, id: String, dismiss: () -> Unit) {
    val state by peer.state.collectAsState()
    val status = peer.chatStatuses.collectAsState().value[id]
    val last = peer.lastConfirmed.collectAsState().value[id]
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.peer_details)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(peer.audience, color = MaterialTheme.colorScheme.primary)
                Text(stringResource(if (status == null) R.string.peer_local else peerStatus(status)))
                if (last != null) Text(stringResource(R.string.peer_confirmed_at,
                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(last))))
                if (status == "Sync blocked") Text(stringResource(R.string.peer_unsupported))
            }
        },
        confirmButton = {
            TextButton(onClick = dismiss) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = {
            if (state.enabled && status != null && status != "Synced") {
                TextButton(onClick = { peer.retry(id); dismiss() }) { Text(stringResource(R.string.retry)) }
            }
        },
    )
}
