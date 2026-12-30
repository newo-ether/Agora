package com.newoether.agora.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.DefaultSystemPrompt
import com.newoether.agora.data.PromptTemplateItem
import com.newoether.agora.data.SystemPromptEntry
import com.newoether.agora.data.repository.PromptSave
import com.newoether.agora.data.repository.SystemPromptSettings
import com.newoether.agora.ui.common.LocalSnackbarMessage
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.DialogWindowEdgeToEdge
import com.newoether.agora.ui.components.sheetOptionClickable
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.ui.motion.MotionAwareModalBottomSheet as ModalBottomSheet
import java.util.UUID
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private class PromptEditor(val entry: SystemPromptEntry, val creating: Boolean)

private const val DUPLICATE_TITLE_TOKEN = "__AGORA_PROMPT_TITLE__"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsPromptsPage(
    prompts: SystemPromptSettings,
    documentation: StateFlow<Boolean>,
    onBack: () -> Unit,
) {
    val emitSnackbar = LocalSnackbarMessage.current
    val (systemPrompts, activeSystemPromptId) = prompts.catalog.collectAsState().value
    var saving by remember { mutableStateOf(false) }
    val showDocFab by documentation.collectAsState()
    var editingEntry by remember { mutableStateOf<PromptEditor?>(null) }
    var showDeletePromptConfirm by remember { mutableStateOf<SystemPromptEntry?>(null) }
    var showTemplatePicker by remember { mutableStateOf(false) }
    var templateActionInFlight by remember { mutableStateOf(false) }
    var templateActionGeneration by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun report(result: PromptSave) {
        if (result != PromptSave.SAVED) emitSnackbar(
            context.getString(if (result == PromptSave.STALE) R.string.lib_stale else R.string.img_save_failed),
        )
    }
    val motionPolicy = LocalAgoraMotionPolicy.current
    val templateSheetState = rememberModalBottomSheetState()
    val duplicateTitleTemplate = stringResource(
        R.string.prompts_duplicate_title,
        DUPLICATE_TITLE_TOKEN,
    )

    // Start the destination transition and sheet dismissal from the same tap. Keep the sheet
    // composed until its hide animation completes so neither surface pops out mid-transition.
    val pickTemplate: (SystemPromptEntry) -> Unit = { entry ->
        if (!templateActionInFlight) {
            templateActionInFlight = true
            val actionGeneration = ++templateActionGeneration
            editingEntry = PromptEditor(entry, creating = true)
            if (motionPolicy.allowSpatialTransitions) {
                scope.launch {
                    try {
                        templateSheetState.hide()
                    } finally {
                        if (templateActionGeneration == actionGeneration) {
                            showTemplatePicker = false
                            templateActionInFlight = false
                        }
                    }
                }
            } else {
                showTemplatePicker = false
                templateActionInFlight = false
            }
        }
    }

    BackHandler(enabled = editingEntry != null) {
        if (!saving) editingEntry = null
    }

    GuardedAnimatedContent(
        targetState = editingEntry,
        forward = editingEntry != null,
        contentKey = { editor -> editor?.entry?.id },
    ) { editor ->
        if (editor != null) {
            SettingsSecondaryPane {
                SystemPromptEditorPage(
                    entry = editor.entry,
                    isNew = editor.creating,
                    saveEnabled = !saving,
                    onSave = { title, systemItems, userItems, assistantItems ->
                        if (!saving && editingEntry === editor) {
                            saving = true
                            val pending = prompts.save(
                                editor.entry, editor.creating, title, systemItems, userItems, assistantItems,
                            )
                            scope.launch {
                                try {
                                    val result = pending.await()
                                    if (editingEntry === editor) {
                                        report(result)
                                        if (result == PromptSave.SAVED) editingEntry = null
                                    }
                                } finally {
                                    saving = false
                                }
                            }
                        }
                    },
                    onBack = { if (!saving && editingEntry === editor) editingEntry = null },
                    showDocFab = showDocFab,
                )
            }
        } else {
            PromptList(
                systemPrompts = systemPrompts,
                activeSystemPromptId = activeSystemPromptId,
                onSelectPrompt = { entry ->
                    val pending = prompts.select(entry)
                    scope.launch { report(pending.await()) }
                },
                onEdit = { editingEntry = PromptEditor(it, creating = false) },
                onDuplicate = { entry ->
                    val copyTitle = duplicateTitleTemplate.replace(
                        DUPLICATE_TITLE_TOKEN,
                        entry.title,
                    )
                    editingEntry = PromptEditor(entry.duplicateAsDraft(copyTitle), creating = true)
                },
                onAdd = {
                    templateActionGeneration += 1
                    templateActionInFlight = false
                    showTemplatePicker = true
                },
                onDeleteRequest = { showDeletePromptConfirm = it },
                onBack = onBack
            )
        }
    }

    if (showTemplatePicker) {
        ModalBottomSheet(
            onDismissRequest = {
                templateActionGeneration += 1
                templateActionInFlight = false
                showTemplatePicker = false
            },
            sheetState = templateSheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ) {
            DialogWindowEdgeToEdge()
            Text(
                text = stringResource(R.string.prompts_template_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            SettingsItem(
                headlineContent = { Text(stringResource(R.string.prompts_template_blank), fontWeight = FontWeight.Medium) },
                supportingContent = { Text(stringResource(R.string.prompts_template_blank_desc), color = MaterialTheme.colorScheme.onSurfaceVariant) },
                leadingContent = {
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                },
                startPadding = SETTINGS_ITEM_SHEET_PADDING,
                endPadding = SETTINGS_ITEM_SHEET_PADDING,
                modifier = Modifier.fillMaxWidth().sheetOptionClickable(
                    enabled = !templateActionInFlight,
                ) {
                    pickTemplate(SystemPromptEntry(title = ""))
                }
            )
            SettingsItem(
                headlineContent = { Text(stringResource(R.string.prompts_template_default), fontWeight = FontWeight.Medium) },
                supportingContent = { Text(stringResource(R.string.prompts_template_default_desc), color = MaterialTheme.colorScheme.onSurfaceVariant) },
                leadingContent = {
                    Icon(Icons.Rounded.Psychology, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                },
                startPadding = SETTINGS_ITEM_SHEET_PADDING,
                endPadding = SETTINGS_ITEM_SHEET_PADDING,
                modifier = Modifier.fillMaxWidth().sheetOptionClickable(
                    enabled = !templateActionInFlight,
                ) {
                    pickTemplate(
                        DefaultSystemPrompt.create(java.util.Locale.getDefault()).copy(title = ""),
                    )
                }
            )
            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    showDeletePromptConfirm?.let { entry ->
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { showDeletePromptConfirm = null },
            title = { Text(stringResource(R.string.prompts_delete_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.prompts_delete_text, entry.title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (showDeletePromptConfirm === entry) {
                            showDeletePromptConfirm = null
                            val pending = prompts.delete(entry)
                            scope.launch { report(pending.await()) }
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text(stringResource(R.string.provider_delete)) }
            },
            dismissButton = { TextButton(onClick = { showDeletePromptConfirm = null }) { Text(stringResource(R.string.provider_cancel)) } }
        )
    }
}

private fun SystemPromptEntry.duplicateAsDraft(title: String): SystemPromptEntry =
    copy(
        id = UUID.randomUUID().toString(),
        title = title,
        content = "",
        systemItems = resolvedSystemItems.copyWithNewIds(),
        userItems = resolvedUserItems.copyWithNewIds(),
        assistantItems = resolvedAssistantItems.copyWithNewIds(),
        userPrependItems = emptyList(),
        userPostpendItems = emptyList(),
    )

private fun List<PromptTemplateItem>.copyWithNewIds(): List<PromptTemplateItem> =
    map { it.copy(id = UUID.randomUUID().toString()) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PromptList(
    systemPrompts: List<SystemPromptEntry>,
    activeSystemPromptId: String?,
    onSelectPrompt: (SystemPromptEntry) -> Unit,
    onEdit: (SystemPromptEntry) -> Unit,
    onDuplicate: (SystemPromptEntry) -> Unit,
    onAdd: () -> Unit,
    onDeleteRequest: (SystemPromptEntry) -> Unit,
    onBack: () -> Unit
) {
    CollapsingSettingsScaffold(
        title = stringResource(R.string.prompts_title),
        onBack = onBack
    ) {
            val promptItems: List<@Composable () -> Unit> = buildList {
                if (systemPrompts.isEmpty()) {
                    add {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.prompts_empty_title), color = MaterialTheme.colorScheme.onSurfaceVariant) },
                            supportingContent = { Text(stringResource(R.string.prompts_empty_desc), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)) },
                            leadingContent = { Icon(Icons.Rounded.Psychology, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)) },
                            modifier = Modifier.heightIn(min = 64.dp)
                        )
                    }
                }
                systemPrompts.forEach { entry ->
                    add {
                        var showMenu by remember { mutableStateOf(false) }
                        SettingsItem(
                            headlineContent = { Text(entry.title, fontWeight = FontWeight.Medium) },
                            supportingContent = {
                                val preview = entry.resolvedSystemItems
                                    .firstOrNull { it.value.isNotBlank() }
                                    ?.value
                                    ?: entry.content
                                val text = preview.ifBlank { stringResource(R.string.prompts_empty_preview) }
                                Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            leadingContent = {
                                RadioButton(selected = entry.id == activeSystemPromptId, onClick = { onSelectPrompt(entry) }, modifier = Modifier.size(24.dp))
                            },
                            trailingContent = {
                                Box {
                                    IconButton(onClick = { showMenu = true }, modifier = Modifier.size(24.dp)) {
                                        Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.options), modifier = Modifier.size(18.dp))
                                    }
                                    AgoraDropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }, containerColor = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 16.dp) {
                                        AgoraDropdownMenuItem(text = { Text(stringResource(R.string.provider_edit)) }, leadingIcon = { Icon(Icons.Rounded.Edit, null) }, onClick = { showMenu = false; onEdit(entry) })
                                        AgoraDropdownMenuItem(text = { Text(stringResource(R.string.prompts_duplicate)) }, leadingIcon = { Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.scale(0.9f)) }, onClick = { showMenu = false; onDuplicate(entry) })
                                        AgoraDropdownMenuItem(text = { Text(stringResource(R.string.provider_delete), color = MaterialTheme.colorScheme.error) }, leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) }, onClick = { showMenu = false; onDeleteRequest(entry) })
                                    }
                                }
                            },
                            leadingSpacing = 16.dp,
                            modifier = Modifier.clickable { onSelectPrompt(entry) }.padding(start = 8.dp)
                        )
                    }
                }

                add {
                    SettingsAddItem(
                        label = stringResource(R.string.prompts_add),
                        onClick = onAdd,
                    )
                }
            }
            SettingsGroupColumn {
                SettingsGroup(title = stringResource(R.string.prompts_title), items = promptItems)
            }
    }
}
