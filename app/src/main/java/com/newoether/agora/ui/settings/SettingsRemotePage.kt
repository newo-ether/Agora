package com.newoether.agora.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.newoether.agora.AgoraApplication
import com.newoether.agora.R
import com.newoether.agora.remote.*
import com.newoether.agora.remote.tools.*
import com.newoether.agora.ui.common.LocalSnackbarMessage
import com.newoether.agora.ui.components.LocalDestinationActive
import com.newoether.agora.ui.settings.datacontrol.CheckRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal val LocalOpenRemoteDevices = staticCompositionLocalOf<() -> Unit> { {} }

private data class ScopePage(val device: ToolDevice, val source: RemoteAdapter? = null)
private data class SettingsChange(
    val original: RemotePreferences,
    val updated: RemoteToolSettings,
    val warning: Int? = null,
    val closeEditor: Boolean = false,
)

@Composable
internal fun SettingsRemotePage(onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as AgoraApplication
    val container = remember(app) { app.requireContainer() }
    RemoteSettingsContent(container.remoteToolStore, container.remoteToolDirectory, onBack)
}

@Composable
internal fun RemoteSettingsContent(store: RemoteToolStore, directory: RemoteToolDirectory, onBack: () -> Unit) {
    val current by store.state.collectAsState()
    val pairingRevision by store.connections.revision.collectAsState()
    val settings = current.settings
    val active = LocalDestinationActive.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbarMessage.current
    val failed = stringResource(R.string.remote_tools_failed)
    val saveFailed = stringResource(R.string.remote_tools_save_failed)
    var devices by remember { mutableStateOf<List<ToolDevice>>(emptyList()) }
    var refreshing by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var page by remember { mutableStateOf<ScopePage?>(null) }
    var change by remember { mutableStateOf<SettingsChange?>(null) }
    var saving by remember { mutableStateOf(false) }
    var forward by remember { mutableStateOf(true) }
    fun go(next: ScopePage?, entering: Boolean) {
        forward = entering
        page = next
    }
    fun back() {
        val here = page
        if (here == null) onBack() else go(if (here.source == null) null else here.copy(source = null), false)
    }
    fun save(edit: SettingsChange) {
        if (saving || !active) return
        change = null
        saving = true
        scope.launch {
            val saved = store.save(edit.original, edit.updated)
            saving = false
            if (!saved) snackbar(saveFailed)
            else if (edit.closeEditor) back()
        }
    }
    fun propose(edit: SettingsChange) {
        if (edit.warning != null) change = edit else save(edit)
    }
    BackHandler(enabled = active && page != null) { back() }
    LaunchedEffect(active, settings.enabled, pairingRevision, refresh) {
        if (!active || !settings.enabled) return@LaunchedEffect
        refreshing = true
        try {
            val fresh = directory.devices()
            devices = fresh
            if (fresh.any { !it.online }) snackbar(failed)
            val here = page ?: return@LaunchedEffect
            val device = fresh.singleOrNull { it.pairing == here.device.pairing }
            if (device == null) go(null, false) else page = here.copy(device = device)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { snackbar(failed) }
        finally { refreshing = false }
    }

    GuardedAnimatedContent(targetState = page, forward = forward,
        contentKey = { it?.let { route -> route.device.pairing to route.source?.id } }) { route ->
        val cycle = { if (!refreshing) refresh++ }
        if (route == null) {
            RemoteSettingsHome(current, devices, refreshing, cycle, onBack,
                open = { go(ScopePage(it), true) }, propose = ::propose)
        } else SettingsSecondaryPane {
            if (route.source == null) {
                HarnessSettings(route.device, current, refreshing, cycle, ::back,
                    choose = { go(route.copy(source = it), true) }, revoke = ::propose)
            } else {
                ConversationScope(route.device, route.source, current, directory, ::back, ::propose)
            }
        }
    }

    change?.let { edit ->
        val next = edit.updated
        val clearing = edit.warning == R.string.remote_tools_clear_desc
        val allow = listOfNotNull(
            R.string.remote_tools_read.takeIf { next.read == RemotePolicy.ALLOW },
            R.string.remote_tools_send.takeIf { next.send == RemotePolicy.ALLOW },
            R.string.remote_tools_stop.takeIf { next.stop == RemotePolicy.ALLOW },
        ).map { stringResource(it) }
        AlertDialog(
            onDismissRequest = { change = null },
            title = { Text(stringResource(if (clearing) R.string.remote_tools_clear else R.string.remote_tools_grant)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(requireNotNull(edit.warning)))
                    if (!clearing && allow.isNotEmpty()) Text(stringResource(R.string.remote_tools_unattended) +
                        " · " + allow.joinToString(", "))
                }
            },
            confirmButton = { TextButton(onClick = { save(edit) }) {
                Text(stringResource(if (clearing) R.string.remote_tools_clear else R.string.remote_tools_allow))
            } },
            dismissButton = { TextButton(onClick = { change = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun RemoteRow(icon: ImageVector, label: String, text: String, value: String = "", click: (() -> Unit)? = null) {
    SettingsItem(
        modifier = if (click != null) Modifier.clickable(onClick = click) else Modifier,
        headlineContent = { Text(label) },
        supportingContent = { Text(text) },
        leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = if (value.isBlank()) null else { { Text(value, color = MaterialTheme.colorScheme.primary) } },
    )
}

@Composable
private fun RefreshRemote(refresh: () -> Unit) {
    IconButton(onClick = refresh) { Icon(Icons.Rounded.Refresh, stringResource(R.string.remote_refresh)) }
}

@Composable
private fun RemoteSettingsHome(
    current: RemotePreferences, devices: List<ToolDevice>, refreshing: Boolean, refresh: () -> Unit,
    back: () -> Unit, open: (ToolDevice) -> Unit, propose: (SettingsChange) -> Unit,
) {
    val settings = current.settings
    val pair = LocalOpenRemoteDevices.current
    CollapsingSettingsLazyScaffold(stringResource(R.string.remote_title), back,
        refreshing = refreshing, onRefresh = refresh.takeIf { settings.enabled },
        actions = { if (settings.enabled) RefreshRemote(refresh) }) {
        item {
            SettingsGroupRow(0, 1) {
                SettingsSwitchItem(stringResource(R.string.remote_tools_enable), stringResource(R.string.remote_tools_desc),
                    Icons.Rounded.Devices, settings.enabled) { enabled ->
                    propose(SettingsChange(current, settings.copy(enabled = enabled),
                        R.string.remote_tools_warning.takeIf { enabled && settings.grants.isNotEmpty() }))
                }
            }
        }
        if (!settings.enabled) return@CollapsingSettingsLazyScaffold
        item { SettingsGroupLabel(stringResource(R.string.remote_tools_access)) }
        if (devices.isEmpty() && !refreshing) item {
            SettingsGroupRow(0, 1) {
                RemoteRow(Icons.Rounded.Add, stringResource(R.string.remote_add_device),
                    stringResource(R.string.remote_no_devices_desc), click = pair)
            }
        }
        itemsIndexed(devices, key = { _, item -> item.pairing }) { index, device ->
            val count = settings.grants.count { it.pairing == device.pairing }
            val status = stringResource(if (device.online) R.string.remote_online else R.string.remote_offline)
            SettingsGroupRow(index, devices.size) {
                RemoteRow(Icons.Rounded.Computer, device.name,
                    status + " · " + stringResource(R.string.remote_tools_chosen, count),
                    if (device.online) "$count / ${device.sources.size}" else "") { open(device) }
            }
        }
        item {
            SettingsGroup(stringResource(R.string.remote_tools_permissions), items = listOf(
                { PolicyChoice(R.string.remote_tools_read, R.string.remote_tools_read_desc, Icons.AutoMirrored.Rounded.MenuBook,
                    settings.read, current, propose) { settings.copy(read = it) } },
                { PolicyChoice(R.string.remote_tools_send, R.string.remote_tools_send_desc, Icons.AutoMirrored.Rounded.Send,
                    settings.send, current, propose) { settings.copy(send = it) } },
                { PolicyChoice(R.string.remote_tools_stop, R.string.remote_tools_stop_desc, Icons.Rounded.StopCircle,
                    settings.stop, current, propose) { settings.copy(stop = it) } },
            ))
        }
        item { Text(stringResource(R.string.remote_tools_warning), Modifier.padding(horizontal = 12.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (settings.grants.isNotEmpty()) item {
            Spacer(Modifier.height(20.dp))
            SettingsGroupRow(0, 1) {
                RemoteRow(Icons.Rounded.DeleteOutline, stringResource(R.string.remote_tools_clear),
                    stringResource(R.string.remote_tools_clear_desc)) {
                    propose(SettingsChange(current, settings.copy(grants = emptyList()), R.string.remote_tools_clear_desc))
                }
            }
        }
    }
}

@Composable
private fun PolicyChoice(
    title: Int, desc: Int, icon: ImageVector, policy: RemotePolicy, current: RemotePreferences,
    propose: (SettingsChange) -> Unit, update: (RemotePolicy) -> RemoteToolSettings,
) {
    SettingsChoiceItem(title, desc, icon, policy.name,
        listOf("DENY" to R.string.remote_tools_deny, "ASK" to R.string.remote_tools_ask,
            "ALLOW" to R.string.remote_tools_allow)) { name ->
        val selected = RemotePolicy.valueOf(name)
        if (selected != policy) propose(SettingsChange(current, update(selected), desc.takeIf { selected == RemotePolicy.ALLOW }))
    }
}

@Composable
private fun HarnessSettings(
    device: ToolDevice, current: RemotePreferences, refreshing: Boolean, refresh: () -> Unit,
    back: () -> Unit, choose: (RemoteAdapter) -> Unit, revoke: (SettingsChange) -> Unit,
) {
    val grants = current.settings.grants.filter { it.pairing == device.pairing }
    val ids = (device.sources.map { it.id } + grants.map { it.adapter }).distinct().sortedBy { RemoteSource.find(it)?.ordinal }
    CollapsingSettingsLazyScaffold(device.name, back, refreshing = refreshing, onRefresh = refresh,
        actions = { RefreshRemote(refresh) }) {
        item { SettingsGroupLabel(stringResource(R.string.remote_tools_access)) }
        if (ids.isEmpty()) item { Text(stringResource(R.string.remote_tools_unsupported)) }
        itemsIndexed(ids, key = { _, id -> id }) { i, id ->
            val adapter = device.sources.singleOrNull { it.id == id }
            val grant = grants.singleOrNull { it.adapter == id }
            val available = device.online && adapter?.verifiedSource != null && adapter.nativeScopeId.isNotBlank() &&
                adapter.status == RemoteDeviceStatus.CONNECTED && adapter.capabilities.history
            val title = stringResource(remoteSourceNameRes(id))
            val text = when {
                grant != null && (!available || !grant.matches(requireNotNull(adapter))) -> R.string.remote_tools_remove_desc
                !available -> R.string.remote_tools_unsupported
                grant == null -> R.string.remote_tools_none
                grant.conversations.kind == "all" -> R.string.remote_tools_all
                else -> R.string.remote_tools_count
            }
            SettingsGroupRow(i, ids.size) {
                RemoteRow(Icons.Rounded.Terminal, title, "$id · " + stringResource(text, grant?.conversations?.keys?.size ?: 0),
                    stringResource(if (available) R.string.remote_online else R.string.remote_offline),
                    when {
                        text == R.string.remote_tools_remove_desc -> ({
                            revoke(SettingsChange(current, current.settings.copy(grants = current.settings.grants - requireNotNull(grant))))
                        })
                        available -> ({ choose(requireNotNull(adapter)) })
                        else -> null
                    })
            }
        }
    }
}

@Composable
private fun ConversationScope(
    device: ToolDevice, source: RemoteAdapter, initial: RemotePreferences, directory: RemoteToolDirectory,
    back: () -> Unit, propose: (SettingsChange) -> Unit,
) {
    val current = remember { initial }
    val original = current.settings.grants.singleOrNull { it.pairing == device.pairing && it.matches(source) }
    var all by remember { mutableStateOf(original?.conversations?.kind == "all") }
    var keys by remember { mutableStateOf(original?.conversations?.keys.orEmpty()) }
    var filter by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf(emptyList<ToolSessionRow>()) }
    var next by remember { mutableStateOf<String?>(null) }
    var load by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var loaded by remember { mutableStateOf(false) }
    val scope = remoteKey(source.nativeScopeId)
    val snackbar = LocalSnackbarMessage.current
    val failure = stringResource(R.string.remote_tools_failed)
    LaunchedEffect(load) {
        loading = true
        try {
            val page = directory.sessions(device.pairing, source.id, scope, next)
            rows = (rows + page.rows).distinctBy { it.target.canonical }
            next = page.next
            loaded = true
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { snackbar(failure) }
        finally { loading = false }
    }
    val filtered = rows.filter { it.title.contains(filter.trim(), true) }
    val active = LocalDestinationActive.current
    CollapsingSettingsLazyScaffold(stringResource(remoteSourceNameRes(source.id)), back, actions = {
        TextButton(enabled = active && !loading && (loaded || !all && keys.isEmpty()), onClick = {
            val selected = when {
                all -> AllowedChats("all")
                keys.isNotEmpty() -> AllowedChats("selected", keys)
                else -> null
            }
            val grants = current.settings.grants.filterNot { it.pairing == device.pairing && it.adapter == source.id }
            val updated = if (selected == null) grants else grants + HarnessGrant(device.pairing, source.id, scope, selected)
            val expands = original?.conversations?.kind != "all" &&
                (all || !original?.conversations?.keys.orEmpty().containsAll(keys))
            propose(SettingsChange(current, current.settings.copy(grants = updated),
                R.string.remote_tools_warning.takeIf { expands }, closeEditor = true))
        }) { Text(stringResource(R.string.save)) }
    }) {
        item {
            Text(device.name + " · " + source.id, style = MaterialTheme.typography.labelLarge)
            CheckRow(all, { all = it; keys = emptySet() }, stringResource(R.string.remote_tools_all),
                stringResource(R.string.remote_tools_all_desc))
            OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.remote_tools_filter)) })
            SettingsGroupLabel(stringResource(R.string.remote_tools_count, keys.size))
        }
        itemsIndexed(filtered, key = { _, row -> row.target.canonical }) { _, row ->
            val key = remoteKey(row.target.canonical)
            CheckRow(key in keys, { checked ->
                all = false
                keys = if (checked) keys + key else keys - key
            }, row.title.ifBlank { stringResource(R.string.remote_tools_browse) }, key.takeLast(8))
        }
        item {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            else if (next != null || !loaded) TextButton(onClick = { load++ }) {
                Text(stringResource(if (loaded) R.string.remote_load_more else R.string.remote_refresh))
            } else if (filtered.isEmpty()) Text(stringResource(R.string.remote_empty))
            if (all || keys.isNotEmpty()) TextButton(onClick = { all = false; keys = emptySet() }) {
                Text(stringResource(R.string.remote_tools_remove))
            }
        }
    }
}
