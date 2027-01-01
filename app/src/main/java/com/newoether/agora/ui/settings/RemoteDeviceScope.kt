package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.remote.tools.PairedToolDevice
import com.newoether.agora.remote.tools.RemoteToolStore
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.optionClickable
import java.io.IOException

@Composable
internal fun RemoteDeviceScope(store: RemoteToolStore, selected: Set<String>, save: (Set<String>) -> Unit) {
    val revision by store.connections.revision.collectAsState()
    var loadFailed by remember(store, revision) { mutableStateOf(false) }
    var paired by remember(store, revision) { mutableStateOf<List<PairedToolDevice>?>(null) }
    var adding by remember(revision) { mutableStateOf(false) }
    var menu by remember(revision) { mutableStateOf<String?>(null) }
    LaunchedEffect(store, revision) {
        try {
            paired = store.pairedDevices()
        } catch (_: IOException) {
            loadFailed = true
        }
    }
    val all = paired.orEmpty()
    val (included, available) = all.partition { it.key in selected }
    val duplicateNames = all.groupingBy { it.name }.eachCount()
    val fallback = stringResource(R.string.remote_title)
    fun label(device: PairedToolDevice): String {
        val name = device.name.ifBlank { fallback }
        return if (device.name.isBlank() || duplicateNames[device.name] != 1)
            "$name · " + device.key.takeLast(6) else name
    }
    SettingsGroup(
        title = stringResource(R.string.remote_tools_access),
        bottomPadding = 0.dp,
        items = buildList {
            if (paired == null) add {
                Box(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(16.dp),
                    contentAlignment = androidx.compose.ui.Alignment.Center) {
                    if (loadFailed) Text(stringResource(R.string.remote_storage_failed))
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            } else if (included.isEmpty()) add {
                SettingsItem(
                    headlineContent = {
                        Text(stringResource(if (all.isEmpty()) R.string.remote_no_devices else R.string.remote_tools_none),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    supportingContent = {
                        Text(stringResource(if (all.isEmpty()) R.string.remote_no_devices_desc else R.string.remote_tools_desc),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                    },
                    leadingContent = { Icon(Icons.Rounded.Computer, null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)) },
                    modifier = Modifier.heightIn(min = 64.dp),
                )
            }
            for (device in included) add {
                SettingsItem(
                    headlineContent = { Text(label(device)) },
                    supportingContent = { Text(stringResource(R.string.remote_tools_device_all),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)) },
                    leadingContent = { Icon(Icons.Rounded.Computer, null, tint = MaterialTheme.colorScheme.primary) },
                    trailingContent = {
                        Box {
                            IconButton(onClick = { menu = device.key }, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Rounded.MoreVert, stringResource(R.string.options), Modifier.size(18.dp))
                            }
                            AgoraDropdownMenu(
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                tonalElevation = 16.dp,
                                expanded = menu == device.key,
                                onDismissRequest = { menu = null },
                            ) {
                                AgoraDropdownMenuItem(
                                    text = { Text(stringResource(R.string.remove), color = MaterialTheme.colorScheme.error) },
                                    leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                    onClick = {
                                        menu = null
                                        save(selected - device.key)
                                    },
                                )
                            }
                        }
                    },
                    modifier = Modifier.clickable { menu = device.key },
                )
            }
            if (available.isNotEmpty()) add {
                SettingsAddItem(stringResource(R.string.remote_add_device), onClick = { adding = true })
            }
        },
    )
    if (adding) AddPairedDevicesDialog(available, ::label, onDismiss = { adding = false }) {
        save(selected + it)
        adding = false
    }
}

@Composable
private fun AddPairedDevicesDialog(
    available: List<PairedToolDevice>,
    label: (PairedToolDevice) -> String,
    onDismiss: () -> Unit,
    onAdd: (Set<String>) -> Unit,
) {
    var selection by remember { mutableStateOf(emptySet<String>()) }
    val additions = selection.intersect(available.map { it.key }.toSet())
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.remote_add_device), fontWeight = FontWeight.Bold) },
        text = {
            LazyColumn(Modifier.fillMaxWidth()) {
                items(available, key = { it.key }) { device ->
                    val checked = device.key in selection
                    fun toggle() {
                        selection = if (checked) selection - device.key else selection + device.key
                    }
                    SettingsItem(
                        headlineContent = { Text(label(device)) },
                        supportingContent = { Text(stringResource(R.string.remote_tools_device_all),
                            style = MaterialTheme.typography.bodySmall) },
                        leadingContent = { Checkbox(checked, onCheckedChange = { toggle() }) },
                        modifier = Modifier.optionClickable { toggle() },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = additions.isNotEmpty(), onClick = { onAdd(additions) }) {
                Text(stringResource(R.string.provider_add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.provider_cancel)) }
        },
    )
}
