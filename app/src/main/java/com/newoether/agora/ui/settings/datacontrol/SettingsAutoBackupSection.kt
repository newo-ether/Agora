package com.newoether.agora.ui.settings.datacontrol

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.BackupSettingsSnapshot
import com.newoether.agora.data.SettingsBackupPreferenceStore
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.settings.SettingsGroup
import com.newoether.agora.ui.settings.SettingsItem
import com.newoether.agora.viewmodel.AutoBackupSettings
import kotlinx.coroutines.flow.StateFlow

private fun categoryLabelRes(key: String): Int = when (key) {
    "conversations" -> R.string.export_category_conversations
    "memories" -> R.string.export_category_memories
    "system_prompts" -> R.string.export_category_system_prompts
    "settings" -> R.string.export_category_settings
    "sandbox_home" -> R.string.export_category_home
    "api_keys" -> R.string.export_category_api_keys
    else -> R.string.export_category_settings // fallback, never hit
}

/** Decode a SAF content:// URI into a human-readable path. */
private fun resolveDisplayPath(uri: String): String {
    if (!uri.startsWith("content://")) {
        return uri.ifBlank { SettingsBackupPreferenceStore.DEFAULT_DIRECTORY }
    }
    // Decode percent-encoded characters (%3A → :, %2F → /, etc.)
    val decoded = Uri.decode(uri)
    // Extract the last meaningful path segment after the authority
    val segment = decoded.substringAfterLast("/")
        .replace("primary:", "Internal storage/")
        .replace("home:", "Internal storage/")
    // If it starts with a storage volume ID like "msd:" or "XXXX-XXXX:", show "SD Card"
    if (segment.matches(Regex("^[A-Za-z0-9]+[-:].*")) && !segment.startsWith("Internal")) {
        val volume = segment.substringBefore(":").substringBefore("-")
        return "SD Card ($volume)"
    }
    return segment.ifEmpty { "Selected folder" }
}

@Composable
internal fun AutoBackupSection(
    preferences: StateFlow<BackupSettingsSnapshot>,
    backup: AutoBackupSettings,
) {
    val config by preferences.collectAsState()

    SettingsGroup(title = stringResource(R.string.auto_backup_title), items = buildList {
        // Toggle
        add {
            SettingsItem(
                headlineContent = { Text(stringResource(R.string.auto_backup_title)) },
                supportingContent = {
                    val text = when {
                        config.review == "paused" -> R.string.backup_recovery_notice
                        config.enabled && "sandbox_home" in config.categories.split(',') -> R.string.home_backup_warning
                        else -> R.string.auto_backup_subtitle
                    }
                    Text(stringResource(text))
                },
                leadingContent = {
                    Icon(Icons.Rounded.Schedule, null, tint = MaterialTheme.colorScheme.primary)
                },
                trailingContent = {
                    Switch(checked = config.enabled, onCheckedChange = { backup.setAutoBackupEnabled(it) })
                },
                modifier = Modifier.clickable { backup.setAutoBackupEnabled(!config.enabled) }
            )
        }

        if (config.enabled) {
            // Backup period
            add {
                AutoBackupPeriodDropdown(
                    currentHours = config.periodHours,
                    onSelect = { backup.setAutoBackupPeriodHours(it) }
                )
            }

            // Categories
            add { AutoBackupCategoriesItem(config.categories, backup::setAutoBackupCategories) }

            // Directory
            add { AutoBackupDirectoryItem(config.directory, backup::setAutoBackupDirectory) }

            // Auto delete toggle
            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.auto_delete_title)) },
                    supportingContent = { Text(stringResource(R.string.auto_delete_subtitle)) },
                    leadingContent = {
                        Icon(Icons.Rounded.AutoDelete, null, tint = MaterialTheme.colorScheme.primary)
                    },
                    trailingContent = {
                        Switch(checked = config.deleteEnabled, onCheckedChange = { backup.setAutoDeleteEnabled(it) })
                    },
                    modifier = Modifier.clickable { backup.setAutoDeleteEnabled(!config.deleteEnabled) }
                )
            }

            // Count is independent of the schedule.
            if (config.deleteEnabled) {
                add {
                    BackupCountDropdown(config.maxCount, backup::setAutoBackupMaxCount)
                }
            }
        }
    })
}

@Composable
private fun AutoBackupPeriodDropdown(currentHours: Int, onSelect: (Int) -> Unit) {
    val periods = listOf(24 to R.string.auto_backup_period_1d,
        72 to R.string.auto_backup_period_3d,
        120 to R.string.auto_backup_period_5d,
        168 to R.string.auto_backup_period_1w,
        720 to R.string.auto_backup_period_1mo)
    var expanded by remember { mutableStateOf(false) }
    val currentLabel = periods.find { it.first == currentHours }?.second ?: R.string.auto_backup_period_1d

    Box {
        SettingsItem(
            headlineContent = { Text(stringResource(R.string.auto_backup_period_label)) },
            supportingContent = { Text(stringResource(currentLabel), color = MaterialTheme.colorScheme.onSurfaceVariant) },
            leadingContent = {
                Icon(Icons.Rounded.Timer, null, tint = MaterialTheme.colorScheme.primary)
            },
            modifier = Modifier.clickable { expanded = true }
        )
        AgoraDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            periods.forEach { (hours, labelRes) ->
                AgoraDropdownMenuItem(
                    text = { Text(stringResource(labelRes)) },
                    onClick = { onSelect(hours); expanded = false },
                    leadingIcon = if (hours == currentHours) {{ Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary) }} else {{}}
                )
            }
        }
    }
}

