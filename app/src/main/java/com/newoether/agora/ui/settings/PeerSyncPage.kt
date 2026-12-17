package com.newoether.agora.ui.settings

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.newoether.agora.AgoraApplication
import com.newoether.agora.R
import com.newoether.agora.model.ChatConversation
import com.newoether.agora.sync.PeerSyncService
import com.newoether.agora.ui.motion.IdentityLabelCrossfade
import com.newoether.agora.ui.theme.MonoFamily
import com.newoether.agora.viewmodel.ChatViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PeerSyncPage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val service by produceState<PeerSyncService?>(null, context) {
        value = withContext(Dispatchers.IO) {
            (context.applicationContext as AgoraApplication).requireContainer().peerSync
        }
    }
    val peer = service ?: return
    val state by peer.state.collectAsState()
    var forget by remember { mutableStateOf(false) }
    PeerChatList(viewModel, peer, state.paired, onBack) {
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
            } else if (!state.paired && !state.enabled) PeerJoin(viewModel, peer)
        }
        if (forget && state.paired) {
            AlertDialog(
                onDismissRequest = { forget = false },
                title = { Text(stringResource(R.string.peer_forget_title), fontWeight = FontWeight.Bold) },
                text = { Text(stringResource(R.string.peer_retained)) },
                confirmButton = {
                    TextButton(onClick = { forget = false; peer.forget() }) {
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
) {
    SettingsItem(
        modifier = Modifier.toggleable(enabled, role = Role.Switch, onValueChange = onToggle),
        headlineContent = { Text("Windows") },
        supportingContent = {
            IdentityLabelCrossfade(peerStatus(status)) {
                val label = stringResource(it)
                Text(if (address == null) label else "$label · $address")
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
private fun PeerJoin(viewModel: ChatViewModel, peer: PeerSyncService) {
    var invitation by remember { mutableStateOf("") }
    var scan by remember { mutableStateOf(false) }
    val denied = stringResource(R.string.voice_chat_camera_permission_denied)
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scan = true else viewModel.emitSnackbar(denied)
    }
    val host = remember(invitation) { if (invitation.isBlank()) null else peer.destination(invitation) }
    SettingsGroup(stringResource(R.string.peer_pair), items = listOf(
        {
            SettingsItem(
                modifier = Modifier.clickable { request.launch(Manifest.permission.CAMERA) },
                leadingContent = { PeerIcon(Icons.Rounded.QrCodeScanner) },
                headlineContent = { Text(stringResource(R.string.peer_scan)) },
                supportingContent = { Text(stringResource(R.string.peer_lan)) },
            )
        },
        {
            SettingsIconContent(Icons.Rounded.Link) {
                Text(
                    stringResource(R.string.peer_invite),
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
    if (scan) {
        PeerScanner(
            onDismiss = { scan = false },
            onFailure = { scan = false; viewModel.emitSnackbar(denied) },
            onCode = { invitation = it; scan = false },
        )
    }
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
    viewModel: ChatViewModel,
    peer: PeerSyncService,
    paired: Boolean,
    onBack: () -> Unit,
    header: @Composable () -> Unit,
) {
    val conversations by viewModel.conversations.collectAsState()
    val audience = peer.pairId
    val statuses = peer.chatStatuses.collectAsState()
    val error = stringResource(R.string.peer_unsupported)
    val unavailable = stringResource(R.string.peer_storage)
    var generation by remember { mutableIntStateOf(0) }
    val busy = remember { mutableStateMapOf<String, Boolean>() }
    val scope = rememberCoroutineScope()
    var shares by remember(paired, audience) { mutableStateOf<PeerShares?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(peer, paired) {
        if (paired) peer.historyChanges.collect { generation++ }
    }
    LaunchedEffect(peer, paired, audience, generation) {
        try {
            if (paired) shares = withContext(Dispatchers.IO) {
                PeerShares(peer.shared().keys.toSet())
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { viewModel.emitSnackbar(unavailable) }
        finally { refreshing = false }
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
        onChange = { id, share ->
            if (busy[id] != true && peer.state.value.paired) {
                busy[id] = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            if (share) peer.share(id, audience) else peer.unshare(id, audience)
                        }
                        generation++
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { viewModel.emitSnackbar(error) }
                    finally { busy.remove(id) }
                }
            }
        },
        header = header,
    )
}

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
    header: @Composable () -> Unit,
) {
    var query by remember(paired) { mutableStateOf("") }
    val latestRefresh by rememberUpdatedState(onRefresh)
    LaunchedEffect(listState, paired) {
        if (paired) snapshotFlow { listState.canScrollBackward && !listState.canScrollForward }
            .collect { atEnd -> if (atEnd) latestRefresh(false) }
    }
    val chats = remember(conversations, query, paired) {
        val filter = query.trim()
        if (!paired) emptyList() else conversations.orEmpty().filter {
            it.parentConversationId == null &&
                (it.id.contains(filter, true) || it.title.contains(filter, true))
        }
    }
    CollapsingSettingsLazyScaffold(
        title = stringResource(R.string.peer_title),
        onBack = onBack,
        listState = listState,
        refreshing = refreshing,
        onRefresh = if (paired) ({ onRefresh(true) }) else null,
    ) {
        item(key = "sync_header") { header() }
        if (!paired) return@CollapsingSettingsLazyScaffold
        item(key = "sync_conversations") {
            Spacer(Modifier.height(24.dp))
            SettingsGroupLabel(stringResource(R.string.conversations))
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
                    leadingContent = { PeerIcon(Icons.AutoMirrored.Rounded.Chat) },
                )
            }
        }
        itemsIndexed(chats, key = { _, chat -> "chat:" + chat.id }) { index, chat ->
            val mode = bindings.mode(chat.id)
            SettingsGroupRow(index + 1, chats.size + 1) {
                PeerChatRow(chat, mode, statuses.value[chat.id]) {
                    if (shares.mode(chat.id) == mode) onChange(chat.id, mode == PeerSharing.LOCAL)
                }
            }
        }
    }
}

@Composable
private fun PeerChatRow(chat: ChatConversation, mode: PeerSharing, status: String?, onToggle: () -> Unit) {
    val enabled = mode != PeerSharing.LOCAL
    val action = Modifier.toggleable(enabled, role = Role.Switch) { onToggle() }
    SettingsItem(
        modifier = action,
        headlineContent = {
            Text(chat.title.ifBlank { stringResource(R.string.new_chat) }, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            val scope = stringResource(when (mode) {
                PeerSharing.LOCAL -> R.string.peer_local
                PeerSharing.FULL -> R.string.peer_full
            })
            val detail = if (status.isNullOrBlank() || status == "Some chats pending") R.string.peer_pending_chat
                else peerStatus(status)
            IdentityLabelCrossfade(if (enabled) scope + " · " + stringResource(detail) else scope) {
                Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        leadingContent = { PeerIcon(Icons.AutoMirrored.Rounded.Chat) },
        trailingContent = {
            Switch(checked = enabled, onCheckedChange = null)
        },
    )
}

internal fun peerStatus(status: String) = when (status) {
    "Off" -> R.string.peer_off
    "Waiting for phone" -> R.string.peer_phone
    "Verify code" -> R.string.peer_verify
    "Connecting" -> R.string.peer_connecting
    "Waiting for desktop" -> R.string.peer_wait
    "Paired" -> R.string.peer_paired
    "Synced" -> R.string.peer_synced
    "Paused" -> R.string.peer_paused
    "Some chats pending" -> R.string.peer_pending
    "Transferring attachments" -> R.string.peer_transferring
    "Syncing" -> R.string.peer_syncing
    "Generation active" -> R.string.peer_generation_active
    "Missing attachment" -> R.string.peer_missing_attachment
    "History limit" -> R.string.peer_history_limit
    "Unsupported history" -> R.string.peer_invalid_history
    "Sync blocked" -> R.string.peer_blocked
    "Pairing failed" -> R.string.peer_failed
    "Pairing expired" -> R.string.peer_expired
    "Storage unavailable" -> R.string.peer_storage
    "TLS 1.3 required" -> R.string.peer_tls
    else -> R.string.peer_connection
}
