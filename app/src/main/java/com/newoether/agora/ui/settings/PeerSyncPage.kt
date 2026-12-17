package com.newoether.agora.ui.settings

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.AgoraApplication
import com.newoether.agora.R
import com.newoether.agora.sync.PeerSyncService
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
    CollapsingSettingsScaffold(title = stringResource(R.string.peer_title), onBack = onBack) {
        val peer = service ?: return@CollapsingSettingsScaffold
        val state by peer.state.collectAsState()
        var forget by remember { mutableStateOf(false) }
        SettingsGroupColumn {
            SettingsGroup(
                title = stringResource(R.string.settings_group_network),
                items = buildList {
                    add {
                        val toggle: (Boolean) -> Unit = { enable -> if (enable) peer.resume() else peer.stop() }
                        SettingsItem(
                            modifier = if (state.paired) Modifier.toggleable(state.enabled, role = Role.Switch,
                                onValueChange = toggle) else Modifier,
                            headlineContent = { Text(stringResource(R.string.peer_title)) },
                            supportingContent = { Text(stringResource(peerStatus(state.status))) },
                            leadingContent = { PeerIcon(Icons.Rounded.Sync) },
                            trailingContent = if (!state.paired) null else {
                                { Switch(checked = state.enabled, onCheckedChange = null) }
                            },
                        )
                    }
                    if (state.paired) add {
                        SettingsItem(
                            modifier = Modifier.clickable { forget = true },
                            headlineContent = { Text(stringResource(R.string.peer_forget)) },
                            supportingContent = { Text(stringResource(R.string.peer_retained)) },
                            leadingContent = { PeerIcon(Icons.Rounded.LinkOff) },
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
            } else if (state.paired) PeerChatList(viewModel, peer)
            else if (!state.enabled) PeerJoin(viewModel, peer)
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
            SettingsItem(
                leadingContent = { PeerIcon(Icons.Rounded.Link) },
                headlineContent = { Text(stringResource(R.string.peer_invite)) },
                supportingContent = {
                    Column {
                        OutlinedTextField(
                            value = invitation,
                            onValueChange = { invitation = it.trim().take(4096) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            isError = invitation.isNotEmpty() && host == null,
                            supportingText = {
                                Text(host ?: stringResource(if (invitation.isEmpty()) R.string.peer_expiry else R.string.peer_invalid))
                            },
                        )
                        if (host != null) Button(onClick = { peer.join(invitation) }) {
                            Text(stringResource(R.string.peer_pair))
                        }
                    }
                },
            )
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

@Composable
private fun PeerChatList(viewModel: ChatViewModel, peer: PeerSyncService) {
    val conversations by viewModel.conversations.collectAsState()
    var shared by remember { mutableStateOf<Set<String>?>(null) }
    val error = stringResource(R.string.peer_unsupported)
    val unavailable = stringResource(R.string.peer_storage)
    var generation by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    val busy = remember { mutableStateMapOf<String, Boolean>() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(peer) { peer.historyChanges.collect { generation++ } }
    LaunchedEffect(peer, generation) {
        try {
            shared = withContext(Dispatchers.IO) { peer.shared().keys.toSet() }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { viewModel.emitSnackbar(unavailable) }
    }
    val chats = remember(conversations, shared, query) {
        val filter = query.trim()
        conversations.orEmpty().filter {
            it.parentConversationId == null && it.origin == "user" &&
                (it.id.contains(filter, true) || it.title.contains(filter, true))
        }.sortedByDescending { it.id in shared.orEmpty() }
    }
    SettingsGroup(stringResource(R.string.conversations), items = buildList {
        add {
            SettingsItem(
                leadingContent = { PeerIcon(Icons.Rounded.Search) },
                headlineContent = { Text(stringResource(R.string.tool_search_conversations)) },
                supportingContent = {
                    Column {
                        Text(stringResource(R.string.peer_scope))
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            placeholder = { Text(stringResource(R.string.search_hint)) },
                        )
                    }
                },
            )
        }
        if (shared == null) return@buildList
        chats.take(40).forEach { chat ->
            add {
                val active = chat.id in shared.orEmpty()
                SettingsItem(
                    modifier = Modifier.toggleable(active, role = Role.Switch) { next ->
                        if (busy[chat.id] == true) return@toggleable
                        busy[chat.id] = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    if (next) peer.share(chat.id) else peer.unshare(chat.id)
                                }
                                generation++
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { viewModel.emitSnackbar(error) }
                            finally { busy.remove(chat.id) }
                        }
                    },
                    headlineContent = { Text(chat.title.ifBlank { stringResource(R.string.new_chat) }, maxLines = 2) },
                    supportingContent = { Text(chat.id.take(12)) },
                    leadingContent = { PeerIcon(Icons.AutoMirrored.Rounded.Chat) },
                    trailingContent = { Switch(checked = active, onCheckedChange = null) },
                )
            }
        }
        if (chats.size > 40) add {
            SettingsItem(
                leadingContent = { PeerIcon(Icons.Rounded.Search) },
                headlineContent = { Text(stringResource(R.string.tool_search_conversations)) },
                supportingContent = { Text(stringResource(R.string.peer_more)) },
            )
        }
    })
}

private fun peerStatus(status: String) = when (status) {
    "Off" -> R.string.peer_off
    "Waiting for phone" -> R.string.peer_phone
    "Verify code" -> R.string.peer_verify
    "Connecting" -> R.string.peer_connecting
    "Waiting for desktop" -> R.string.peer_wait
    "Paired" -> R.string.peer_paired
    "Synced" -> R.string.peer_synced
    "Paused" -> R.string.peer_paused
    "Some chats pending" -> R.string.peer_pending
    "Pairing failed" -> R.string.peer_failed
    "Pairing expired" -> R.string.peer_expired
    "Storage unavailable" -> R.string.peer_storage
    "TLS 1.3 required" -> R.string.peer_tls
    else -> R.string.peer_connection
}
