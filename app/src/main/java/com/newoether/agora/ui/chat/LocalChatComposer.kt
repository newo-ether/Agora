package com.newoether.agora.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.TextRange
import com.newoether.agora.api.DebugProvider
import com.newoether.agora.api.util.ContextWindowUsage
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.presentation.EffectiveConversationControls
import com.newoether.agora.ui.chat.bottombar.ChatBottomBar
import com.newoether.agora.ui.chat.bottombar.ChatComposerWithVoiceChatHost
import com.newoether.agora.ui.chat.bottombar.ComposerContextIndicator
import com.newoether.agora.ui.chat.bottombar.ComposerDialog
import com.newoether.agora.ui.chat.bottombar.ComposerDraft
import com.newoether.agora.ui.chat.bottombar.ComposerEditor
import com.newoether.agora.ui.chat.bottombar.ComposerModelCatalog
import com.newoether.agora.ui.chat.bottombar.ComposerPreviews
import com.newoether.agora.ui.chat.bottombar.ComposerRun
import com.newoether.agora.ui.chat.bottombar.ComposerSettingsEditor
import com.newoether.agora.ui.chat.bottombar.LoopStatusBackdrop
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.util.Constants
import com.newoether.agora.viewmodel.ChatViewModel
import com.newoether.agora.viewmodel.ConversationContextProjection
import com.newoether.agora.viewmodel.validChatModels

@Composable
internal fun localComposerModels(viewModel: ChatViewModel): ComposerModelCatalog {
    val selectedModel by viewModel.selection.currentActiveModel.collectAsState()
    val enabledModels by viewModel.settings.models.enabled.collectAsState()
    val developerOptionsEnabled by viewModel.settings.application.developerOptionsEnabled.state.collectAsState()
    val debugModelEnabled by viewModel.settings.application.debugModelEnabled.state.collectAsState()
    val modelAliases by viewModel.settings.models.aliases.collectAsState()
    val modelProviderNames by viewModel.settings.models.providerNames.collectAsState()
    val chatEnabledModels = validChatModels(
        enabledModels,
        developerOptionsEnabled,
        debugModelEnabled,
    )
    val chatModelAliases = if (DebugProvider.MODEL_ID in chatEnabledModels) {
        modelAliases + (DebugProvider.MODEL_ID to DebugProvider.PROVIDER_NAME)
    } else {
        modelAliases
    }
    val customProviders by viewModel.settings.providers.customProviders.collectAsState()
    val providerList by viewModel.settings.providers.providerList.collectAsState()
    return remember(
        selectedModel, chatEnabledModels, chatModelAliases, modelProviderNames, customProviders, providerList,
    ) {
        ComposerModelCatalog(
            selectedModel, chatEnabledModels, chatModelAliases, modelProviderNames, customProviders, providerList,
        )
    }
}

internal class LocalChatContext(
    val controls: EffectiveConversationControls,
    val usage: ContextWindowUsage,
    val projection: ConversationContextProjection,
    val hasShellDevice: Boolean,
)

