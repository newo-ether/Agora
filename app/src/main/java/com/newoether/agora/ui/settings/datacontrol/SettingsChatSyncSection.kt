package com.newoether.agora.ui.settings.datacontrol

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.sync.ChatSyncIssue
import com.newoether.agora.ui.settings.SettingsGroup
import com.newoether.agora.ui.settings.SettingsItem
import com.newoether.agora.viewmodel.ChatViewModel
import java.text.DateFormat
import java.util.Date

/**
 * Folder sync controls. The feature keeps one full archive per device inside a user-picked Google
 * Drive folder; this section only owns the switch, the folder grant, the optional passphrase, and
 * the one manual trigger. Everything else is [com.newoether.agora.data.sync.ChatSyncManager].
 */
@Composable
internal fun ChatSyncSection(viewModel: ChatViewModel) {
    val state by viewModel.chatSync.state.collectAsState()
    var showPassphraseDialog by remember { mutableStateOf(false) }

    SettingsGroup(title = stringResource(R.string.chat_sync_title), items = buildList {
        add {
            SettingsItem(
                headlineContent = { Text(stringResource(R.string.chat_sync_title)) },
                supportingContent = { Text(stringResource(R.string.chat_sync_subtitle)) },
                leadingContent = {
                    Icon(Icons.Rounded.CloudSync, null, tint = MaterialTheme.colorScheme.primary)
                },
                modifier = Modifier.clickable {
                    viewModel.chatSync.setEnabled(!state.enabled)
                },
                trailingContent = {
                    androidx.compose.material3.Switch(
                        checked = state.enabled,
                        onCheckedChange = { viewModel.chatSync.setEnabled(it) },
                    )
                },
            )
        }

        if (state.enabled) {
            add { SyncFolderItem(viewModel, state.folderSet, state.folderUri) }

            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.chat_sync_passphrase_title)) },
                    supportingContent = {
                        Text(
                            stringResource(
                                if (state.passphraseSet) R.string.chat_sync_passphrase_set
                                else R.string.chat_sync_passphrase_unset,
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    leadingContent = {
                        Icon(Icons.Rounded.Lock, null, tint = MaterialTheme.colorScheme.primary)
                    },
                    modifier = Modifier.clickable { showPassphraseDialog = true },
                )
            }

            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.chat_sync_now)) },
                    supportingContent = {
                        Text(
                            chatSyncStatus(state.syncing, state.issue, state.lastSyncAt),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    leadingContent = {
                        Icon(Icons.Rounded.Sync, null, tint = MaterialTheme.colorScheme.primary)
                    },
                    modifier = Modifier.clickable(enabled = !state.syncing) {
                        viewModel.chatSync.requestSync()
                    },
                )
            }
        }
    })

    if (showPassphraseDialog) {
        ChatSyncPassphraseDialog(
            passphraseSet = state.passphraseSet,
            onDismiss = { showPassphraseDialog = false },
            onSave = { passphrase ->
                viewModel.chatSync.setPassphrase(passphrase)
                showPassphraseDialog = false
            },
        )
    }
}

@Composable
private fun SyncFolderItem(viewModel: ChatViewModel, folderSet: Boolean, folderUri: String) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            viewModel.chatSync.setFolder(uri.toString())
        }
    }
    SettingsItem(
        headlineContent = { Text(stringResource(R.string.chat_sync_folder_label)) },
        supportingContent = {
            Text(
                if (folderSet) {
                    resolveDisplayPath(folderUri)
                } else {
                    stringResource(R.string.chat_sync_folder_unset)
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        leadingContent = {
            Icon(Icons.Rounded.Folder, null, tint = MaterialTheme.colorScheme.primary)
        },
        modifier = Modifier.clickable { picker.launch(null) },
    )
}

@Composable
private fun chatSyncStatus(syncing: Boolean, issue: ChatSyncIssue, lastSyncAt: Long): String = when {
    syncing -> stringResource(R.string.chat_sync_status_syncing)
    issue != ChatSyncIssue.NONE -> stringResource(
        when (issue) {
            ChatSyncIssue.FOLDER_UNAVAILABLE -> R.string.chat_sync_issue_folder
            ChatSyncIssue.PASSPHRASE_REQUIRED -> R.string.chat_sync_issue_passphrase_required
            ChatSyncIssue.PASSPHRASE_INVALID -> R.string.chat_sync_issue_passphrase_invalid
            ChatSyncIssue.UNSEALED_ARCHIVE -> R.string.chat_sync_issue_unsealed
            else -> R.string.chat_sync_issue_failed
        },
    )
    lastSyncAt > 0 -> stringResource(
        R.string.chat_sync_status_last,
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(lastSyncAt)),
    )
    else -> stringResource(R.string.chat_sync_status_never)
}

@Composable
private fun ChatSyncPassphraseDialog(
    passphraseSet: Boolean,
    onDismiss: () -> Unit,
    onSave: (String?) -> Unit,
) {
    var value by remember { mutableStateOf("") }
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_sync_passphrase_title)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.chat_sync_passphrase_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.chat_sync_passphrase_hint)) },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.chat_sync_secrets_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(value) },
                enabled = value.isNotBlank(),
            ) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = {
            if (passphraseSet) {
                TextButton(onClick = { onSave(null) }) {
                    Text(stringResource(R.string.chat_sync_passphrase_remove))
                }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}
