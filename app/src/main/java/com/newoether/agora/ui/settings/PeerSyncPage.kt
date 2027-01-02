package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.model.ChatConversation
import com.newoether.agora.sync.PeerRecord
import com.newoether.agora.sync.PeerSyncService
import com.newoether.agora.sync.isBlockedSync
import com.newoether.agora.ui.chat.ChatDeleteConfirmDialog
import com.newoether.agora.ui.chat.ChatDeleteDialogPhase
import com.newoether.agora.ui.common.LocalSnackbarMessage
import com.newoether.agora.ui.motion.IdentityLabelCrossfade
import com.newoether.agora.ui.theme.MonoFamily
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PeerSyncPage(
    peer: PeerSyncService,
    chatList: StateFlow<List<ChatConversation>?>,
    recordSheet: @Composable (PeerRecord, String?, () -> Unit) -> Unit,
    onBack: () -> Unit,
) {
    val emitSnackbar = LocalSnackbarMessage.current
    val state by peer.state.collectAsState()
    var forget by remember { mutableStateOf(false) }
    val unavailable = stringResource(R.string.peer_storage)
    PeerChatList(chatList, recordSheet, peer, state.paired, onBack) {
        SettingsGroupColumn {
            SettingsGroup(
                title = stringResource(R.string.remote_devices),
                items = buildList {
                    add {
                        SettingsItem(
                            headlineContent = {
                                Text(android.os.Build.MODEL.ifBlank { "Android" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            supportingContent = {
                                val label = stringResource(R.string.peer_local)
                                val detail = if (!state.paired && state.status != "Off") {
                                    stringResource(peerStatus(state.status))
                                } else peer.phoneTag
                                Text(detail?.let { "$label · $it" } ?: label)
                            },
                            leadingContent = { PeerIcon(Icons.Rounded.PhoneAndroid) },
                        )
                    }
                    if (state.paired) add {
                        PairedDesktopRow(
                            peer.desktopAddress, state.enabled, state.status,
                            onToggle = { if (it) peer.resume() else peer.stop() },
                            onForget = { forget = true },
                            device = peer.audience,
                        )
                    }
                    if (!state.paired && state.enabled) add {
                        SettingsItem(
                            modifier = Modifier.clickable { peer.stop() },
                            headlineContent = { Text(stringResource(R.string.cancel)) },
                            supportingContent = { Text(stringResource(R.string.peer_cancel)) },
                            leadingContent = { PeerIcon(Icons.Rounded.Close) },
                        )
                    }
                },
            )
            val audience = peer.pairId
            if (state.paired && audience != null) {
                val autoFor by peer.newChatsFor.collectAsState()
                val auto = autoFor == audience
                SettingsGroup(stringResource(R.string.peer_preferences), items = listOf({
                    SettingsItem(
                        modifier = Modifier.toggleable(auto, role = Role.Switch) { peer.setNewChats(it, audience) },
                        headlineContent = { Text(stringResource(R.string.peer_new_chats)) },
                        supportingContent = { Text(stringResource(R.string.peer_new_desc)) },
                        leadingContent = { PeerIcon(com.newoether.agora.ui.icons.SyncDesktopIcon) },
                        trailingContent = { Switch(checked = auto, onCheckedChange = null) },
                    )
                }))
            }
            if (state.paired && audience != null) LibrarySettings(peer, audience)
            val code = state.comparison
            if (code != null) {
                SettingsGroup(stringResource(R.string.peer_verify), items = listOf({
                    SettingsItem(
                        headlineContent = {
                            SelectionContainer { Text(code, fontFamily = MonoFamily, style = MaterialTheme.typography.titleMedium) }
                        },
                        supportingContent = { Text(stringResource(R.string.peer_compare)) },
                        leadingContent = { PeerIcon(Icons.Rounded.Fingerprint) },
                    )
                }))
            } else if (!state.paired && !state.enabled) PeerJoin(peer)
        }
        if (forget && state.paired) {
            val audience = remember { peer.pairId }
            AlertDialog(
                onDismissRequest = { forget = false },
                title = { Text(stringResource(R.string.peer_forget_title), fontWeight = FontWeight.Bold) },
                text = { Text(stringResource(if (audience == null) R.string.peer_retained else R.string.peer_forget_local)) },
                confirmButton = {
                    TextButton(onClick = {
                        forget = false
                        if (peer.pairId == audience) peer.forget(audience) else emitSnackbar(unavailable)
                    }) {
                        Text(stringResource(R.string.peer_forget), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { forget = false }) { Text(stringResource(R.string.cancel)) }
                },
            )
        }
    }
}

@Composable
internal fun PairedDesktopRow(
    address: String?,
    enabled: Boolean,
    status: String,
    onToggle: (Boolean) -> Unit,
    onForget: () -> Unit,
    device: String = "Windows",
) {
    SettingsItem(
        modifier = Modifier.toggleable(enabled, role = Role.Switch, onValueChange = onToggle),
        headlineContent = { Text(device) },
        supportingContent = {
            IdentityLabelCrossfade(peerStatus(status)) {
                val label = stringResource(it)
                Text(if (address == null) label else "$label · $address", color = peerTint(status))
            }
        },
        leadingContent = { PeerIcon(Icons.Rounded.Computer) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onForget) {
                    Icon(Icons.Rounded.LinkOff, stringResource(R.string.peer_forget))
                }
                Switch(checked = enabled, onCheckedChange = null)
            }
        },
    )
}

@Composable
private fun PeerIcon(icon: ImageVector) = Icon(icon, null, tint = MaterialTheme.colorScheme.primary)

@Composable
private fun PeerJoin(peer: PeerSyncService) {
    val emitSnackbar = LocalSnackbarMessage.current
    var revealed by com.newoether.agora.ui.components.rememberSecretVisible()
    var invitation by remember { mutableStateOf("") }
    val invalid = stringResource(R.string.peer_invalid)
    val host = remember(invitation) { if (invitation.isBlank()) null else peer.destination(invitation) }
    SettingsGroup(stringResource(R.string.peer_pair), items = listOf(
        {
            PairingScanItem(true, stringResource(R.string.tc_scan), { emitSnackbar(it) }) {
                if (it.startsWith("agora-pair-v1.") || it.startsWith("agora-pair-v2.")) {
                    revealed = false
                    invitation = it
                } else emitSnackbar(invalid)
            }
        },
        {
            SettingsIconContent(Icons.Rounded.Link) {
                Text(
                    stringResource(R.string.peer_invite),
                    modifier = Modifier.settingsHeading(),
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.peer_expiry),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = invitation,
                    visualTransformation = com.newoether.agora.ui.components.secretVisualTransformation(revealed),
                    trailingIcon = {
                        com.newoether.agora.ui.components.SecretVisibilityToggle(revealed) { revealed = !revealed }
                    },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Password
                    ),
                    onValueChange = { invitation = it.trim().take(4096) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    textStyle = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    isError = invitation.isNotEmpty() && host == null,
                    supportingText = if (invitation.isEmpty()) null else {
                        { Text(host ?: stringResource(R.string.peer_invalid)) }
                    },
                )
                if (host != null) Button(onClick = { peer.join(invitation) }) {
                    Text(stringResource(R.string.peer_pair))
                }
            }
        },
    ))
}

internal enum class PeerSharing { LOCAL, FULL }

internal data class PeerShares(val active: Set<String>) {
    fun mode(id: String): PeerSharing = when (id) {
        in active -> PeerSharing.FULL
        else -> PeerSharing.LOCAL
    }
}

@Composable
private fun PeerChatList(
    chatList: StateFlow<List<ChatConversation>?>,
    recordSheet: @Composable (PeerRecord, String?, () -> Unit) -> Unit,
    peer: PeerSyncService,
    paired: Boolean,
    onBack: () -> Unit,
    header: @Composable () -> Unit,
) {
    val emitSnackbar = LocalSnackbarMessage.current
    val conversations by chatList.collectAsState()
    val audience = peer.pairId
    val statuses = peer.chatStatuses.collectAsState()
    val error = stringResource(R.string.peer_unsupported)
    val unavailable = stringResource(R.string.peer_storage)
    var generation by remember { mutableIntStateOf(0) }
    val busy = remember { mutableStateMapOf<String, Boolean>() }
    val scope = rememberCoroutineScope()
    var shares by remember(paired, audience) { mutableStateOf<PeerShares?>(null) }
    var records by remember(paired, audience) { mutableStateOf<List<PeerRecord>>(emptyList()) }
    var pending by remember(paired, audience) { mutableStateOf<Set<String>>(emptySet()) }
    var details by remember(paired, audience) { mutableStateOf<PeerRecord?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(peer, paired) {
        if (paired) peer.historyChanges.collect { generation++ }
    }
    LaunchedEffect(peer, paired, audience, generation) {
        try {
            if (paired && audience != null) {
                val loaded = peer.managedChats()
                val active = peer.shared().keys.toSet()
                if (peer.pairId == audience) {
                    shares = PeerShares(active)
                    records = loaded
                    pending = loaded.filter { !it.recovery && peer.lifecyclePending(it.root) }.map { it.root }.toSet()
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { emitSnackbar(unavailable) }
        finally { refreshing = false }
    }
    details?.let { record ->
        // A remote delete or restore invalidates the actions in an already open sheet.
        val latest = records.singleOrNull { it.root == record.root && it.recovery == record.recovery }
        if (latest == null || latest.purged || latest.deleted != record.deleted ||
            latest.removed != record.removed || latest.conversationId != record.conversationId
        ) LaunchedEffect(record) { details = null }
        else recordSheet(latest, audience) {
            details = null
            generation++
        }
    }
    var emptyRequest by remember(paired, audience) { mutableStateOf<List<PeerRecord>?>(null) }
    emptyRequest?.let { snapshot ->
        var phase by remember { mutableStateOf(ChatDeleteDialogPhase.CONFIRM) }
        val devices = android.os.Build.MODEL.ifBlank { "Android" } + " · " + peer.audience
        ChatDeleteConfirmDialog(
            phase = phase,
            title = stringResource(R.string.peer_empty_trash) + " · " + snapshot.size,
            message = stringResource(R.string.peer_empty_desc) + "\n\n" + devices,
            confirmLabel = stringResource(R.string.peer_purge),
            onDismiss = { if (phase != ChatDeleteDialogPhase.PENDING) emptyRequest = null },
            onConfirm = {
                if (phase != ChatDeleteDialogPhase.PENDING) {
                    phase = ChatDeleteDialogPhase.PENDING
                    scope.launch {
                        try {
                            peer.emptyTrash(checkNotNull(audience), snapshot)
                            emptyRequest = null
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { phase = ChatDeleteDialogPhase.FAILED }
                        finally { generation++ }
                    }
                }
            },
        )
    }
    PeerChatContent(
        conversations = conversations,
        paired = paired,
        shares = shares,
        statuses = statuses,
        listState = rememberSettingsLazyListState(),
        refreshing = refreshing,
        onRefresh = { user -> refreshing = user; generation++ },
        onBack = onBack,
        management = PeerManagement(
            records = records,
            pending = pending,
            onDetails = { details = it },
            onEmptyTrash = { emptyRequest = it },
        ),
        onChange = { id, share ->
            if (busy[id] != true && peer.state.value.paired) {
                busy[id] = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            peer.setChatSync(id, share, audience)
                        }
                        generation++
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { emitSnackbar(error) }
                    finally { busy.remove(id) }
                }
            }
        },
        header = header,
    )
}

internal class PeerManagement(
    val records: List<PeerRecord> = emptyList(),
    val pending: Set<String> = emptySet(),
    val onDetails: (PeerRecord) -> Unit = {},
    val onEmptyTrash: (List<PeerRecord>) -> Unit = {},
)

@Composable
internal fun PeerChatContent(
    conversations: List<ChatConversation>?,
    paired: Boolean,
    shares: PeerShares?,
    statuses: State<Map<String, String>>,
    listState: LazyListState,
    refreshing: Boolean,
    onRefresh: (Boolean) -> Unit,
    onBack: () -> Unit,
    onChange: (String, Boolean) -> Unit,
    management: PeerManagement,
    header: @Composable () -> Unit,
) {
    val records = management.records
    val pending = management.pending
    val onDetails = management.onDetails
    val onEmptyTrash = management.onEmptyTrash
    var query by remember(paired) { mutableStateOf("") }
    var sharedOnly by remember(paired) { mutableStateOf(false) }
    val latestRefresh by rememberUpdatedState(onRefresh)
    LaunchedEffect(listState, paired) {
        if (paired) snapshotFlow { listState.canScrollBackward && !listState.canScrollForward }
            .collect { atEnd -> if (atEnd) latestRefresh(false) }
    }
    val sharedCount = remember(conversations, shares) {
        conversations.orEmpty().count { it.parentConversationId == null && shares?.active?.contains(it.id) == true }
    }
    val chats = remember(conversations, query, paired, shares, sharedOnly) {
        val filter = query.trim()
        if (!paired) emptyList() else conversations.orEmpty().filter {
            it.parentConversationId == null &&
                (!sharedOnly || shares?.active?.contains(it.id) == true) &&
                (it.id.contains(filter, true) || it.title.contains(filter, true))
        }
    }
    val active = remember(records) {
        records.filter { it.conversationId != null && !it.removed && !it.recovery && !it.purged && it.deleted == 0L }
            .associateBy { it.conversationId }
    }
    val sections = remember(records) { peerSections(records) }
    CollapsingSettingsLazyScaffold(
        title = stringResource(R.string.peer_title),
        onBack = onBack,
        listState = listState,
        refreshing = refreshing,
        onRefresh = if (paired) ({ onRefresh(true) }) else null,
    ) {
        item(key = "sync_header") { header() }
        if (!paired) return@CollapsingSettingsLazyScaffold
        peerManagementGroups(sections, pending, onDetails, onEmptyTrash)
        item(key = "sync_conversations") {
            Spacer(Modifier.height(24.dp))
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                SettingsGroupLabel(stringResource(R.string.conversations))
                SettingsSelectionPill(
                    label = stringResource(R.string.peer_shared_only) + " · " + sharedCount,
                    selected = sharedOnly,
                    enabled = shares != null && (sharedOnly || sharedCount > 0),
                    onClick = { sharedOnly = !sharedOnly },
                    modifier = Modifier.padding(end = 8.dp),
                )
            }
        }
        item(key = "sync_search") {
            SettingsGroupRow(0, if (shares == null) 1 else 2) {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        leadingIcon = { Icon(Icons.Rounded.Search, null) },
                        trailingIcon = if (query.isEmpty()) null else {
                            {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Rounded.Clear, stringResource(R.string.clear_search))
                                }
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent,
                            disabledBorderColor = Color.Transparent,
                        ),
                        placeholder = { Text(stringResource(R.string.search_hint)) },
                    )
                }
            }
        }
        val bindings = shares ?: return@CollapsingSettingsLazyScaffold
        if (chats.isEmpty()) item(key = "sync_empty") {
            SettingsGroupRow(1, 2) {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.conversations)) },
                    supportingContent = { Text(stringResource(R.string.tool_listed_no_conversations)) },
                    leadingContent = { Icon(Icons.Rounded.ChatBubbleOutline, null) },
                )
            }
        }
        itemsIndexed(chats, key = { _, chat -> "chat:" + chat.id }) { index, chat ->
            val mode = bindings.mode(chat.id)
            SettingsGroupRow(index + 1, chats.size + 1) {
                val record = active[chat.id]
                val status = when {
                    record?.paused == true -> "Paused"
                    record != null && statuses.value[chat.id] == "Paused" -> "Device sync paused"
                    record?.root in pending && statuses.value[chat.id] == "Synced" -> "Some chats pending"
                    else -> statuses.value[chat.id]
                }
                PeerChatRow(chat, mode, status, record?.paused == true, record?.let { { onDetails(it) } }) {
                    if (shares.mode(chat.id) == mode) onChange(chat.id, mode == PeerSharing.LOCAL || record?.paused == true)
                }
            }
        }
    }
}