@Composable
internal fun localChatContext(
    viewModel: ChatViewModel,
    selection: LocalChatSelection,
    models: ComposerModelCatalog,
    allMessagesState: State<List<ChatMessage>>,
): LocalChatContext {
    val selectedModel = models.selected
    val currentConversationId = selection.id
    val currentConversation = selection.current
    val isNewChatMode = selection.isNew
    val customProviders = models.providers
    val shellDevices by viewModel.settings.shell.devices.collectAsState()
    val conversationControls = effectiveConversationControls(
        viewModel = viewModel,
        isNewChatMode = isNewChatMode,
        currentConversationId = currentConversationId,
        selectedModel = selectedModel,
        customProviders = customProviders,
    )
    val pendingPromptId by viewModel.pendingSystemPromptId.collectAsState()
    val mcpServers by viewModel.mcpServerSnapshots.collectAsState()
    val activeMemoryRevision by viewModel.memoryManager.activeMemoryRevision.collectAsState()
    val memoryCatalogRevision by viewModel.memoryManager.catalogRevision.collectAsState()
    val selectedPlan by viewModel.indicators.currentPlan.collectAsState()
    val skillCatalogRevision by viewModel.skillManager.catalogRevision.collectAsState()
    val contextProjectionKey = rememberContextProjectionInvalidationKey(
        viewModel.settings, pendingPromptId,
        listOf(
            conversationControls.codeExecutionEnabled,
            conversationControls.googleSearchEnabled,
            conversationControls.webSearchEnabled,
            conversationControls.shellEnabled,
            shellDevices,
            currentConversation?.systemPromptId,
            conversationControls.lowContextModeEnabled,
            conversationControls.disabledToolGroups,
        ),
    ) + listOf(mcpServers, activeMemoryRevision, memoryCatalogRevision, selectedPlan, skillCatalogRevision)
    val contextProjection by viewModel.conversationContextProjection.collectAsState()
    val contextInvalidationRevision by viewModel.conversationContextInvalidationRevision.collectAsState()
    LaunchedEffect(currentConversationId, currentConversation?.selectedBranchesJson, selectedModel, conversationControls.contextWindow, allMessagesState.value, contextProjectionKey, contextInvalidationRevision) {
        viewModel.requestConversationContext(currentConversationId, currentConversation?.selectedBranchesJson, selectedModel, conversationControls.contextWindow)
    }
    val contextUsage = contextProjection.usage ?: com.newoether.agora.api.util.ContextWindowUsage(0, conversationControls.contextWindow, 0, false)
    return LocalChatContext(conversationControls, contextUsage, contextProjection, shellDevices.any { it.enabled })
}

// The controller hydrates the owner from its persisted draft. Saving TextFieldState
// verbatim also puts the full text and undo history in the Activity's Binder parcel.
private const val MAX_COMPOSER_SAVED_CHARS = 16 * 1024
private val ComposerFieldSaver = listSaver<TextFieldState, Any>(
    save = { state ->
        if (state.text.length > MAX_COMPOSER_SAVED_CHARS) emptyList()
        else listOf(state.text.toString(), state.selection.start, state.selection.end)
    },
    restore = { parts ->
        TextFieldState(parts[0] as String, TextRange(parts[1] as Int, parts[2] as Int))
    },
)

@Composable
internal fun rememberComposerFieldState(): TextFieldState =
    rememberSaveable(saver = ComposerFieldSaver) { TextFieldState() }

