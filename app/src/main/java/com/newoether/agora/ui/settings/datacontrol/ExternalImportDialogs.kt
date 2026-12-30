package com.newoether.agora.ui.settings.datacontrol

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.newoether.agora.R
import com.newoether.agora.ui.settings.PillTabSwitcher
import com.newoether.agora.data.DataImporter
import com.newoether.agora.ui.components.optionClickable
import com.newoether.agora.viewmodel.ImportExportManager

internal class ExternalImportDraft {
    var uri: Uri? by mutableStateOf(null)
    var selectedIds by mutableStateOf(emptySet<String>())
    var strategy by mutableStateOf(DataImporter.ImportStrategy.MERGE)
    var previewVisible by mutableStateOf(false)
    var successVisible by mutableStateOf(false)

    fun begin(ids: Set<String>) {
        selectedIds = ids
        strategy = DataImporter.ImportStrategy.MERGE
        previewVisible = true
    }

    fun select(id: String, checked: Boolean) {
        selectedIds = if (checked) selectedIds + id else selectedIds - id
    }
}

private data class ExternalConversation(val uuid: String, val title: String, val messageCount: Int)
private data class Replacement(val draft: ExternalImportDraft, val selectedIds: Set<String>)

@Composable
internal fun ExternalImportDialogs(
    manager: ImportExportManager,
    claude: ExternalImportDraft,
    gpt: ExternalImportDraft,
) {
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<Replacement?>(null) }
    fun submit(draft: ExternalImportDraft, strategy: DataImporter.ImportStrategy, ids: Set<String>) {
        if (draft === claude) manager.clearClaudeImportState() else manager.clearGptImportState()
        draft.uri?.let { uri ->
            scope.launch {
                if (draft === claude) manager.importClaudeChat(uri, strategy, ids)
                else manager.importGptChat(uri, strategy, ids)
            }
        }
    }

    fun confirm(draft: ExternalImportDraft) {
        draft.previewVisible = false
        if (draft.strategy == DataImporter.ImportStrategy.REPLACE) {
            pending = Replacement(draft, draft.selectedIds)
        } else {
            submit(draft, draft.strategy, draft.selectedIds)
        }
    }

    val claudePreview by manager.claudeImportPreview.collectAsState()
    val claudeResult by manager.claudeImportResult.collectAsState()
    LaunchedEffect(claudePreview) {
        claudePreview?.let {
            claude.begin(it.conversations.mapTo(mutableSetOf()) { row -> row.uuid })
            pending = null
        }
    }
    LaunchedEffect(claudeResult) {
        if (claudeResult != null) claude.successVisible = true
    }
    if (claude.previewVisible) claudePreview?.let { preview ->
        val rows = remember(preview) {
            preview.conversations.map { ExternalConversation(it.uuid, it.title, it.messageCount) }
        }
        ExternalPreview(
            claude, rows, R.string.claude_import_title,
            R.string.claude_import_conversations, R.string.claude_import_messages, R.string.claude_import_import,
            onDismiss = {
                claude.previewVisible = false
                pending = null
                manager.clearClaudeImportState()
            },
            onConfirm = { confirm(claude) },
        )
    }
    if (claude.successVisible) claudeResult?.let { result ->
        ExternalImportSuccess(
            R.string.claude_import_success,
            stringResource(R.string.claude_import_success_detail, result.conversationsImported, result.messagesImported),
            result.errors,
        ) {
            claude.successVisible = false
            manager.clearClaudeImportState()
        }
    }

    val gptPreview by manager.gptImportPreview.collectAsState()
    val gptResult by manager.gptImportResult.collectAsState()
    LaunchedEffect(gptPreview) {
        gptPreview?.let {
            gpt.begin(it.conversations.mapTo(mutableSetOf()) { row -> row.uuid })
            pending = null
        }
    }
    LaunchedEffect(gptResult) {
        if (gptResult != null) gpt.successVisible = true
    }
    if (gpt.previewVisible) gptPreview?.let { preview ->
        val rows = remember(preview) {
            preview.conversations.map { ExternalConversation(it.uuid, it.title, it.messageCount) }
        }
        ExternalPreview(
            gpt, rows, R.string.gpt_import_title,
            R.string.gpt_import_conversations, R.string.gpt_import_messages, R.string.gpt_import_import,
            onDismiss = {
                gpt.previewVisible = false
                pending = null
                manager.clearGptImportState()
            },
            onConfirm = { confirm(gpt) },
        )
    }
    if (gpt.successVisible) gptResult?.let { result ->
        ExternalImportSuccess(
            R.string.gpt_import_success,
            stringResource(R.string.gpt_import_success_detail, result.conversationsImported, result.messagesImported),
            result.errors,
        ) {
            gpt.successVisible = false
            manager.clearGptImportState()
        }
    }

    pending?.let { request ->
        ConfirmReplacement(
            onDismiss = {
                pending = null
                request.draft.previewVisible = true
            },
            onConfirm = {
                pending = null
                submit(request.draft, DataImporter.ImportStrategy.REPLACE, request.selectedIds)
            },
        )
    }
}

