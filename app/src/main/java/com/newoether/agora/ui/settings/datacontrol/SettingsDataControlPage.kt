package com.newoether.agora.ui.settings.datacontrol

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.BackupSettingsSnapshot
import com.newoether.agora.data.ConversationDeletionTarget
import com.newoether.agora.data.DataExporter
import com.newoether.agora.ui.settings.CollapsingSettingsScaffold
import com.newoether.agora.ui.settings.DocumentationFab
import com.newoether.agora.ui.settings.GuardedAnimatedContent
import com.newoether.agora.ui.settings.SettingsGroup
import com.newoether.agora.ui.settings.SettingsGroupColumn
import com.newoether.agora.ui.settings.SettingsItem
import com.newoether.agora.ui.settings.SettingsSecondaryPane
import com.newoether.agora.viewmodel.DataControlController
import com.newoether.agora.viewmodel.ImportExportManager
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@Composable
internal fun SettingsDataControlPage(
    dataControl: DataControlController,
    importExport: ImportExportManager,
    preferences: StateFlow<BackupSettingsSnapshot>,
    deleteConversation: (ConversationDeletionTarget, (Boolean) -> Unit) -> Boolean,
    documentation: StateFlow<Boolean>,
    onBack: () -> Unit,
) {
    var showStorage by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showStorage) { showStorage = false }
    GuardedAnimatedContent(targetState = showStorage, forward = showStorage) { storage ->
        if (storage) {
            SettingsSecondaryPane {
                SettingsStoragePage(dataControl, deleteConversation, onBack = { showStorage = false })
            }
        } else {
            DataControlRootPage(
                dataControl, importExport, preferences, documentation,
                onBack = onBack,
                onOpenStorage = { showStorage = true },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DataControlRootPage(
    dataControl: DataControlController,
    importExport: ImportExportManager,
    preferences: StateFlow<BackupSettingsSnapshot>,
    documentation: StateFlow<Boolean>,
    onBack: () -> Unit,
    onOpenStorage: () -> Unit,
) {
    val conversationCount by dataControl.conversationCount.collectAsState()
    val memoryCount by dataControl.memoryCount.collectAsState()
    val promptCount by dataControl.systemPromptCount.collectAsState()
    val importManifest by importExport.importManifest.collectAsState()
    val importPreview by importExport.importPreview.collectAsState()
    var showExportDialog by remember { mutableStateOf(false) }
    var showImportPreviewDialog by remember { mutableStateOf(false) }
    var importUri by remember { mutableStateOf<Uri?>(null) }
    var invalidImportMessage by remember { mutableStateOf<String?>(null) }

    val claude = remember { ExternalImportDraft() }
    val gpt = remember { ExternalImportDraft() }

    LaunchedEffect(Unit) { dataControl.refreshCounts() }

    // Capture export selections so they survive the SAF picker flow
    var pendingExportCategories by remember { mutableStateOf<Set<DataExporter.ExportCategory>>(emptySet()) }
    var pendingExportIncludeApiKeys by remember { mutableStateOf(false) }

    // SAF launchers
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null && pendingExportCategories.isNotEmpty()) {
            importExport.exportData(uri, pendingExportCategories, pendingExportIncludeApiKeys)
            pendingExportCategories = emptySet()
            pendingExportIncludeApiKeys = false
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            importUri = uri
            importExport.previewImport(uri)
        }
    }


    val claudeChatLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            claude.uri = uri
            importExport.previewClaudeChat(uri)
        }
    }
    val gptChatLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            gpt.uri = uri
            importExport.previewGptChat(uri)
        }
    }

    val importPreviewLoading by importExport.importPreviewLoading.collectAsState()
    // Show import preview dialog when preview is loaded
    LaunchedEffect(importPreview, importPreviewLoading) {
        if (importPreview != null && !importPreviewLoading) {
            showImportPreviewDialog = true
        }
    }

    val showDocFab by documentation.collectAsState()
    Box(modifier = Modifier.fillMaxSize()) {
        DataControlSections(
            onBack, onOpenStorage, showDocFab,
            onImport = { importLauncher.launch(arrayOf("application/zip", "*/*")) },
            onExport = { showExportDialog = true },
            onClaude = { claudeChatLauncher.launch(arrayOf("application/zip", "*/*")) },
            onGpt = { gptChatLauncher.launch(arrayOf("application/zip", "*/*")) },
            backup = { AutoBackupSection(preferences, dataControl.backup) },
        )
        TransferProgress(importExport)
    }
    // Export dialog
    if (showExportDialog) {
        ExportDataDialog(
            conversationCount = conversationCount,
            memoryCount = memoryCount,
            promptCount = promptCount,
            onDismiss = { showExportDialog = false },
            onExport = { categories, includeApiKeys ->
                showExportDialog = false
                pendingExportCategories = categories
                pendingExportIncludeApiKeys = includeApiKeys
                val filename = "Agora_export_${java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())}.agora"
                exportLauncher.launch(filename)
            }
        )
    }

    // Invalid import error
    if (invalidImportMessage != null) {
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { invalidImportMessage = null },
            title = { Text(stringResource(R.string.data_import_title), fontWeight = FontWeight.Bold) },
            text = { Text(invalidImportMessage!!) },
            confirmButton = {
                TextButton(onClick = { invalidImportMessage = null }) {
                    Text(stringResource(R.string.provider_close))
                }
            }
        )
    }

    // Import preview dialog
    if (showImportPreviewDialog && importPreview != null && importManifest != null) {
        ImportPreviewDialog(
            manifest = importManifest!!,
            preview = importPreview!!,
            onDismiss = {
                showImportPreviewDialog = false
                importExport.clearImportState()
            },
            onImport = { decisions ->
                showImportPreviewDialog = false
                importUri?.let { importExport.importData(it, decisions) }
            }
        )
    }

    ExternalImportDialogs(importExport, claude, gpt)
}

