package com.newoether.agora.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.SkillManager
import com.newoether.agora.data.readSkillMarkdown
import com.newoether.agora.data.repository.ToolsSettings
import com.newoether.agora.ui.common.LocalSnackbarMessage
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.DialogWindowEdgeToEdge
import com.newoether.agora.ui.components.clearFocusOnTap
import com.newoether.agora.ui.components.sheetOptionClickable
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator as CircularProgressIndicator
import com.newoether.agora.ui.motion.MotionAwareModalBottomSheet as ModalBottomSheet
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSkillsPage(
    tools: ToolsSettings,
    skillManager: SkillManager,
    documentation: StateFlow<Boolean>,
    onBack: () -> Unit,
) {
    val emitSnackbar = LocalSnackbarMessage.current
    val accessSkills by tools.accessSkills.state.collectAsState()
    val catalogRevision by skillManager.catalogRevision.collectAsState()
    val showDocumentationFab by documentation.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val motionPolicy = LocalAgoraMotionPolicy.current
    val addSkillSheetState = rememberModalBottomSheetState()
    val unknownError = stringResource(R.string.unknown_error)

    var showFileEditor by remember { mutableStateOf<String?>(null) }
    var fileEditorContent by remember { mutableStateOf("") }
    var fileEditorDescription by remember { mutableStateOf("") }

    var showAddSkillSheet by remember { mutableStateOf(false) }
    var addSkillActionInFlight by remember { mutableStateOf(false) }
    var addSkillActionGeneration by remember { mutableStateOf(0L) }
    var showNewFileDialog by remember { mutableStateOf(false) }
    var showDeleteFileConfirm by remember { mutableStateOf<String?>(null) }

    val reportFailure by rememberUpdatedState<(String, Throwable) -> Unit> { action, error ->
        DebugLog.e("SettingsSkills", action, error)
        emitSnackbar(error.localizedMessage ?: unknownError)
    }
    val files = remember(skillManager, scope) {
        SkillFiles(skillManager, scope) { action, error -> reportFailure(action, error) }
    }
    val skillOperationInFlight = files.skillOperationInFlight
    LaunchedEffect(catalogRevision) { files.refresh() }

    val markdownPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            files.mutate("Unable to import skill file", {
                val (fileName, content) = readSkillMarkdown(context, uri)
                createFile(name = fileName, content = content, description = "")
            })
        }
    }

    fun runAddSkillAction(action: () -> Unit) {
        if (addSkillActionInFlight || skillOperationInFlight) return
        addSkillActionInFlight = true
        val actionGeneration = ++addSkillActionGeneration
        action()
        if (motionPolicy.allowSpatialTransitions) {
            scope.launch {
                try {
                    addSkillSheetState.hide()
                } finally {
                    if (addSkillActionGeneration == actionGeneration) {
                        showAddSkillSheet = false
                        addSkillActionInFlight = false
                    }
                }
            }
        } else {
            showAddSkillSheet = false
            addSkillActionInFlight = false
        }
    }

    CollapsingSettingsScaffold(
        title = stringResource(R.string.skills_title),
        onBack = onBack,
        floatingActionButton = {
            if (showDocumentationFab) DocumentationFab("skills.md")
        },
    ) {
        SettingsGroupColumn {
            SettingsGroup(
                title = stringResource(R.string.memory_access_title),
                items = listOf(
                    {
                        SettingsItem(
                            headlineContent = {
                                Text(stringResource(R.string.skills_access))
                            },
                            supportingContent = {
                                Text(stringResource(R.string.skills_access_desc))
                            },
                            leadingContent = {
                                Icon(
                                    Icons.Rounded.Extension,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            },
                            trailingContent = {
                                Switch(
                                    checked = accessSkills,
                                    onCheckedChange = tools.accessSkills::set,
                                )
                            },
                            modifier = Modifier.clickable {
                                tools.accessSkills.set(!accessSkills)
                            },
                        )
                    },
                ),
            )

            SkillCatalogGroup(
                files.skillFiles, files.skillsLoaded, skillOperationInFlight,
                onOpen = { name ->
                    files.open(name) { content, description ->
                        fileEditorContent = content
                        fileEditorDescription = description
                        showFileEditor = name
                    }
                },
                onDelete = { showDeleteFileConfirm = it },
                onAdd = {
                    addSkillActionGeneration += 1
                    addSkillActionInFlight = false
                    showAddSkillSheet = true
                },
            )
        }
        if (showDocumentationFab) {
            Spacer(modifier = Modifier.height(80.dp))
        }
    }

    if (showAddSkillSheet) {
        AddSkillSheet(
            addSkillSheetState, addSkillActionInFlight,
            onDismiss = {
                addSkillActionGeneration += 1
                addSkillActionInFlight = false
                showAddSkillSheet = false
            },
            onImport = {
                runAddSkillAction {
                    markdownPicker.launch(arrayOf("text/markdown", "text/plain", "application/octet-stream"))
                }
            },
            onCreate = { runAddSkillAction { showNewFileDialog = true } },
        )
    }

    showDeleteFileConfirm?.let { name -> DeleteSkillDialog(files, name) { showDeleteFileConfirm = null } }
    showFileEditor?.let { name ->
        EditSkillDialog(files, name, fileEditorContent, fileEditorDescription) {
            showFileEditor = null
            fileEditorContent = ""
            fileEditorDescription = ""
        }
    }
    CreateSkillDialog(files, showNewFileDialog) { showNewFileDialog = false }
}

