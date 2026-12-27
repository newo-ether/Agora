package com.newoether.agora.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.newoether.agora.R
import com.newoether.agora.data.NotificationCategory
import com.newoether.agora.data.NotificationOptions
import com.newoether.agora.viewmodel.ChatViewModel

@Composable
internal fun SettingsNotificationsPage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val options by viewModel.settings.notifications.options.collectAsState()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun allowed() = NotificationManagerCompat.from(context).areNotificationsEnabled()
    var granted by remember { mutableStateOf(allowed()) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) granted = allowed()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    SettingsNotificationsContent(
        options, granted, { category, value -> viewModel.settings.notifications.set(category, value) },
        openSystem = {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        },
        onBack = onBack,
    )
}

@Composable
internal fun SettingsNotificationsContent(
    options: NotificationOptions,
    granted: Boolean,
    change: (NotificationCategory, Boolean) -> Unit,
    openSystem: () -> Unit,
    onBack: () -> Unit,
) {
    val scroll = rememberSettingsScrollState()
    CollapsingSettingsScaffold(
        title = stringResource(R.string.settings_notifications),
        onBack = onBack,
        scrollState = scroll,
    ) {
        SettingsGroupColumn {
            if (!granted) {
                SettingsGroupRow(0, 1) {
                    SettingsItem(
                        modifier = Modifier.clickable(onClick = openSystem),
                        leadingContent = { Icon(Icons.Rounded.NotificationsOff, null) },
                        headlineContent = { Text(stringResource(R.string.alerts_system_blocked)) },
                        supportingContent = { Text(stringResource(R.string.alerts_open_system)) },
                        trailingContent = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null) },
                    )
                }
            }
            SettingsGroup(
                title = stringResource(R.string.alerts_types),
                items = NotificationCategory.entries.map { category ->
                    @Composable {
                        val (label, description, icon) = when (category) {
                            NotificationCategory.REMOTE -> Triple(
                                R.string.remote_title, R.string.alerts_remote, Icons.Rounded.Devices)
                            NotificationCategory.LOCAL -> Triple(
                                R.string.alerts_local_chat, R.string.alerts_local, Icons.Rounded.ChatBubbleOutline)
                            NotificationCategory.TASK -> Triple(
                                R.string.tasks, R.string.alerts_task, Icons.Rounded.Schedule)
                        }
                        SettingsItem(
                            modifier = Modifier.toggleable(options[category], role = Role.Switch) {
                                change(category, it)
                            },
                            leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) },
                            headlineContent = { Text(stringResource(label)) },
                            supportingContent = { Text(stringResource(description)) },
                            trailingContent = { Switch(checked = options[category], onCheckedChange = null) },
                        )
                    }
                },
            )
            Text(
                stringResource(R.string.alerts_status_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