@Composable
private fun DataControlSections(
    onBack: () -> Unit,
    onOpenStorage: () -> Unit,
    showDocFab: Boolean,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onClaude: () -> Unit,
    onGpt: () -> Unit,
    backup: @Composable () -> Unit,
) {
    CollapsingSettingsScaffold(
        title = stringResource(R.string.settings_data_control),
        onBack = onBack,
        floatingActionButton = { if (showDocFab) DocumentationFab("import-export.md") }
    ) {
        // Import/Export group
        SettingsGroupColumn {
            SettingsGroup(title = stringResource(R.string.settings_data_control), items = listOf(
                {
                    SettingsItem(
                        headlineContent = { Text(stringResource(R.string.data_import_title)) },
                        supportingContent = { Text(stringResource(R.string.data_import_subtitle)) },
                        leadingContent = {
                            Icon(Icons.Rounded.Download, null, tint = MaterialTheme.colorScheme.primary)
                        },
                        modifier = Modifier.clickable(onClick = onImport)
                    )
                },
                {
                    SettingsItem(
                        headlineContent = { Text(stringResource(R.string.data_export_title)) },
                        supportingContent = { Text(stringResource(R.string.data_export_subtitle)) },
                        leadingContent = {
                            Icon(Icons.Rounded.Upload, null, tint = MaterialTheme.colorScheme.primary)
                        },
                        modifier = Modifier.clickable(onClick = onExport)
                    )
                },
                {
                    SettingsItem(
                        headlineContent = { Text(stringResource(R.string.storage_title)) },
                        supportingContent = { Text(stringResource(R.string.storage_subtitle)) },
                        leadingContent = {
                            Icon(Icons.Rounded.Storage, null, tint = MaterialTheme.colorScheme.primary)
                        },
                        modifier = Modifier.clickable(onClick = onOpenStorage)
                    )
                }
            ))

            // Third party group
            SettingsGroup(title = stringResource(R.string.third_party_import), items = listOf(
                {
                    SettingsItem(
                        headlineContent = { Text(stringResource(R.string.gpt_import_title)) },
                        supportingContent = { Text(stringResource(R.string.gpt_import_subtitle)) },
                        leadingContent = {
                            Icon(Icons.Rounded.Download, null, tint = MaterialTheme.colorScheme.primary)
                        },
                        modifier = Modifier.clickable(onClick = onGpt)
                    )
                },
                {
                    SettingsItem(
                        headlineContent = { Text(stringResource(R.string.claude_import_title)) },
                        supportingContent = { Text(stringResource(R.string.claude_import_subtitle)) },
                        leadingContent = {
                            Icon(Icons.Rounded.Download, null, tint = MaterialTheme.colorScheme.primary)
                        },
                        modifier = Modifier.clickable(onClick = onClaude)
                    )
                }
            ))

            backup()
        }
        if (showDocFab) { Spacer(modifier = Modifier.height(80.dp)) }
    }
}

@Composable
private fun TransferProgress(
    manager: ImportExportManager,
) {
    val exportProgress by manager.exportProgress.collectAsState()
    val importProgress by manager.importProgress.collectAsState()
    val importPreviewLoading by manager.importPreviewLoading.collectAsState()
    val claudeImportProgress by manager.claudeImportProgress.collectAsState()
    val gptImportProgress by manager.gptImportProgress.collectAsState()
    val isExporting = exportProgress != null
    val isImporting = importProgress != null
    val isClaudeImporting = claudeImportProgress != null
    val isGptImporting = gptImportProgress != null
    val isNativeProgressVisible = importPreviewLoading || isExporting || isImporting
    val nativeProgressTitle = when {
        importPreviewLoading -> R.string.loading_label
        isExporting -> R.string.exporting_label
        else -> R.string.importing_label
    }
    val isThirdPartyImporting = isClaudeImporting || isGptImporting
    if (isNativeProgressVisible) {
        NativeDataProgressDialog(
            title = stringResource(nativeProgressTitle),
            progress = when {
                importPreviewLoading -> null
                isExporting -> exportProgress
                else -> importProgress
            },
        )
    }

    if (isThirdPartyImporting) {
        val progress = claudeImportProgress ?: gptImportProgress ?: 0f
        val label = if (isClaudeImporting) {
            stringResource(R.string.claude_import_progress)
        } else {
            stringResource(R.string.gpt_import_progress)
        }
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { },
            title = { Text(label, fontWeight = FontWeight.Bold) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "${(progress * 100).toInt()}%",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = { },
        )
    }
}
