package com.newoether.agora.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.newoether.agora.data.ConversationDeletionTarget
import com.newoether.agora.AgoraApplication
import com.newoether.agora.R
import com.newoether.agora.sync.PeerRecord
import com.newoether.agora.sync.PeerSyncService
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.components.DialogWindowEdgeToEdge
import com.newoether.agora.ui.components.sheetOptionClickable
import com.newoether.agora.ui.motion.MotionAwareModalBottomSheet
import com.newoether.agora.ui.motion.MotionAwareLinearProgressIndicator
import com.newoether.agora.ui.settings.SettingsItem
import com.newoether.agora.sync.canRetrySync
import com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator
import com.newoether.agora.ui.settings.peerChatStatus
import com.newoether.agora.ui.settings.peerTint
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
    onConfirm: (ConversationDeletionTarget) -> Unit,
    onTrashed: () -> Unit,
    onDismiss: () -> Unit,
) {
    val unavailable = stringResource(R.string.peer_storage)
    val target = rememberDeleteTarget(id) {
        viewModel.emitSnackbar(unavailable)
        onDismiss()
    } ?: return
    if (target.peer == null || target.record == null) {
        val local by key(id) {
            produceState<ConversationDeletionTarget?>(null) {
                try {
                    value = checkNotNull(viewModel.deletionTarget(id))
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    viewModel.emitSnackbar(unavailable)
                    onDismiss()
                }
            }
        }
        local?.let { confirmed -> ChatDeleteConfirmDialog(phase, { onConfirm(confirmed) }, onDismiss) }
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
) {
    var confirm by remember(record.root, audience) { mutableStateOf<String?>(null) }
    var busy by remember(record.root, audience) { mutableStateOf(false) }
    val state by peer.state.collectAsState()
    val id = record.conversationId
    if (peer.pairId != audience) {
        LaunchedEffect(Unit) { dismiss() }
        return
    }
    val status = when {
        record.paused -> "Paused"
        !state.enabled -> "Device sync paused"
        else -> id?.let { peer.chatStatuses.collectAsState().value[it] }
    }
    val last = id?.let { peer.lastConfirmed.collectAsState().value[it] }
    val error = stringResource(R.string.peer_unsupported)
    val haptics = LocalAgoraHaptics.current
    val devices = remember(audience) { peer.audience }
    MotionAwareModalBottomSheet(
        onDismissRequest = dismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        DialogWindowEdgeToEdge()
        PeerRecordContent(
            record, devices, status, last, busy,
            retry = if (state.enabled && !record.paused && !record.recovery && record.deleted == 0L &&
                !record.removed && id != null && status?.canRetrySync() == true
            ) ({ peer.retry(id) }) else null,
        ) { action, destructive ->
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
    confirm?.let { action ->
        PeerConfirmation(viewModel, peer, audience, record, action, { confirm = null }) {
            haptics.destructiveConfirmed()
            dismiss()
        }
    }
}

@Composable
internal fun PeerRecordContent(
    record: PeerRecord,
    devices: String,
    status: String?,
    last: Long?,
    busy: Boolean,
    retry: (() -> Unit)?,
    onAction: (String, Boolean) -> Unit,
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                record.title.ifBlank { stringResource(R.string.new_chat) },
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            if (!record.recovery || !record.preview.isNullOrBlank()) {
                PeerRecordSummary(record, devices, status, last)
            }
            if (busy) MotionAwareLinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (retry != null) PeerOption(Icons.Rounded.Refresh, R.string.retry, busy, action = retry)
        val actions = record.managementActions()
        val firstDestructive = actions.indexOfFirst { it in destructiveActions }
        actions.forEachIndexed { index, action ->
            if (index == firstDestructive && index > 0) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }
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
            val destructive = action in destructiveActions
            val note = when (action) {
                "keep" -> record.title
                "alternate" -> record.other
                "restore" -> stringResource(R.string.peer_restore_desc)
                else -> null
            }
            PeerOption(icon, label, busy, destructive, note) {
                onAction(action, destructive)
            }
        }
    }
}

private val destructiveActions = setOf("remove", "trash", "purge")

@Composable
private fun PeerRecordSummary(record: PeerRecord, devices: String, status: String?, last: Long?) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val active = !record.removed && record.deleted == 0L
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainerHigh,
        contentColor = colors.onSurfaceVariant,
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (record.recovery) {
                Text(record.preview.orEmpty(), style = type.bodyMedium)
                return@Column
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Computer, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(devices, style = type.titleSmall, color = colors.onSurface)
                }
                if (active) {
                    val tint = peerTint(status, highlightSuccess = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (status == "Synced") {
                            Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = tint)
                            Spacer(Modifier.width(4.dp))
                        } else if (status == "Syncing" || status == "Transferring attachments") {
                            MotionAwareCircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(stringResource(peerChatStatus(status)), style = type.labelLarge, color = tint)
                    }
                }
            }
            if (record.deleted > 0) Text(peerTrashExpiry(record), style = type.bodyMedium)
            if (active) {
                if (last != null) Text(stringResource(R.string.peer_confirmed_at, peerDate(last)), style = type.bodyMedium)
                if (status == "Sync blocked") Text(stringResource(R.string.peer_unsupported), style = type.bodyMedium)
                if (record.other != null) Text(stringResource(R.string.peer_title_conflict), style = type.bodyMedium)
            }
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
    val colors = MaterialTheme.colorScheme
    SettingsItem(
        modifier = Modifier.sheetOptionClickable(enabled = !busy, onClick = action),
        leadingContent = {
            Icon(icon, null, Modifier.size(22.dp), tint = if (destructive) colors.error else colors.onSurfaceVariant)
        },
        headlineContent = { Text(stringResource(label), color = if (destructive) colors.error else colors.onSurface) },
        supportingContent = if (note == null) null else ({ Text(note) }),
    )
}

private fun peerDate(time: Long) =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(time))

@Composable
internal fun peerTrashExpiry(record: PeerRecord): String =
    if (record.clockHold) stringResource(R.string.peer_trash_clock_hold)
    else stringResource(R.string.peer_trash_until, peerDate(record.deleted + 30L * 24 * 60 * 60 * 1000))