/** The host outlives the animated conversation page, including transitions through New Chat. */
@Composable
internal fun BoxScope.LocalChatComposer(
    viewModel: ChatViewModel,
    selection: LocalChatSelection,
    viewport: LocalChatViewport,
    insets: LocalChatInsets,
    dialogState: ChatAppDialogState,
    models: ComposerModelCatalog,
    context: LocalChatContext,
    ingress: ChatIngress,
    previews: ComposerPreviews,
    inputFocusRequester: FocusRequester,
    expansion: MutableState<Boolean>,
    spacer: ComposerSpacerAnimation,
) {
    val currentConversationId = selection.id
    val isSwitching = selection.switching
    val isExpanded by expansion
    val outerSpacerHeightPx = spacer.outerHeightPx
    val isExpandAnimating = spacer.isRunning
    val scrollCoordinator = viewport.scroll
    val composerOwnerId = selection.draftOwner
    val haptics = LocalAgoraHaptics.current
    val selectedModel = models.selected
    val contextUsage = context.usage
    val conversationControls = context.controls
    val isLoading by viewModel.content.isLoading.collectAsState()
    val isCompacting by viewModel.compactUi.isCompacting.collectAsState()
    val compactThresholdPercent by viewModel.settings.compaction.contextCompactThresholdPercent.state.collectAsState()
    val compactEnabled by viewModel.settings.compaction.contextCompactEnabled.state.collectAsState()
    val queuedSends by viewModel.queue.queuedSends.collectAsState()
    val isStopping by viewModel.queue.isStopping.collectAsState()
    val currentLoop by viewModel.selectedLoop.currentLoop.collectAsState()
    val runningLoopIds by viewModel.selectedLoop.runningLoopConversationIds.collectAsState()
    val localToolIncapableModels by viewModel.settings.localModels.toolIncapableModels.collectAsState()
    // A local model whose template dropped tools gets its composer tool switches greyed (#218).
    val selectedModelToolIncapable = remember(selectedModel, localToolIncapableModels) {
        val parsed = com.newoether.agora.model.ModelId.parse(selectedModel)
        parsed.providerName == com.newoether.agora.util.Constants.PROVIDER_LOCAL &&
            parsed.modelName in localToolIncapableModels
    }
    val voicePhaseLabelEnabled by viewModel.settings.application.voicePhaseLabelEnabled.state.collectAsState()
    val textFieldState = rememberComposerFieldState()
    val composer = com.newoether.agora.ui.chat.bottombar.rememberChatComposerState(
        sandboxEnabled = { viewModel.sandboxAttachmentReady },
        isSandboxFlavor = viewModel.isSandboxFlavor,
        attachmentMode = { if (viewModel.settings.attachments.modes.value.file) Constants.ATTACHMENT_MODE_SANDBOX_LINK
            else Constants.ATTACHMENT_MODE_INLINE },
    )
    val composerSnapshot by rememberComposerDraftSnapshot(
        ownerId = composerOwnerId,
        controller = viewModel.conversationComposer,
        textFieldState = textFieldState,
    )
    ChatIngressEffects(
        drafts = viewModel.conversationComposer,
        isFrozen = { owner -> viewModel.conversationComposerSubmission.snapshot(owner).isFrozen },
        composer = composer, composerSnapshot = composerSnapshot,
        ownerId = composerOwnerId, switching = isSwitching, textFieldState = textFieldState,
        processTextRequest = ingress.processText, onProcessTextConsumed = ingress.consumeText,
        shareRequest = ingress.share, onShareConsumed = ingress.consumeShare,
    )
    val draft = remember(composerOwnerId, viewModel, composerSnapshot, composer) {
        ComposerDraft(
            composerOwnerId, viewModel.conversationComposer,
            viewModel.conversationComposerSubmission, composerSnapshot, composer,
        )
    }
    val editor = remember(textFieldState, inputFocusRequester, scrollCoordinator, isExpanded, isExpandAnimating) {
        ComposerEditor(
            textFieldState, inputFocusRequester, scrollCoordinator::setComposerInputFocused,
            isExpanded, isExpandAnimating, setExpanded = { expansion.value = it },
        )
    }
    ChatComposerWithVoiceChatHost(
        modifier = Modifier.align(Alignment.BottomCenter),
        editor = editor,
        outerSpacerHeightPx = outerSpacerHeightPx,
        onBarHeightChanged = { insets.barHeightPx = it },
        draft = draft,
        previews = previews,
        extraBackdrop = {
            LoopStatusBackdrop(loop = currentLoop, isRunning = currentConversationId in runningLoopIds, onStop = { viewModel.selectedLoop.stopCurrentLoop() })
        },
        voicePhaseLabelEnabled = voicePhaseLabelEnabled,
    ) { attachmentIngress, voiceChatEntry ->
        val run = ComposerRun(
            loading = isLoading, switching = isSwitching, stopping = isStopping,
            queued = queuedSends, removeQueued = viewModel.queue::removeQueuedSend,
            sendQueued = viewModel.queue::requestQueueDrain,
            stop = { haptics.interrupt(); viewModel.messageCommands.stopGeneration() },
        )
        val settings = remember(
            conversationControls, models, context.hasShellDevice, selectedModelToolIncapable, haptics, viewModel,
        ) {
            ComposerSettingsEditor(
                conversationControls, models, context.hasShellDevice,
                !selectedModelToolIncapable, haptics, viewModel::updateConversationSetting,
            )
        }
        ChatBottomBar(
            draft, previews, editor, run, attachmentIngress, voiceChatEntry, settings,
            canCompact = run.canCompact(currentConversationId),
            isCompacting = isCompacting,
            onModelSelect = { viewModel.setActiveModel(it) },
            openDialog = { dialog ->
                when (dialog) {
                    ComposerDialog.COMPACT -> dialogState.showManualCompact()
                    ComposerDialog.ADVANCED -> dialogState.showAdvanced()
                    ComposerDialog.TOOLS -> dialogState.showTools()
                }
            },
        ) { expanded, show, dismiss ->
            ComposerContextIndicator(
                estimatedTokens = contextUsage.estimatedTokenCount,
                tokenBudget = contextUsage.tokenBudget,
                compactThresholdPercent = compactThresholdPercent,
                compactEnabled = compactEnabled,
                systemPromptTokens = contextUsage.systemPromptTokens,
                toolTokens = contextUsage.toolTokens,
                expanded = expanded,
                onClick = show,
                onDismissRequest = dismiss,
            )
        }
    }
}
