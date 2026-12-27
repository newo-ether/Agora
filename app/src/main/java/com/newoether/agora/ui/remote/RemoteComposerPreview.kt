package com.newoether.agora.ui.remote

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.newoether.agora.R
import com.newoether.agora.remote.*
import com.newoether.agora.ui.components.SystemPromptOption
import com.newoether.agora.ui.components.SystemPromptSelectionDialog
import kotlinx.coroutines.CancellationException

/** A draft has no native conversation. Price it on the host using the same overrides as the first send. */
@Composable
internal fun remoteComposerPreview(
    editor: RemoteComposerEditor, active: Boolean, panels: RemoteComposerPanels,
): RemoteRuntime? {
    val state = editor.state
    val current = editor.values.systemPromptId ?: return null
    val draft = state.isDraft
    val showing = panels.prompt && active && state.canEditSystemPrompt
    val needed = active && (draft || showing)
    val settings = state.draftSettings.takeIf { draft }
    var attempt by remember(editor.owner, editor.model.id) { mutableIntStateOf(0) }
    var response by remember(editor.owner, editor.model.id, settings, current, needed, attempt) {
        mutableStateOf<RemoteComposerPreview?>(null)
    }
    var failed by remember(editor.owner, editor.model.id, settings, current, needed, attempt) { mutableStateOf(false) }
    LaunchedEffect(editor.owner, editor.model.id, settings, current, needed, attempt) {
        if (needed) {
            try { response = editor.vm.composerPreview(editor.owner, editor.model.id) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed = true }
        }
    }
    LaunchedEffect(state.canEditSystemPrompt) { if (!state.canEditSystemPrompt) panels.prompt = false }
    val data = response
    if (showing) {
        val dismiss = { panels.prompt = false }
        if (data != null) {
            var picked by remember(panels, current) { mutableStateOf(current.ifEmpty { null }) }
            SystemPromptSelectionDialog(
                systemPrompts = remember(data.prompts) { data.prompts.map { SystemPromptOption(it.id, it.title) } },
                defaultTitle = data.prompts.firstOrNull { it.id == data.activeSystemPromptId }?.title
                    ?: stringResource(R.string.no_system_prompt),
                selectedPromptId = picked, onSelect = { picked = it }, onDismiss = dismiss,
                onSave = {
                    if (current != picked.orEmpty()) editor.save(editor.patch.copy(systemPromptId = picked.orEmpty()))
                    dismiss()
                },
            )
        } else {
            AlertDialog(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                onDismissRequest = dismiss,
                title = { Text(stringResource(R.string.system_prompt), fontWeight = FontWeight.Bold) },
                text = {
                    if (failed) Text(stringResource(R.string.remote_service_failed))
                    else Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                },
                dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
                confirmButton = {
                    if (failed) TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.retry)) }
                },
            )
        }
    }
    return if (draft) data?.sample() else null
}
