package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.*
import com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator as CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import com.newoether.agora.data.repository.setHindsightMemoryApiKey
import com.newoether.agora.data.repository.setHindsightMemoryBankId
import com.newoether.agora.data.repository.setHindsightMemoryBaseUrl
import com.newoether.agora.data.repository.setHindsightMemoryEnabled
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.ui.components.clearFocusOnTap
import com.newoether.agora.util.DebugLog
import com.newoether.agora.viewmodel.ChatViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsMemoryPage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val accessSavedMemories by viewModel.settings.accessSavedMemories.collectAsState()
    val accessActiveMemory by viewModel.settings.accessActiveMemory.collectAsState()
    val hindsightSettings by viewModel.settings.hindsightMemory.collectAsState()
    val catalogRevision by viewModel.memoryManager.catalogRevision.collectAsState()
    val activeMemoryRevision by viewModel.memoryManager.activeMemoryRevision.collectAsState()
    val scope = rememberCoroutineScope()
    val unknownError = stringResource(R.string.unknown_error)
    var activeMemoryContent by remember { mutableStateOf("") }
    var memoryFiles by remember { mutableStateOf<List<com.newoether.agora.data.MemoryManager.MemoryFileInfo>>(emptyList()) }
    var memoryLoaded by remember { mutableStateOf(false) }
    var memoryOperationInFlight by remember { mutableStateOf(false) }
    var showFileEditor by remember { mutableStateOf<String?>(null) }
    var fileEditorContent by remember { mutableStateOf("") }
    var fileEditorDesc by remember { mutableStateOf("") }
    var showNewFileDialog by remember { mutableStateOf(false) }
    var newFileName by remember { mutableStateOf("") }
    var newFileContent by remember { mutableStateOf("") }
    var newFileDesc by remember { mutableStateOf("") }
    var showDeleteFileConfirm by remember { mutableStateOf<String?>(null) }

    fun reportMemoryFailure(action: String, error: Throwable) {
        DebugLog.e("SettingsMemory", action, error)
        viewModel.emitSnackbar(error.localizedMessage ?: unknownError)
    }

    LaunchedEffect(catalogRevision, activeMemoryRevision) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                viewModel.memoryManager.getActiveMemory() to viewModel.memoryManager.listFiles()
            }
        }
        loaded.onSuccess { (active, files) ->
            activeMemoryContent = active
            memoryFiles = files
        }.onFailure { error ->
            reportMemoryFailure("Unable to load memories", error)
        }
        memoryLoaded = true
    }
    val showDocFab by viewModel.settings.showDocumentationFab.collectAsState()

    CollapsingSettingsScaffold(
        title = stringResource(R.string.memory_title),
        onBack = onBack,
        floatingActionButton = { if (showDocFab) DocumentationFab("memory.md") }
    ) {
            SettingsGroupColumn {
                SettingsGroup(
                    title = stringResource(R.string.memory_access_title),
                    items = listOf(
                        {
                            SettingsItem(
                                headlineContent = { Text(stringResource(R.string.memory_access_saved)) },
                                supportingContent = { Text(stringResource(R.string.memory_access_saved_desc)) },
                                leadingContent = { Icon(Icons.Rounded.Description, null, tint = MaterialTheme.colorScheme.primary) },
                                trailingContent = {
                                    Switch(checked = accessSavedMemories, onCheckedChange = { viewModel.settings.setAccessSavedMemories(it) })
                                },
                                modifier = Modifier.clickable { viewModel.settings.setAccessSavedMemories(!accessSavedMemories) }
                            )
                        },
                        {
                            SettingsItem(
                                headlineContent = { Text(stringResource(R.string.memory_access_active)) },
                                supportingContent = { Text(stringResource(R.string.memory_access_active_desc)) },
                                leadingContent = { Icon(Icons.Rounded.Memory, null, tint = MaterialTheme.colorScheme.primary) },
                                trailingContent = {
                                    Switch(checked = accessActiveMemory, onCheckedChange = { viewModel.settings.setAccessActiveMemory(it) })
                                },
                                modifier = Modifier.clickable { viewModel.settings.setAccessActiveMemory(!accessActiveMemory) }
                            )
                        }
                    )
                )

                SettingsGroup(
                    title = stringResource(R.string.hindsight_memory_title),
                    items = listOf(
                        {
                            SettingsItem(
                                headlineContent = { Text(stringResource(R.string.hindsight_memory_enable)) },
                                supportingContent = { Text(stringResource(R.string.hindsight_memory_enable_desc)) },
                                leadingContent = { Icon(Icons.Rounded.Memory, null, tint = MaterialTheme.colorScheme.primary) },
                                trailingContent = {
                                    Switch(checked = hindsightSettings.enabled, onCheckedChange = { viewModel.settings.setHindsightMemoryEnabled(it) })
                                },
                                modifier = Modifier.clickable { viewModel.settings.setHindsightMemoryEnabled(!hindsightSettings.enabled) }
                            )
                        },
                        {
                            SettingsIconContent(icon = Icons.Rounded.Link) {
                                HindsightConnectionFields(
                                    initialUrl = hindsightSettings.config.baseUrl,
                                    initialBankId = hindsightSettings.config.bankId,
                                    initialApiKey = hindsightSettings.config.apiKey,
                                    onSave = { url, bankId, apiKey ->
                                        viewModel.settings.setHindsightMemoryBaseUrl(url)
                                        viewModel.settings.setHindsightMemoryBankId(bankId)
                                        viewModel.settings.setHindsightMemoryApiKey(apiKey)
                                    },
                                )
                            }
                        }
                    )
                )

                SettingsGroup(
                    title = stringResource(R.string.memory_active_title),
                    items = listOf(
                        {
                            SettingsItem(
                                headlineContent = { Text(stringResource(R.string.memory_active_context)) },
                                supportingContent = {
                                    if (memoryLoaded) {
                                        Text(
                                            if (activeMemoryContent.isBlank()) stringResource(R.string.memory_active_empty)
                                            else activeMemoryContent.take(100) + if (activeMemoryContent.length > 100) "..." else ""
                                        )
                                    } else {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                        )
                                    }
                                },
                                leadingContent = { Icon(Icons.Rounded.Memory, null, tint = MaterialTheme.colorScheme.primary) },
                                modifier = Modifier.clickable(
                                    enabled = memoryLoaded && !memoryOperationInFlight,
                                ) {
                                    showFileEditor = "ACTIVE_MEMORY"
                                    fileEditorContent = activeMemoryContent
                                }
                            )
                        }
                    )
                )

                SettingsGroup(
                    title = stringResource(R.string.memory_saved_title),
                items = buildList {
                    if (!memoryLoaded) {
                        add {
                            Box(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                )
                            }
                        }
                    } else if (memoryFiles.isEmpty()) {
                        add {
                            SettingsItem(
                                headlineContent = { Text(stringResource(R.string.memory_no_files), color = MaterialTheme.colorScheme.onSurfaceVariant) },
                                supportingContent = { Text(stringResource(R.string.memory_create_hint), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)) },
                                leadingContent = { Icon(Icons.Rounded.Layers, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)) },
                                modifier = Modifier.heightIn(min = 64.dp)
                            )
                        }
                    } else {
                        memoryFiles.forEach { file ->
                            add {
                                var showFileMenu by remember { mutableStateOf(false) }
                                val displayName = file.name.removeSuffix(".md")
                                SettingsItem(
                                    headlineContent = { Text(displayName, fontWeight = FontWeight.Medium) },
                                    supportingContent = if (file.description.isNotBlank()) {{ Text(file.description) }} else null,
                                    leadingContent = { Icon(Icons.Rounded.Description, null, tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)) },
                                    trailingContent = {
                                        Box {
                                            IconButton(onClick = { showFileMenu = true }) {
                                                Icon(
                                                    Icons.Rounded.MoreVert,
                                                    stringResource(R.string.menu),
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            AgoraDropdownMenu(
                                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                                tonalElevation = 16.dp,
                                                expanded = showFileMenu,
                                                onDismissRequest = { showFileMenu = false }
                                            ) {
                                                AgoraDropdownMenuItem(
                                                    text = { Text(stringResource(R.string.provider_edit)) },
                                                    leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                                                    onClick = {
                                                        showFileMenu = false
                                                        if (!memoryOperationInFlight) {
                                                            memoryOperationInFlight = true
                                                            scope.launch {
                                                                val loaded = withContext(Dispatchers.IO) {
                                                                    runCatching {
                                                                        viewModel.memoryManager.readFile(file.name) to
                                                                            viewModel.memoryManager.getDescription(file.name)
                                                                    }
                                                                }
                                                                loaded.onSuccess { (content, description) ->
                                                                    fileEditorContent = content
                                                                    fileEditorDesc = description
                                                                    showFileEditor = file.name
                                                                }.onFailure { error ->
                                                                    reportMemoryFailure(
                                                                        "Unable to open memory file",
                                                                        error,
                                                                    )
                                                                }
                                                                memoryOperationInFlight = false
                                                            }
                                                        }
                                                    },
                                                    enabled = !memoryOperationInFlight,
                                                )
                                                AgoraDropdownMenuItem(
                                                    text = { Text(stringResource(R.string.provider_delete), color = MaterialTheme.colorScheme.error) },
                                                    leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                                    onClick = {
                                                        showFileMenu = false
                                                        showDeleteFileConfirm = file.name
                                                    }
                                                )
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                    add {
                        SettingsAddItem(
                            label = stringResource(R.string.memory_add),
                            enabled = memoryLoaded && !memoryOperationInFlight,
                            onClick = { showNewFileDialog = true },
                        )
                    }
                }
            )
            }
            if (showDocFab) { Spacer(modifier = Modifier.height(80.dp)) }
    }

    // Delete file confirmation
    showDeleteFileConfirm?.let { fileName ->
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { showDeleteFileConfirm = null },
            title = { Text(stringResource(R.string.memory_delete_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.memory_delete_text, fileName)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (!memoryOperationInFlight) {
                            memoryOperationInFlight = true
                            scope.launch {
                                val deleted = withContext(Dispatchers.IO) {
                                    runCatching {
                                        viewModel.memoryManager.deleteFile(fileName)
                                        viewModel.memoryManager.listFiles()
                                    }
                                }
                                deleted.onSuccess { files ->
                                    memoryFiles = files
                                    showDeleteFileConfirm = null
                                }.onFailure { error ->
                                    reportMemoryFailure("Unable to delete memory file", error)
                                }
                                memoryOperationInFlight = false
                            }
                        }
                    },
                    enabled = !memoryOperationInFlight,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text(stringResource(R.string.provider_delete)) }
            },
            dismissButton = { TextButton(onClick = { showDeleteFileConfirm = null }) { Text(stringResource(R.string.provider_cancel)) } }
        )
    }

    // File Editor Dialog
    showFileEditor?.let { fileName ->
        val isActiveMemory = fileName == "ACTIVE_MEMORY"
        var editFileName by remember { mutableStateOf(if (isActiveMemory) "" else fileName.removeSuffix(".md")) }
        var editContent by remember { mutableStateOf(fileEditorContent) }
        var editDesc by remember { mutableStateOf(fileEditorDesc) }

        AlertDialog(
            modifier = Modifier.clearFocusOnTap(),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = {
                showFileEditor = null
                fileEditorContent = ""
                fileEditorDesc = ""
            },
            title = { Text(if (isActiveMemory) stringResource(R.string.memory_edit_active) else stringResource(R.string.memory_edit), fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    if (isActiveMemory) {
                        Text(
                            stringResource(R.string.memory_active_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                    } else {
                        OutlinedTextField(
                            value = editFileName,
                            onValueChange = { editFileName = it },
                            label = { Text(stringResource(R.string.memory_title_hint)) },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                    if (!isActiveMemory) {
                        OutlinedTextField(
                            value = editDesc,
                            onValueChange = { editDesc = it },
                            label = { Text(stringResource(R.string.memory_desc_hint)) },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                    OutlinedTextField(
                        value = editContent,
                        onValueChange = { editContent = it },
                        label = { Text(stringResource(R.string.memory_content_hint)) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 200.dp, max = 400.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace
                        )
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (!memoryOperationInFlight) {
                            val contentSnapshot = editContent
                            val descriptionSnapshot = editDesc
                            val editedName = editFileName.trim()
                            val newName = editedName.takeIf {
                                !isActiveMemory && it != fileName.removeSuffix(".md")
                            }
                            memoryOperationInFlight = true
                            scope.launch {
                                val saved = withContext(Dispatchers.IO) {
                                    runCatching {
                                        if (isActiveMemory) {
                                            viewModel.memoryManager.updateActiveMemory(contentSnapshot, "replace")
                                            viewModel.memoryManager.getActiveMemory() to null
                                        } else {
                                            viewModel.memoryManager.editFile(
                                                name = fileName,
                                                content = contentSnapshot,
                                                newName = newName,
                                                description = descriptionSnapshot,
                                            )
                                            null to viewModel.memoryManager.listFiles()
                                        }
                                    }
                                }
                                saved.onSuccess { (active, files) ->
                                    if (active != null) activeMemoryContent = active
                                    if (files != null) memoryFiles = files
                                    showFileEditor = null
                                    fileEditorContent = ""
                                    fileEditorDesc = ""
                                }.onFailure { error ->
                                    reportMemoryFailure("Unable to save memory", error)
                                }
                                memoryOperationInFlight = false
                            }
                        }
                    },
                    enabled = !memoryOperationInFlight &&
                        (isActiveMemory || editFileName.isNotBlank()),
                ) { Text(stringResource(R.string.provider_save)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showFileEditor = null
                    fileEditorContent = ""
                    fileEditorDesc = ""
                }) { Text(stringResource(R.string.provider_cancel)) }
            }
        )
    }

    // New File Dialog
    if (showNewFileDialog) {
        AlertDialog(
            modifier = Modifier.clearFocusOnTap(),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { showNewFileDialog = false },
            title = { Text(stringResource(R.string.memory_add_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = newFileName,
                        onValueChange = { newFileName = it },
                        label = { Text(stringResource(R.string.memory_title_hint)) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = newFileDesc,
                        onValueChange = { newFileDesc = it },
                        label = { Text(stringResource(R.string.memory_desc_hint)) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = newFileContent,
                        onValueChange = { newFileContent = it },
                        label = { Text(stringResource(R.string.memory_content_hint)) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 150.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (newFileName.isNotBlank() && !memoryOperationInFlight) {
                            val nameSnapshot = newFileName
                            val contentSnapshot = newFileContent
                            val descriptionSnapshot = newFileDesc
                            memoryOperationInFlight = true
                            scope.launch {
                                val created = withContext(Dispatchers.IO) {
                                    runCatching {
                                        viewModel.memoryManager.createFile(
                                            nameSnapshot,
                                            contentSnapshot,
                                            descriptionSnapshot,
                                        )
                                        viewModel.memoryManager.listFiles()
                                    }
                                }
                                created.onSuccess { files ->
                                    memoryFiles = files
                                    showNewFileDialog = false
                                    newFileName = ""
                                    newFileContent = ""
                                    newFileDesc = ""
                                }.onFailure { error ->
                                    reportMemoryFailure("Unable to create memory file", error)
                                }
                                memoryOperationInFlight = false
                            }
                        }
                    },
                    enabled = newFileName.isNotBlank() && !memoryOperationInFlight,
                ) { Text(stringResource(R.string.memory_create)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showNewFileDialog = false
                    newFileName = ""
                    newFileContent = ""
                    newFileDesc = ""
                }) { Text(stringResource(R.string.provider_cancel)) }
            }
        )
    }
}

@Composable
private fun HindsightConnectionFields(
    initialUrl: String,
    initialBankId: String,
    initialApiKey: String,
    onSave: (url: String, bankId: String, apiKey: String) -> Unit,
) {
    var url by remember(initialUrl) { mutableStateOf(initialUrl) }
    var bankId by remember(initialBankId) { mutableStateOf(initialBankId) }
    var apiKey by remember(initialApiKey) { mutableStateOf(initialApiKey) }
    val urlValid = url.isBlank() || url.trim().startsWith("http://") || url.trim().startsWith("https://")
    val changed = url.trim() != initialUrl.trim() ||
        bankId.trim() != initialBankId.trim() ||
        apiKey != initialApiKey
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        McpLabeledField(
            label = stringResource(R.string.hindsight_memory_base_url),
            value = url,
            onValueChange = { url = it },
            isError = !urlValid,
            keyboardType = KeyboardType.Uri,
            placeholder = "https://api.hindsight.ai",
        )
        McpLabeledField(
            label = stringResource(R.string.hindsight_memory_bank_id),
            value = bankId,
            onValueChange = { bankId = it },
        )
        McpLabeledField(
            label = stringResource(R.string.hindsight_memory_api_key),
            value = apiKey,
            onValueChange = { apiKey = it },
            password = true,
        )
        TextButton(
            onClick = { onSave(url.trim(), bankId.trim(), apiKey) },
            enabled = urlValid && changed,
        ) {
            Icon(Icons.Rounded.Save, stringResource(R.string.save))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.save))
        }
    }
}
