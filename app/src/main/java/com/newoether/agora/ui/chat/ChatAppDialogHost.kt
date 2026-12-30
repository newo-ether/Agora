package com.newoether.agora.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import com.newoether.agora.data.ConversationDeletionTarget
import com.newoether.agora.ui.chat.bottombar.ComposerModelCatalog
import com.newoether.agora.data.replaceCustomProviderIdsForDisplay
import com.newoether.agora.ui.common.AgoraHaptics
import com.newoether.agora.viewmodel.ChatViewModel
import kotlinx.coroutines.launch

internal enum class ChatDeleteDialogPhase {
    CONFIRM,
    PENDING,
    FAILED,
}

@Stable
internal class ChatAppDialogState internal constructor(
    private val manualCompactVisibleState: MutableState<Boolean>,
) {
    var renameConversationId by mutableStateOf<String?>(null)
        private set
    var renameInitialName by mutableStateOf("")
        private set
    var deleteConversationId by mutableStateOf<String?>(null)
        private set
    var deleteConversationPhase by mutableStateOf(ChatDeleteDialogPhase.CONFIRM)
        private set
    var promptVisible by mutableStateOf(false)
        private set
    var advancedVisible by mutableStateOf(false)
        private set
    var toolsVisible by mutableStateOf(false)
        private set
    val manualCompactVisible: Boolean
        get() = manualCompactVisibleState.value

    fun requestRename(conversationId: String, initialName: String) {
        renameConversationId = conversationId
        renameInitialName = initialName
    }

    fun dismissRename() {
        renameConversationId = null
    }

    fun requestDelete(conversationId: String) {
        if (deleteConversationPhase == ChatDeleteDialogPhase.PENDING) return
        deleteConversationId = conversationId
        deleteConversationPhase = ChatDeleteDialogPhase.CONFIRM
    }

    fun beginDelete(conversationId: String): Boolean {
        if (
            deleteConversationId != conversationId ||
            deleteConversationPhase == ChatDeleteDialogPhase.PENDING
        ) {
            return false
        }
        deleteConversationPhase = ChatDeleteDialogPhase.PENDING
        return true
    }

    fun isDeletePending(conversationId: String): Boolean =
        deleteConversationId == conversationId &&
            deleteConversationPhase == ChatDeleteDialogPhase.PENDING

    fun completeDelete(conversationId: String) {
        if (deleteConversationId != conversationId) return
        deleteConversationId = null
        deleteConversationPhase = ChatDeleteDialogPhase.CONFIRM
    }

    fun failDelete(conversationId: String) {
        if (deleteConversationId == conversationId) {
            deleteConversationPhase = ChatDeleteDialogPhase.FAILED
        }
    }

    fun dismissDelete() {
        if (deleteConversationPhase == ChatDeleteDialogPhase.PENDING) return
        deleteConversationId = null
        deleteConversationPhase = ChatDeleteDialogPhase.CONFIRM
    }

    fun showPrompt() {
        promptVisible = true
    }

    fun dismissPrompt() {
        promptVisible = false
    }

    fun showAdvanced() {
        advancedVisible = true
    }

    fun dismissAdvanced() {
        advancedVisible = false
    }

    fun showTools() {
        toolsVisible = true
    }

    fun dismissTools() {
        toolsVisible = false
    }

    fun showManualCompact() {
        manualCompactVisibleState.value = true
    }

    fun dismissManualCompact() {
        manualCompactVisibleState.value = false
    }
}

@Composable
internal fun rememberChatAppDialogState(
    manualCompactVisibleState: MutableState<Boolean>,
): ChatAppDialogState = remember(manualCompactVisibleState) {
    ChatAppDialogState(manualCompactVisibleState)
}

@Composable
internal fun ChatAppDialogHost(
    state: ChatAppDialogState,
    viewModel: ChatViewModel,
    haptics: AgoraHaptics,
    models: ComposerModelCatalog,
) {
    val selectedModel = models.selected
    val customProviders = models.providers
    val promptEditorScope = rememberCoroutineScope()
    val currentConversationId by viewModel.selection.currentConversationId.collectAsState()

    state.renameConversationId?.let { id ->
        ChatRenameDialog(
            initialName = state.renameInitialName,
            initialDisplayName = replaceCustomProviderIdsForDisplay(
                state.renameInitialName,
                customProviders,
            ),
            onSave = { newName ->
                viewModel.conversationCommands.renameConversation(id, newName)
                state.dismissRename()
            },
            onDismiss = state::dismissRename,
        )
    }

    state.deleteConversationId?.let { id ->
        val deleteConversation = { target: ConversationDeletionTarget ->
            val accepted = viewModel.conversationCommands.deleteLocalConversation(target) { deleted ->
                if (deleted) {
                    state.completeDelete(id)
                    haptics.destructiveConfirmed()
                } else {
                    state.failDelete(id)
                }
            }
            if (!accepted) state.failDelete(id)
        }
        ConversationDeleteDialog(
            id = id,
            commands = viewModel.peerCommands,
            deletionTarget = viewModel::deletionTarget,
            onTrashed = {
                state.completeDelete(id)
                haptics.destructiveConfirmed()
            },
            phase = state.deleteConversationPhase,
            onConfirm = { target ->
                if (state.beginDelete(id)) {
                    promptEditorScope.launch {
                        // Keep the confirmation window blocking until the result arrives.
                        withFrameNanos { }
                        if (!state.isDeletePending(id)) return@launch
                        deleteConversation(target)
                    }
                }
            },
            onDismiss = state::dismissDelete,
        )
    }

    if (state.promptVisible) {
        ChatSystemPromptDialog(viewModel = viewModel, onDismiss = state::dismissPrompt)
    }

    if (state.advancedVisible) {
        ChatAdvancedSettingsDialog(viewModel = viewModel, selectedModel = selectedModel, onDismiss = state::dismissAdvanced)
    }

    if (state.toolsVisible) {
        ChatSessionToolsDialog(viewModel = viewModel, onDismiss = state::dismissTools)
    }

    if (state.manualCompactVisible) {
        val isCompacting by viewModel.compactUi.isCompacting.collectAsState()
        val compactModel by viewModel.settings.compaction.contextCompactModel.state.collectAsState()
        val compactPreserveContext by viewModel.settings.compaction.contextCompactPreserveSystemPrompt.state.collectAsState()
        val compactPrompt by viewModel.settings.compaction.contextCompactPrompt.state.collectAsState()
        val compactRetainCount by viewModel.settings.compaction.contextCompactRetainCount.state.collectAsState()
        ChatManualCompactDialog(
            initialModel = if (compactPreserveContext) selectedModel else compactModel ?: selectedModel,
            initialPrompt = compactPrompt,
            initialRetainCount = compactRetainCount,
            enabledModels = models.enabled,
            modelAliases = models.aliases,
            modelProviderNames = models.showProviders,
            customProviders = customProviders,
            isCompacting = isCompacting,
            preserveContext = compactPreserveContext,
            onCompact = { model, prompt, retainCount ->
                state.dismissManualCompact()
                viewModel.compactUi.startManual(model, prompt, retainCount)
            },
            onDismiss = state::dismissManualCompact,
        )
    }
}