@Composable
private fun ConfirmReplacement(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(R.string.external_import_replace_confirm_title),
                fontWeight = FontWeight.Bold,
            )
        },
        text = { Text(stringResource(R.string.external_import_replace_confirm_message)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) {
                Text(stringResource(R.string.external_import_replace_confirm_button))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun ExternalPreview(
    draft: ExternalImportDraft,
    conversations: List<ExternalConversation>,
    title: Int,
    conversationLabel: Int,
    messageLabel: Int,
    actionLabel: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val allIds = conversations.map { it.uuid }.toSet()
    val allSelected = draft.selectedIds.size == allIds.size
    val selectedConvCount = conversations.count { it.uuid in draft.selectedIds }
    val selectedMsgCount = conversations
        .filter { it.uuid in draft.selectedIds }
        .sumOf { it.messageCount }

    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title), fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(
                    stringResource(R.string.claude_import_strategy),
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(Modifier.height(8.dp))
                PillTabSwitcher(
                    tabs = listOf(
                        stringResource(R.string.import_strategy_merge),
                        stringResource(R.string.import_strategy_replace),
                    ),
                    selectedIndex = if (
                        draft.strategy == DataImporter.ImportStrategy.MERGE
                    ) 0 else 1,
                    onSelect = { index ->
                        draft.strategy = if (index == 0) {
                            DataImporter.ImportStrategy.MERGE
                        } else {
                            DataImporter.ImportStrategy.REPLACE
                        }
                    },
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    "$selectedConvCount ${stringResource(conversationLabel)}, $selectedMsgCount ${stringResource(messageLabel)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        draft.selectedIds = if (allSelected) emptySet() else allIds
                    }) {
                        Text(
                            if (allSelected) stringResource(R.string.deselect_all) else stringResource(R.string.select_all),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
                HorizontalDivider()
                LazyColumn(modifier = Modifier.heightIn(max = 280.dp)) {
                    items(conversations.size) { index ->
                        val conv = conversations[index]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .optionClickable {
                                    draft.select(conv.uuid, conv.uuid !in draft.selectedIds)
                                }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = conv.uuid in draft.selectedIds,
                                onCheckedChange = { checked -> draft.select(conv.uuid, checked) }
                            )
                            Spacer(Modifier.width(4.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    conv.title.ifEmpty { "Untitled" },
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1
                                )
                                Text(
                                    "${conv.messageCount} messages",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = draft.selectedIds.isNotEmpty()
            ) {
                Text(stringResource(actionLabel))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun ExternalImportSuccess(
    title: Int,
    detail: String,
    errors: List<String>,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title), fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(detail)
                if (errors.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Errors: ${errors.joinToString(", ")}",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.provider_close))
            }
        }
    )
}
