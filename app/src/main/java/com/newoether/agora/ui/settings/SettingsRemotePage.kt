package com.newoether.agora.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.AgoraApplication
import com.newoether.agora.R
import com.newoether.agora.remote.tools.*
import com.newoether.agora.ui.common.LocalSnackbarMessage
import com.newoether.agora.ui.components.LocalDestinationActive
import kotlinx.coroutines.launch

private data class PolicyChange(
    val original: RemotePreferences,
    val updated: RemoteToolSettings,
    val description: Int,
)

@Composable
internal fun SettingsRemotePage(onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as AgoraApplication
    RemoteSettingsContent(app.requireContainer().remoteToolStore, onBack)
}

@Composable
internal fun RemoteSettingsContent(store: RemoteToolStore, onBack: () -> Unit) {
    val current by store.state.collectAsState()
    val settings = current.settings
    val active = LocalDestinationActive.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbarMessage.current
    val saveFailed = stringResource(R.string.remote_tools_save_failed)
    var pending by remember { mutableStateOf<PolicyChange?>(null) }
    var saving by remember { mutableStateOf(false) }
    fun save(updated: RemoteToolSettings) {
        if (saving || !active) return
        pending = null
        saving = true
        val expected = current
        scope.launch {
            val saved = store.save(expected, updated)
            saving = false
            if (!saved) snackbar(saveFailed)
        }
    }
    fun change(updated: RemoteToolSettings, policy: RemotePolicy, description: Int) {
        if (policy == RemotePolicy.ALLOW) pending = PolicyChange(current, updated, description)
        else save(updated)
    }

    CollapsingSettingsLazyScaffold(stringResource(R.string.remote_title), onBack) {
        item {
            SettingsGroupRow(0, 1) {
                SettingsSwitchItem(stringResource(R.string.remote_tools_enable), stringResource(R.string.remote_tools_desc),
                    Icons.Rounded.Devices, settings.enabled) { save(settings.copy(enabled = it)) }
            }
        }
        if (!settings.enabled) return@CollapsingSettingsLazyScaffold
        item {
            Spacer(Modifier.height(SettingsHomeGroupGap))
            RemoteDeviceScope(store, settings.deviceKeys) { save(settings.copy(deviceKeys = it)) }
        }
        item {
            Spacer(Modifier.height(SettingsHomeGroupGap))
            SettingsGroup(stringResource(R.string.remote_tools_permissions), bottomPadding = 0.dp, items = listOf(
                { PolicyChoice(R.string.remote_tools_read, R.string.remote_tools_read_desc, Icons.Rounded.ChatBubble,
                    settings.read) { value, desc -> change(settings.copy(read = value), value, desc) } },
                { PolicyChoice(R.string.remote_tools_send, R.string.remote_tools_send_desc, Icons.AutoMirrored.Rounded.Send,
                    settings.send) { value, desc -> change(settings.copy(send = value), value, desc) } },
                { PolicyChoice(R.string.remote_tools_stop, R.string.remote_tools_stop_desc, Icons.Rounded.StopCircle,
                    settings.stop) { value, desc -> change(settings.copy(stop = value), value, desc) } },
            ))
        }
    }

    pending?.takeIf { active && it.original == current }?.let { edit ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(R.string.remote_tools_grant), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(edit.description)) },
            confirmButton = { TextButton(onClick = { save(edit.updated) }) {
                Text(stringResource(R.string.remote_tools_allow))
            } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun PolicyChoice(
    title: Int, desc: Int, icon: ImageVector, policy: RemotePolicy,
    onChange: (RemotePolicy, Int) -> Unit,
) {
    SettingsChoiceItem(title, desc, icon, policy.name,
        listOf("DENY" to R.string.remote_tools_deny, "ASK" to R.string.remote_tools_ask,
            "ALLOW" to R.string.remote_tools_allow)) { name ->
        val selected = RemotePolicy.valueOf(name)
        if (selected != policy) onChange(selected, desc)
    }
}
