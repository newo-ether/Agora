package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator as CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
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
import com.newoether.agora.data.MemoryManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsMemoryPage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val accessSavedMemories by viewModel.settings.tools.accessSavedMemories.state.collectAsState()
    val accessActiveMemory by viewModel.settings.tools.accessActiveMemory.state.collectAsState()
    val catalogRevision by viewModel.memoryManager.catalogRevision.collectAsState()
    val activeMemoryRevision by viewModel.memoryManager.activeMemoryRevision.collectAsState()
    val scope = rememberCoroutineScope()
    val unknownError = stringResource(R.string.unknown_error)
    var activeMemoryContent by remember { mutableStateOf("") }
    var memoryFiles by remember { mutableStateOf<List<MemoryManager.MemoryFileInfo>>(emptyList()) }
    var memoryLoaded by remember { mutableStateOf(false) }
    var memoryOperationInFlight by remember { mutableStateOf(false) }
    var showFileEditor by remember { mutableStateOf<String?>(null) }
    var fileEditorContent by remember { mutableStateOf("") }
    var fileEditorDesc by remember { mutableStateOf("") }
    var showNewFileDialog by remember { mutableStateOf(false) }
    var showDeleteFileConfirm by remember { mutableStateOf<String?>(null) }

    fun reportMemoryFailure(action: String, error: Throwable) {
        DebugLog.e("SettingsMemory", action, error)
        viewModel.emitSnackbar(error.localizedMessage ?: unknownError)
    }

    fun <T> execute(action: String, operation: MemoryManager.() -> T, success: (T) -> Unit) {
        if (memoryOperationInFlight) return
        memoryOperationInFlight = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { runCatching { viewModel.memoryManager.operation() } }
                    .onSuccess(success)
                    .onFailure { reportMemoryFailure(action, it) }
            } finally {
                memoryOperationInFlight = false
            }
        }
    }

    fun closeEditor() {
        showFileEditor = null
        fileEditorContent = ""
        fileEditorDesc = ""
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
    val showDocFab by viewModel.settings.application.showDocumentationFab.state.collectAsState()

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
                                    Switch(checked = accessSavedMemories, onCheckedChange = { viewModel.settings.tools.accessSavedMemories.set(it) })
                                },
                                modifier = Modifier.clickable { viewModel.settings.tools.accessSavedMemories.set(!accessSavedMemories) }
                            )
                        },
                        {
                            SettingsItem(
                                headlineContent = { Text(stringResource(R.string.memory_access_active)) },
                                supportingContent = { Text(stringResource(R.string.memory_access_active_desc)) },
                                leadingContent = { Icon(Icons.Rounded.Memory, null, tint = MaterialTheme.colorScheme.primary) },
                                trailingContent = {
                                    Switch(checked = accessActiveMemory, onCheckedChange = { viewModel.settings.tools.accessActiveMemory.set(it) })
                                },
                                modifier = Modifier.clickable { viewModel.settings.tools.accessActiveMemory.set(!accessActiveMemory) }
                            )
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

                SavedMemoryGroup(
                    memoryFiles, memoryLoaded, memoryOperationInFlight,
                    onOpen = { name ->
                        execute("Unable to open memory file", { readFile(name) to getDescription(name) }) {
                            (content, description) ->
                            fileEditorContent = content
                            fileEditorDesc = description
                            showFileEditor = name
                        }
                    },
                    onDelete = { showDeleteFileConfirm = it },
                    onAdd = { showNewFileDialog = true },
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
                        execute("Unable to delete memory file", { deleteFile(fileName); listFiles() }) {
                            memoryFiles = it
                            showDeleteFileConfirm = null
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
        EditMemoryDialog(fileName, fileEditorContent, fileEditorDesc, memoryOperationInFlight, ::closeEditor) {
            content, description, newName ->
            execute("Unable to save memory", {
                if (fileName == "ACTIVE_MEMORY") {
                    updateActiveMemory(content, "replace")
                    getActiveMemory() to null
                } else {
                    editFile(name = fileName, content = content, newName = newName, description = description)
                    null to listFiles()
                }
            }) { (active, files) ->
                if (active != null) activeMemoryContent = active
                if (files != null) memoryFiles = files
                closeEditor()
            }
        }
    }
    NewMemoryDialog(showNewFileDialog, memoryOperationInFlight, { showNewFileDialog = false }) {
        name, content, description, onCreated ->
        execute("Unable to create memory file", {
            createFile(name, content, description)
            listFiles()
        }) {
            memoryFiles = it
            onCreated()
        }
    }
}

@Composable
private fun SavedMemoryGroup(
    memoryFiles: List<MemoryManager.MemoryFileInfo>,
    memoryLoaded: Boolean,
    memoryOperationInFlight: Boolean,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit,
    onAdd: () -> Unit,
) {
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
                                                onOpen(file.name)
                                            },
                                            enabled = !memoryOperationInFlight,
                                        )
                                        AgoraDropdownMenuItem(
                                            text = { Text(stringResource(R.string.provider_delete), color = MaterialTheme.colorScheme.error) },
                                            leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                            onClick = {
                                                showFileMenu = false
                                                onDelete(file.name)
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
                    onClick = { onAdd() },
                )
            }
        }
    )
}

@Composable
private fun EditMemoryDialog(
    fileName: String,
    fileEditorContent: String,
    fileEditorDesc: String,
    memoryOperationInFlight: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String, String?) -> Unit,
) {
    val isActiveMemory = fileName == "ACTIVE_MEMORY"
    var editFileName by remember { mutableStateOf(if (isActiveMemory) "" else fileName.removeSuffix(".md")) }
    var editContent by remember { mutableStateOf(fileEditorContent) }
    var editDesc by remember { mutableStateOf(fileEditorDesc) }

    AlertDialog(
        modifier = Modifier.clearFocusOnTap(),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        onDismissRequest = onDismiss,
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
                        onSave(contentSnapshot, descriptionSnapshot, newName)
                    }
                },
                enabled = !memoryOperationInFlight &&
                    (isActiveMemory || editFileName.isNotBlank()),
            ) { Text(stringResource(R.string.provider_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.provider_cancel)) }
        }
    )
}

@Composable
private fun NewMemoryDialog(
    showNewFileDialog: Boolean,
    memoryOperationInFlight: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String, String, () -> Unit) -> Unit,
) {
    var newFileName by remember { mutableStateOf("") }
    var newFileContent by remember { mutableStateOf("") }
    var newFileDesc by remember { mutableStateOf("") }
    if (showNewFileDialog) {
        AlertDialog(
            modifier = Modifier.clearFocusOnTap(),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { onDismiss() },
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
                            onSave(nameSnapshot, contentSnapshot, descriptionSnapshot) {
                                onDismiss()
                                newFileName = ""
                                newFileContent = ""
                                newFileDesc = ""
                            }
                        }
                    },
                    enabled = newFileName.isNotBlank() && !memoryOperationInFlight,
                ) { Text(stringResource(R.string.memory_create)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    onDismiss()
                    newFileName = ""
                    newFileContent = ""
                    newFileDesc = ""
                }) { Text(stringResource(R.string.provider_cancel)) }
            }
        )
    }
}
