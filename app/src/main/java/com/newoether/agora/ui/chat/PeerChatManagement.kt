package com.newoether.agora.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.newoether.agora.AgoraApplication
import com.newoether.agora.R
import com.newoether.agora.sync.PeerRecord
import com.newoether.agora.sync.PeerSyncService
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.components.DialogWindowEdgeToEdge
import com.newoether.agora.ui.components.sheetOptionClickable
import com.newoether.agora.ui.motion.MotionAwareModalBottomSheet
import com.newoether.agora.ui.motion.MotionAwareLinearProgressIndicator
import com.newoether.agora.ui.settings.SETTINGS_ITEM_SHEET_PADDING
import com.newoether.agora.ui.settings.SettingsItem
import com.newoether.agora.ui.settings.peerStatus
import com.newoether.agora.viewmodel.ChatViewModel
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class DeleteTarget(val peer: PeerSyncService?, val audience: String?, val record: PeerRecord?) {
    val devices = android.os.Build.MODEL.orEmpty().ifBlank { "Android" } + " · " + peer?.audience
}

internal fun List<PeerRecord>.activeRecord(id: String) = singleOrNull {
    it.conversationId == id && !it.recovery && !it.removed && !it.purged && it.deleted == 0L
}

@Composable
internal fun rememberDeleteTarget(id: String?, failed: () -> Unit): DeleteTarget? {
    val application = LocalContext.current.applicationContext as? AgoraApplication
    if (id == null || application == null) return DeleteTarget(null, null, null)
    return key(id) {
        val resolved by produceState<DeleteTarget?>(null) {
            try {
                value = withContext(Dispatchers.IO) {
                    val peer = application.requireContainer().peerSync
                    val audience = peer.pairId
                    val chat = if (audience == null) null else peer.managedChats().activeRecord(id)
                    check(peer.pairId == audience)
                    DeleteTarget(peer, audience, chat)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed() }
        }
        resolved
    }
}

/** Resolve the durable binding for both top-bar and drawer deletion. Status labels may be stale. */
@Composable
internal fun ConversationDeleteDialog(
    viewModel: ChatViewModel,
    id: String,
    phase: ChatDeleteDialogPhase,
    onConfirm: () -> Unit,
    onTrashed: () -> Unit,
    onDismiss: () -> Unit,
) {
    val unavailable = stringResource(R.string.peer_storage)
    val target = rememberDeleteTarget(id) {
        viewModel.emitSnackbar(unavailable)
        onDismiss()
    } ?: return
    if (target.peer == null || target.record == null) {
        ChatDeleteConfirmDialog(phase, onConfirm, onDismiss)
    } else {
        PeerConfirmation(viewModel, target.peer, target.audience, target.record, "trash", onDismiss, onTrashed)
    }
}

@Composable
internal fun PeerChatDetails(
    viewModel: ChatViewModel,
    peer: PeerSyncService,
    id: String,
    dismiss: () -> Unit,
) = key(id) {
    val audience = remember { peer.pairId }
    val error = stringResource(R.string.peer_unsupported)
    val record by produceState<PeerRecord?>(null) {
        try {
            value = checkNotNull(peer.managedChats().activeRecord(id))
            check(peer.pairId == audience)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            viewModel.emitSnackbar(error)
            dismiss()
        }
    }
    record?.let { PeerRecordSheet(viewModel, peer, it, audience, dismiss) }
}

internal fun PeerRecord.managementActions(): List<String> = when {
    purged -> emptyList()
    recovery -> listOf("recover")
    deleted > 0 && conversationId == null -> emptyList()
    deleted > 0 -> listOf("restore", "purge")
    removed -> listOf("reopen")
    conversationId == null -> emptyList()
    else -> buildList {
        if (other != null) {
            add("keep")
            add("alternate")
        }
        add(if (paused) "resume" else "pause")
        add("copy")
        add("remove")
        add("trash")
    }
}

private fun PeerRecord.isAvailableFor(action: String, latest: PeerRecord): Boolean =
    conversationId == latest.conversationId && action in latest.managementActions() &&
        (action !in listOf("keep", "alternate") || title == latest.title && other == latest.other)

private suspend fun applyAction(
    viewModel: ChatViewModel,
    peer: PeerSyncService,
    audience: String?,
    record: PeerRecord,
    action: String,
) {
    check(audience != null && peer.pairId == audience)
    val current = peer.managedChats().single { it.root == record.root }
    check(record.isAvailableFor(action, current))
    record.conversationId?.let { check(!viewModel.isConversationDeleteLocked(it)) }
    peer.manage(record.root, action, audience)
}

@Composable
private fun PeerConfirmation(
    viewModel: ChatViewModel,
    peer: PeerSyncService,
    audience: String?,
    record: PeerRecord,
    action: String,
    dismiss: () -> Unit,
    complete: () -> Unit,
) {
    var phase by remember { mutableStateOf(ChatDeleteDialogPhase.CONFIRM) }
    val devices = remember { DeleteTarget(peer, audience, record).devices }
    val (title, message, button) = when (action) {
        "trash" -> Triple(R.string.peer_trash_question, R.string.peer_trash_desc, R.string.peer_trash_action)
        "purge" -> Triple(R.string.peer_purge_question, R.string.peer_purge_desc, R.string.peer_purge)
        "remove" -> Triple(R.string.peer_remove_question, R.string.peer_remove_desc, R.string.peer_remove)
        else -> error("Invalid confirmation action")
    }
    ChatDeleteConfirmDialog(
        phase = phase,
        title = stringResource(title),
        message = record.title.ifBlank { stringResource(R.string.new_chat) } + "\n\n" +
            if (action == "remove") stringResource(message) else stringResource(message, devices),
        confirmLabel = stringResource(button),
        onDismiss = { if (phase != ChatDeleteDialogPhase.PENDING) dismiss() },
        onConfirm = {
            if (phase != ChatDeleteDialogPhase.PENDING) {
                phase = ChatDeleteDialogPhase.PENDING
                viewModel.viewModelScope.launch {
                    try {
                        applyAction(viewModel, peer, audience, record, action)
                        complete()
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { phase = ChatDeleteDialogPhase.FAILED }
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeerRecordSheet(
    viewModel: ChatViewModel,
    peer: PeerSyncService,
    record: PeerRecord,
    audience: String?,
    dismiss: () -> Unit,
) = key(record.root) {
    var confirm by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val state by peer.state.collectAsState()
    val id = record.conversationId
    val status = id?.let { peer.chatStatuses.collectAsState().value[it] }
    val last = id?.let { peer.lastConfirmed.collectAsState().value[it] }
    val error = stringResource(R.string.peer_unsupported)
    val haptics = LocalAgoraHaptics.current
    val devices = remember { peer.audience }
    MotionAwareModalBottomSheet(
        onDismissRequest = dismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        DialogWindowEdgeToEdge()
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(record.title.ifBlank { stringResource(R.string.new_chat) },
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (!record.recovery) Text(devices, color = MaterialTheme.colorScheme.primary)
                if (record.deleted > 0) Text(peerTrashExpiry(record.deleted))
                if (record.recovery) record.preview?.let { Text(it) }
                if (!record.removed && !record.recovery && record.deleted == 0L) {
                    Text(stringResource(peerStatus(status ?: "Some chats pending")))
                    if (last != null) Text(stringResource(R.string.peer_confirmed_at, peerDate(last)))
                    if (status == "Sync blocked") Text(error)
                    if (record.other != null) Text(stringResource(R.string.peer_title_conflict))
                }
                if (busy) MotionAwareLinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (state.enabled && !record.paused && !record.recovery && record.deleted == 0L && !record.removed &&
                id != null && status != null && status != "Synced"
            ) {
                PeerOption(Icons.Rounded.Refresh, R.string.retry, busy) { peer.retry(id); dismiss() }
            }
            for (action in record.managementActions()) {
                val (icon, label) = when (action) {
                    "pause" -> Icons.Rounded.Pause to R.string.peer_pause
                    "resume" -> Icons.Rounded.PlayArrow to R.string.peer_resume
                    "copy", "recover" -> Icons.Rounded.ContentCopy to R.string.peer_copy
                    "remove" -> Icons.Rounded.RemoveCircleOutline to R.string.peer_remove
                    "reopen" -> Icons.Rounded.ChatBubbleOutline to R.string.peer_reopen
                    "trash" -> Icons.Rounded.DeleteOutline to R.string.peer_trash_action
                    "purge" -> Icons.Rounded.DeleteForever to R.string.peer_purge
                    "restore" -> Icons.Rounded.Restore to R.string.peer_restore
                    "keep" -> Icons.Rounded.Check to R.string.peer_keep_title
                    "alternate" -> Icons.Rounded.Edit to R.string.peer_other_title
                    else -> error("Unknown sync action")
                }
                val destructive = action in listOf("trash", "purge", "remove")
                val note = when (action) {
                    "keep" -> record.title
                    "alternate" -> record.other
                    "restore" -> stringResource(R.string.peer_restore_desc)
                    else -> null
                }
                PeerOption(icon, label, busy, destructive, note) {
                    if (destructive) confirm = action
                    else if (!busy) {
                        busy = true
                        viewModel.viewModelScope.launch {
                            try {
                                applyAction(viewModel, peer, audience, record, action)
                                dismiss()
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { viewModel.emitSnackbar(error); dismiss() }
                        }
                    }
                }
            }
        }
    }
    confirm?.let { action ->
        PeerConfirmation(viewModel, peer, audience, record, action, { confirm = null }) {
            haptics.destructiveConfirmed()
            dismiss()
        }
    }
}

@Composable
private fun PeerOption(
    icon: ImageVector,
    label: Int,
    busy: Boolean,
    destructive: Boolean = false,
    note: String? = null,
    action: () -> Unit,
) {
    val color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    SettingsItem(
        modifier = Modifier.sheetOptionClickable(enabled = !busy, onClick = action),
        leadingContent = { Icon(icon, null, tint = color) },
        headlineContent = { Text(stringResource(label), color = color) },
        supportingContent = if (note == null) null else ({ Text(note) }),
        startPadding = SETTINGS_ITEM_SHEET_PADDING,
        endPadding = SETTINGS_ITEM_SHEET_PADDING,
    )
}

private fun peerDate(time: Long) =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(time))

@Composable
internal fun peerTrashExpiry(deleted: Long): String =
    stringResource(R.string.peer_trash_until, peerDate(deleted + 30L * 24 * 60 * 60 * 1000))