@Composable
private fun PeerChatRow(
    chat: ChatConversation,
    mode: PeerSharing,
    status: String?,
    paused: Boolean,
    onDetails: (() -> Unit)?,
    onToggle: () -> Unit,
) {
    val shared = mode != PeerSharing.LOCAL
    val enabled = shared && !paused
    val action = Modifier.toggleable(enabled, role = Role.Switch) { onToggle() }
    SettingsItem(
        modifier = action,
        headlineContent = {
            Text(chat.title.ifBlank { stringResource(R.string.new_chat) }, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            val current = status.takeIf { shared }
            val label = when {
                !shared -> stringResource(R.string.peer_local)
                current == "Synced" -> stringResource(R.string.peer_full) + " · " + stringResource(R.string.peer_synced)
                else -> stringResource(peerChatStatus(current))
            }
            IdentityLabelCrossfade(label) {
                Text(it, color = peerTint(current), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        leadingContent = { Icon(Icons.Rounded.ChatBubbleOutline, null) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (shared && onDetails != null) {
                    IconButton(onClick = onDetails) {
                        Icon(
                            Icons.Rounded.Info, stringResource(R.string.peer_details),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        )
                    }
                }
                Switch(checked = enabled, onCheckedChange = null)
            }
        },
    )
}

internal fun peerChatStatus(status: String?) =
    if (status.isNullOrBlank() || status == "Some chats pending") R.string.peer_pending_chat else peerStatus(status)

@Composable
internal fun peerTint(status: String?, highlightSuccess: Boolean = false): Color {
    val colors = MaterialTheme.colorScheme
    return when {
        status == "Generation active" -> colors.onSurfaceVariant
        status?.isBlockedSync() == true || status == "Connection failed" || status == "Storage unavailable" -> colors.error
        status == "Syncing" || status == "Transferring attachments" || status == "Connecting" ||
            (highlightSuccess && status == "Synced") -> colors.primary
        else -> colors.onSurfaceVariant
    }
}

internal fun peerStatus(status: String) = when (status) {
    "Update both devices to sync" -> R.string.peer_upgrade_required
    "Off" -> R.string.peer_off
    "Waiting for phone" -> R.string.peer_phone
    "Verify code" -> R.string.peer_verify
    "Connecting" -> R.string.peer_connecting
    "Waiting for desktop" -> R.string.peer_wait
    "Paired" -> R.string.peer_paired
    "Synced" -> R.string.peer_synced
    "Paused" -> R.string.peer_paused
    "Device sync paused" -> R.string.peer_device_paused
    "Some chats pending" -> R.string.peer_pending
    "Transferring attachments" -> R.string.peer_transferring
    "Syncing" -> R.string.peer_syncing
    "Generation active" -> R.string.peer_generation_active
    "Missing attachment" -> R.string.peer_missing_attachment
    "History limit" -> R.string.peer_history_limit
    "Unsupported history" -> R.string.peer_invalid_history
    "Peer not sharing" -> R.string.peer_check_sharing
    "Peer rejected" -> R.string.peer_check_remote
    "Sync blocked" -> R.string.peer_blocked
    "Pairing failed" -> R.string.peer_failed
    "Pairing expired" -> R.string.peer_expired
    "Storage unavailable" -> R.string.peer_storage
    "TLS 1.3 required" -> R.string.peer_tls
    else -> R.string.peer_connection
}