private class SkillFiles(
    private val manager: SkillManager,
    private val scope: CoroutineScope,
    private val onFailure: (String, Throwable) -> Unit,
) {
    var skillFiles by mutableStateOf<List<SkillManager.SkillFileInfo>>(emptyList())
        private set
    var skillsLoaded by mutableStateOf(false)
        private set
    var skillOperationInFlight by mutableStateOf(false)
        private set

    suspend fun refresh() {
        withContext(Dispatchers.IO) { runCatching { manager.listFiles() } }
            .onSuccess { skillFiles = it }
            .onFailure { onFailure("Unable to load skills", it) }
        skillsLoaded = true
    }

    fun open(name: String, onOpened: (String, String) -> Unit) {
        launch("Unable to open skill file", { readFile(name) to getDescription(name) }) {
            (content, description) -> onOpened(content, description)
        }
    }

    fun mutate(
        failure: String,
        operation: SkillManager.() -> Unit,
        onSaved: () -> Unit = {},
    ) {
        launch(failure, { operation(); listFiles() }) {
            skillFiles = it
            onSaved()
        }
    }

    private fun <T> launch(failure: String, run: SkillManager.() -> T, onSuccess: (T) -> Unit) {
        if (skillOperationInFlight) return
        skillOperationInFlight = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { runCatching { manager.run() } }
                    .onSuccess(onSuccess)
                    .onFailure { onFailure(failure, it) }
            } finally {
                skillOperationInFlight = false
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SkillCatalogGroup(
    skillFiles: List<SkillManager.SkillFileInfo>,
    skillsLoaded: Boolean,
    skillOperationInFlight: Boolean,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit,
    onAdd: () -> Unit,
) {
    SettingsGroup(
        title = stringResource(R.string.skills_saved_title),
        items = buildList {
            if (!skillsLoaded) {
                add {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                }
            } else if (skillFiles.isEmpty()) {
                add {
                    SettingsItem(
                        headlineContent = {
                            Text(
                                stringResource(R.string.skills_empty),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        supportingContent = {
                            Text(
                                stringResource(R.string.skills_create_hint),
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                    alpha = 0.6f,
                                ),
                            )
                        },
                        leadingContent = {
                            Icon(
                                Icons.Rounded.Extension,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                    alpha = 0.4f,
                                ),
                            )
                        },
                        modifier = Modifier.heightIn(min = 64.dp),
                    )
                }
            } else {
                skillFiles.forEach { file ->
                    add {
                        var showFileMenu by remember { mutableStateOf(false) }
                        val displayName = file.name.removeSuffix(".md")
                        SettingsItem(
                            headlineContent = {
                                Text(
                                    displayName,
                                    fontWeight = FontWeight.Medium,
                                )
                            },
                            supportingContent = if (file.description.isNotBlank()) {
                                { Text(file.description) }
                            } else {
                                null
                            },
                            leadingContent = {
                                Icon(
                                    Icons.Rounded.Extension,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary.copy(
                                        alpha = 0.6f,
                                    ),
                                )
                            },
                            trailingContent = {
                                Box {
                                    IconButton(
                                        onClick = { showFileMenu = true },
                                        enabled = !skillOperationInFlight,
                                    ) {
                                        Icon(
                                            Icons.Rounded.MoreVert,
                                            stringResource(R.string.menu),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    AgoraDropdownMenu(
                                        containerColor =
                                            MaterialTheme.colorScheme.surfaceContainer,
                                        tonalElevation = 16.dp,
                                        expanded = showFileMenu,
                                        onDismissRequest = { showFileMenu = false },
                                    ) {
                                        AgoraDropdownMenuItem(
                                            text = {
                                                Text(
                                                    stringResource(
                                                        R.string.provider_edit,
                                                    ),
                                                )
                                            },
                                            leadingIcon = {
                                                Icon(Icons.Rounded.Edit, null)
                                            },
                                            enabled = !skillOperationInFlight,
                                            onClick = {
                                                showFileMenu = false
                                                    onOpen(file.name)
                                            },
                                        )
                                        AgoraDropdownMenuItem(
                                            text = {
                                                Text(
                                                    stringResource(
                                                        R.string.provider_delete,
                                                    ),
                                                    color =
                                                        MaterialTheme.colorScheme.error,
                                                )
                                            },
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Rounded.Delete,
                                                    contentDescription = null,
                                                    tint =
                                                        MaterialTheme.colorScheme.error,
                                                )
                                            },
                                            enabled = !skillOperationInFlight,
                                            onClick = {
                                                showFileMenu = false
                                                onDelete(file.name)
                                            },
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            }
            add {
                SettingsAddItem(
                    label = stringResource(R.string.skills_add),
                    enabled = skillsLoaded && !skillOperationInFlight,
                    onClick = onAdd,
                )
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddSkillSheet(
    addSkillSheetState: SheetState,
    addSkillActionInFlight: Boolean,
    onDismiss: () -> Unit,
    onImport: () -> Unit,
    onCreate: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = addSkillSheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        DialogWindowEdgeToEdge()
        Text(
            text = stringResource(R.string.skills_add),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        Spacer(modifier = Modifier.height(8.dp))
        SettingsItem(
            headlineContent = {
                Text(
                    stringResource(R.string.skills_add_from_markdown),
                    fontWeight = FontWeight.Medium,
                )
            },
            supportingContent = {
                Text(
                    stringResource(R.string.skills_add_from_markdown_desc),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            leadingContent = {
                Icon(
                    Icons.Rounded.Description,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            startPadding = SETTINGS_ITEM_SHEET_PADDING,
            endPadding = SETTINGS_ITEM_SHEET_PADDING,
            modifier = Modifier
                .fillMaxWidth()
                .sheetOptionClickable(enabled = !addSkillActionInFlight) {
                    onImport()
                },
        )
        SettingsItem(
            headlineContent = {
                Text(
                    stringResource(R.string.skills_add_manually),
                    fontWeight = FontWeight.Medium,
                )
            },
            supportingContent = {
                Text(
                    stringResource(R.string.skills_add_manually_desc),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            leadingContent = {
                Icon(
                    Icons.Rounded.Edit,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            startPadding = SETTINGS_ITEM_SHEET_PADDING,
            endPadding = SETTINGS_ITEM_SHEET_PADDING,
            modifier = Modifier
                .fillMaxWidth()
                .sheetOptionClickable(enabled = !addSkillActionInFlight) {
                    onCreate()
                },
        )
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun DeleteSkillDialog(
    files: SkillFiles,
    fileName: String,
    dismiss: () -> Unit,
) {
    val skillOperationInFlight = files.skillOperationInFlight
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        onDismissRequest = {
            if (!skillOperationInFlight) dismiss()
        },
        title = {
            Text(
                stringResource(R.string.skills_delete_title),
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Text(stringResource(R.string.skills_delete_message, fileName))
        },
        confirmButton = {
            TextButton(
                onClick = {
                    files.mutate("Unable to delete skill file", { deleteFile(fileName) }, dismiss)
                },
                enabled = !skillOperationInFlight,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) {
                Text(stringResource(R.string.provider_delete))
            }
        },
        dismissButton = {
            TextButton(
                onClick = { dismiss() },
                enabled = !skillOperationInFlight,
            ) {
                Text(stringResource(R.string.provider_cancel))
            }
        },
    )
}

@Composable
private fun EditSkillDialog(
    files: SkillFiles,
    fileName: String,
    fileEditorContent: String,
    fileEditorDescription: String,
    dismiss: () -> Unit,
) {
    val skillOperationInFlight = files.skillOperationInFlight
    var editFileName by remember {
        mutableStateOf(fileName.removeSuffix(".md"))
    }
    var editDescription by remember {
        mutableStateOf(fileEditorDescription)
    }
    var editContent by remember {
        mutableStateOf(fileEditorContent)
    }

    AlertDialog(
        modifier = Modifier.clearFocusOnTap(),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        onDismissRequest = {
            if (!skillOperationInFlight) {
                dismiss()
            }
        },
        title = {
            Text(
                stringResource(R.string.skills_edit),
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = editFileName,
                    onValueChange = { editFileName = it },
                    label = { Text(stringResource(R.string.skills_name)) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = editDescription,
                    onValueChange = { editDescription = it },
                    label = {
                        Text(stringResource(R.string.skills_description))
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = editContent,
                    onValueChange = { editContent = it },
                    label = { Text(stringResource(R.string.skills_content)) },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 200.dp, max = 400.dp),
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                    ),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!skillOperationInFlight) {
                        val contentSnapshot = editContent
                        val descriptionSnapshot = editDescription
                        val editedName = editFileName.trim()
                        val newName = editedName.takeIf {
                            it != fileName.removeSuffix(".md")
                        }
                        files.mutate("Unable to save skill file", {
                            editFile(fileName, contentSnapshot, newName = newName, description = descriptionSnapshot)
                        }, dismiss)
                    }
                },
                enabled =
                    !skillOperationInFlight && editFileName.isNotBlank(),
            ) {
                Text(stringResource(R.string.provider_save))
            }
        },
        dismissButton = {
            TextButton(
                onClick = dismiss,
                enabled = !skillOperationInFlight,
            ) {
                Text(stringResource(R.string.provider_cancel))
            }
        },
    )
}

@Composable
private fun CreateSkillDialog(
    files: SkillFiles,
    showNewFileDialog: Boolean,
    dismiss: () -> Unit,
) {
    val skillOperationInFlight = files.skillOperationInFlight
    var newFileName by remember { mutableStateOf("") }
    var newFileDescription by remember { mutableStateOf("") }
    var newFileContent by remember { mutableStateOf("") }
    if (showNewFileDialog) {
        AlertDialog(
            modifier = Modifier.clearFocusOnTap(),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = {
                if (!skillOperationInFlight) dismiss()
            },
            title = {
                Text(
                    stringResource(R.string.skills_add),
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = newFileName,
                        onValueChange = { newFileName = it },
                        label = { Text(stringResource(R.string.skills_name)) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = newFileDescription,
                        onValueChange = { newFileDescription = it },
                        label = {
                            Text(stringResource(R.string.skills_description))
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = newFileContent,
                        onValueChange = { newFileContent = it },
                        label = { Text(stringResource(R.string.skills_content)) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 150.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                        ),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (newFileName.isNotBlank() && !skillOperationInFlight) {
                            val nameSnapshot = newFileName
                            val descriptionSnapshot = newFileDescription
                            val contentSnapshot = newFileContent
                            files.mutate("Unable to create skill file", {
                                createFile(name = nameSnapshot, content = contentSnapshot, description = descriptionSnapshot)
                            }) {
                                dismiss()
                                newFileName = ""
                                newFileDescription = ""
                                newFileContent = ""
                            }
                        }
                    },
                    enabled =
                        newFileName.isNotBlank() && !skillOperationInFlight,
                ) {
                    Text(stringResource(R.string.skills_create))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        dismiss()
                        newFileName = ""
                        newFileDescription = ""
                        newFileContent = ""
                    },
                    enabled = !skillOperationInFlight,
                ) {
                    Text(stringResource(R.string.provider_cancel))
                }
            },
        )
    }
}