private val backupCounts = listOf(1, 2, 3, 7, 14, 30)

internal fun parseBackupCount(input: String): Int? {
    val digits = input.trim()
    if (!digits.all(Char::isDigit)) return null
    return digits.toIntOrNull()?.takeIf { it > 0 }
}

@Composable
internal fun BackupCountDropdown(current: Int, onSelect: (Int) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }

    Box {
        SettingsItem(
            headlineContent = { Text(stringResource(R.string.auto_backup_max_count)) },
            supportingContent = { Text(current.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant) },
            leadingContent = {
                Icon(Icons.Rounded.DeleteSweep, null, tint = MaterialTheme.colorScheme.primary)
            },
            modifier = Modifier.clickable { expanded = true }
        )
        AgoraDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            backupCounts.forEach { count ->
                AgoraDropdownMenuItem(
                    text = { Text(count.toString()) },
                    onClick = { onSelect(count); expanded = false },
                    leadingIcon = if (count == current) {{ Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary) }} else {{}}
                )
            }
            AgoraDropdownMenuItem(
                text = { Text(stringResource(R.string.auto_backup_count_custom)) },
                onClick = { expanded = false; editing = true },
                leadingIcon = if (current !in backupCounts) {
                    { Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary) }
                } else { {} },
            )
        }
    }
    if (editing) {
        BackupCountDialog(current, onDismiss = { editing = false }) { count ->
            if (editing) {
                editing = false
                if (count != current) onSelect(count)
            }
        }
    }
}

@Composable
private fun BackupCountDialog(current: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var input by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        val value = current.toString()
        mutableStateOf(TextFieldValue(value, TextRange(0, value.length)))
    }
    val count = parseBackupCount(input.text)
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text(stringResource(R.string.auto_backup_max_count)) },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { count?.let(onSave) }),
                isError = count == null,
                supportingText = if (count == null) {
                    { Text(stringResource(R.string.auto_backup_count_invalid)) }
                } else null,
            )
            LaunchedEffect(focus) { focus.requestFocus() }
        },
        confirmButton = {
            TextButton(enabled = count != null, onClick = { count?.let(onSave) }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun AutoBackupDirectoryItem(directory: String, onSelect: (String) -> Unit) {
    val context = LocalContext.current

    val dirPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            onSelect(uri.toString())
        }
    }

    SettingsItem(
        headlineContent = { Text(stringResource(R.string.auto_backup_directory_label)) },
        supportingContent = {
            val displayPath = resolveDisplayPath(directory)
            Text(displayPath, color = MaterialTheme.colorScheme.onSurfaceVariant)
        },
        leadingContent = {
            Icon(Icons.Rounded.Folder, null, tint = MaterialTheme.colorScheme.primary)
        },
        modifier = Modifier.clickable { dirPickerLauncher.launch(null) }
    )
}

@Composable
private fun AutoBackupCategoriesItem(categories: String, onSelect: (String) -> Unit) {
    var showDialog by remember { mutableStateOf(false) }

    val selectedKeys = categories.split(",").map { it.trim() }.filter { it.isNotBlank() }.toSet()
    val displaySummary = when {
        selectedKeys.isEmpty() -> stringResource(R.string.auto_backup_categories_desc)
        selectedKeys.size >= 4 -> stringResource(R.string.auto_backup_categories_desc)
        else -> selectedKeys.map { key -> stringResource(categoryLabelRes(key)) }.joinToString(", ")
    }

    SettingsItem(
        headlineContent = { Text(stringResource(R.string.auto_backup_categories_label)) },
        supportingContent = { Text(displaySummary, color = MaterialTheme.colorScheme.onSurfaceVariant) },
        leadingContent = {
            Icon(Icons.Rounded.Topic, null, tint = MaterialTheme.colorScheme.primary)
        },
        modifier = Modifier.clickable { showDialog = true }
    )

    if (showDialog) {
        AutoBackupCategoriesDialog(
            selectedKeys = selectedKeys,
            onDismiss = { showDialog = false },
            onConfirm = { newKeys ->
                onSelect(newKeys.joinToString(","))
                showDialog = false
            }
        )
    }
}

@Composable
private fun AutoBackupCategoriesDialog(
    selectedKeys: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit
) {
    val categoryOptions = listOf(
        "conversations" to R.string.export_category_conversations,
        "memories" to R.string.export_category_memories,
        "system_prompts" to R.string.export_category_system_prompts,
        "settings" to R.string.export_category_settings,
        "sandbox_home" to R.string.export_category_home,
        "api_keys" to R.string.export_category_api_keys
    )
    var current by remember { mutableStateOf(selectedKeys) }
    val apiKeysChecked = "api_keys" in current
    val anyChecked = current.isNotEmpty()

    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.auto_backup_categories_dialog_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                categoryOptions.forEach { (key, labelRes) ->
                    CheckRow(
                        checked = key in current,
                        onToggle = { checked ->
                            current = if (checked) current + key else current - key
                        },
                        label = stringResource(labelRes)
                    )
                }
                if ("sandbox_home" in current) HomeBackupWarning()
                if (apiKeysChecked) {
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Warning, null, modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(R.string.auto_backup_api_key_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(current) }, enabled = anyChecked) {
                Text(stringResource(R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}
