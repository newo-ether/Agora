package com.newoether.agora.viewmodel

import android.app.Application
import com.newoether.agora.data.deletionTarget
import com.newoether.agora.data.ConversationDeletionTarget
import com.newoether.agora.data.dataStore
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.newoether.agora.R
import com.newoether.agora.api.LlmProvider
import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.forDisplay
import com.newoether.agora.data.replaceCustomProviderIdsForDisplay
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.model.ChatConversation
import com.newoether.agora.sandbox.SandboxManager
import com.newoether.agora.sandbox.SandboxManagerFactory
import com.newoether.agora.service.AgoraForegroundService
import com.newoether.agora.service.AppForegroundTracker
import com.newoether.agora.util.SnackbarEvent
import com.newoether.agora.util.UpdateChecker
import com.newoether.agora.util.UpdateInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ChatViewModel internal constructor(
    application: Application,
    conversationRepository: ConversationRepository,
    settingsRepository: SettingsRepository,
    data: PhoneChatDataFactory,
    models: PhoneChatModelFactory,
    speechStore: com.newoether.agora.data.TextToSpeechSettingsStore,
    activity: PhoneChatActivity,
    automation: PhoneAutomation,
    private val sandboxFactory: SandboxManagerFactory?,
    private val mcpRegistry: com.newoether.agora.mcp.McpRegistry,
    private val chatRuntime: ChatRuntime,
    private val startProcessServices: () -> Unit,
) : AndroidViewModel(application) {
    private val appContext: Context = application
    val memoryManager = data.memoryManager
    val skillManager = data.skillManager
    private val providerRegistry = models.registry
    internal val taskManager = automation.tasks
    internal val askUser = activity.askUser
    internal val shellConfirmation = activity.shellConfirmation

    val settings: SettingsRepository = settingsRepository

    /**
     * Conversation/message persistence behind the repository layer. CRUD, cascade-delete,
     * branch-selection and stuck-message logic live in [ConversationRepository]; managers
     * receive the repository (not raw DAO) for a uniform boundary.
     */
    private val convRepo: ConversationRepository = conversationRepository
    private val conversationWorkspaces = ConversationWorkspaceStore(
        conversations = conversationRepository,
        settings = settingsRepository.conversationEdits,
        transfers = data.transfers,
        scope = viewModelScope,
        peerDraft = PeerNewChatScope(application as? com.newoether.agora.AgoraApplication, viewModelScope),
    )
    internal val messagePayloadHydration =
        ConversationMessagePayloadHydration(convRepo, appContext)
    /** Display-only `shell://` Markdown images for native chat, read from the live device settings. */
    internal val shellMarkdownMedia = com.newoether.agora.ui.chat.message.ShellMarkdownMedia(
        context = appContext,
        devices = { settingsRepository.shell.devices.value },
        sandboxEnabled = { settingsRepository.tools.sandboxEnabled.state.value },
        sandbox = { sandboxFactory?.takeIf { it.isAvailable() }?.create() },
        scope = viewModelScope,
    )
    private val attachmentProcessor = AttachmentImportProcessor(application)
    private val composerDrafts = ComposerDraftController(
        persistence = conversationWorkspaces,
        releaseAttachments = conversationRepository.drafts::deleteUnreferencedDraftAttachmentFiles,
        hydrateAttachment = attachmentProcessor::hydrateDraftAttachment,
    )
    internal val conversationComposer = ConversationComposerController(
        peerDraft = conversationWorkspaces.peerDraft,
        scope = viewModelScope,
        drafts = composerDrafts,
        processor = attachmentProcessor,
        policy = { activeAttachmentPolicy() }, policyChanges = { attachmentPolicyFlow() },
        sandboxHomeDir = {
            sandboxFactory?.takeIf { it.isAvailable() }?.let {
                File(application.filesDir, "sandbox-home")
            }
        },
    )
    val dataControl = data.storage(application, convRepo, settings, viewModelScope)
    val importExport = data.importExport(
        application, convRepo, automation, viewModelScope, { _snackbarMessage.emit(it) }, dataControl::refreshCounts,
    )
    internal val customModelConfiguration = models.editor(convRepo, settings, viewModelScope) { oldId, newId ->
        selectionController.replaceActiveModelReference(oldId, newId)
    }

    /** Process-scoped embedding subsystem owned by [ChatRuntime]. */
    val ragManager: RagManager = chatRuntime.ragManager
    /** Speech-recognition settings and the composer's single microphone session. */
    val speechInput = chatRuntime.speechInput
    /** Text-to-speech settings and the single assistant playback session. */
    val speechOutput = SpeechOutputController(
        context = appContext,
        store = speechStore,
        scope = viewModelScope,
        emitSnackbar = { emitSnackbar(it) },
    )

    /**
     * Startup jobs deferred until all StateFlow/property backing fields are
     * initialized — avoids the constructor this-escape where a Dispatchers.IO
     * coroutine accesses a field whose JVM backing field is still null.
     */
    private val proxySettingsSynchronizer = ProxySettingsSynchronizer(
        settings = settings,
        scope = viewModelScope,
        apply = com.newoether.agora.api.HttpClient::setProxy,
    )
    private val startupMaintenance by lazy {
        StartupMaintenanceCoordinator(
            settings = settings,
            scope = viewModelScope,
            currentVersion = ::getCurrentVersion,
            checkUpdate = UpdateChecker::check,
            onUpdateFound = { _updateDialogData.value = it },
            startAutoBackup = dataControl.backup::reconcile,
            startSemanticIndex = ragManager::startPostList,
        )
    }

    private fun startInitJobs() {
        viewModelScope.launch {
            conversations.filterNotNull().first()
            startProcessServices()
            proxySettingsSynchronizer.start()
            startupMaintenance.start()
            settings.localModels.catalog.reconcile()
        }
    }

    // Per-conversation generation lifecycle (IO scope, job, slot, race-free stop/persist tokens)
    // lives in [ConversationGenerationState], one per conversation via [generationRegistry].

    private val generationManager: GenerationManager get() = chatRuntime.generationManager
    private val semanticSearchService by lazy {
        SemanticSearchService(
            settings = settings,
            activeEmbeddingConfig = { ragManager.activeEmbeddingModel.value },
            search = generationManager::semanticSearch,
        )
    }

    val sandboxManager: SandboxManager? by lazy {
        sandboxFactory?.create()
    }
    val isSandboxFlavor: Boolean = sandboxFactory?.isAvailable() == true

    /** Local Sandbox attachments need the toggle on and a rootfs that is actually installed. */
    val sandboxAttachmentReady: Boolean
        get() = settings.tools.sandboxEnabled.state.value && sandboxManager?.let {
            !it.isInstallingRootfs.value && it.isAvailableSync()
        } == true
    val mcpServerSnapshots: StateFlow<Map<String, com.newoether.agora.mcp.McpServerSnapshot>>
        get() = mcpRegistry.snapshots

    fun refreshMcpServer(serverId: String) = mcpRegistry.refresh(serverId)

    fun refreshMcpServersOnPageEntry() = mcpRegistry.refreshOnPageEntry()

    override fun onCleared() {
        super.onCleared()
        // The runtime is process-scoped while this ViewModel is not; detaching the phone client
        // releases every reference the runtime holds to this ViewModel graph.
        chatRuntime.clients.detach(phoneClient)
        voicePromptRegistration.close()
        voiceChat.release()
        speechOutput.releaseAll()
        shellMarkdownMedia.release()
    }

    /** Nullable on purpose: the provider settings page recomposes one frame after a custom
     *  provider is deleted and must render gracefully instead of crashing. */
    fun getProviderInstanceOrNull(name: String): LlmProvider? = providerRegistry.getInstanceOrNull(name)

    internal val scrollRequests = ScrollRequestCoordinator()
    private val selectionController: ConversationSelectionController by lazy {
        ConversationSelectionController(
            scope = viewModelScope,
            conversations = convRepo,
            registry = activity.registry,
            defaultModel = settings.models.selected,
            validModels = settings.validChatModels(viewModelScope),
            scrollRequests = scrollRequests,
            renderStore = { renderStore },
            clearConversationGraph = { conversationUi.clearConversationGraph() },
            workspaces = conversationWorkspaces,
            abortRegeneration = { regenerationTransitions.abortCurrent() },
            onTreeMutationCommitted = { conversationId ->
                contextProjector.invalidate(conversationId)
            },
        )
    }

    /** Callback invoked when any send path (manual/queue/loop) accepts a message.
     *  ChatApp wires this to trigger a single haptics.confirm() for all three paths. */
    @Volatile var onSendAccepted: ((conversationId: String, messageId: String) -> Unit)? = null

    internal val selection: ConversationSelectionState get() = selectionController

    fun getProviderForModel(modelId: String): String = providerRegistry.providerForModel(modelId)

    val conversations: StateFlow<List<ChatConversation>?> = convRepo.getAllConversations()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val currentConversationId: StateFlow<String?> get() = selectionController.currentConversationId
    private val subagentDeliveryOnOpen = viewModelScope.launch {
        currentConversationId.collect { id -> id?.let(chatRuntime.onConversationOpened) }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val currentConversation: StateFlow<ChatConversation?> = currentConversationId
        .flatMapLatest { id -> if (id == null) flowOf(null) else selectionController.observeSelectedChat(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val unreadGenerationAcknowledger = UnreadGenerationAcknowledger(
        currentConversation = currentConversation,
        appForeground = AppForegroundTracker.foreground,
        chatPresented = AppForegroundTracker.chatPresented,
        conversations = convRepo,
        scope = viewModelScope,
        onConversationRead = { conversationId ->
            AgoraForegroundService.cancelTerminalNotification(appContext, conversationId)
        },
    )
    internal val selectedLoop = automation.selectedLoop(currentConversationId, viewModelScope)
    internal val drawer = activity.drawer(convRepo, automation.executions, viewModelScope)
    private val conversationUi = ConversationUiStateAssembler(
        conversations = convRepo,
        registry = activity.registry,
        executionCoordinator = automation.executions,
        currentConversationId = currentConversationId,
        scope = viewModelScope,
        onConversationLoadFailed = selectionController::failConversationLoad,
    )
    private val renderStore: ConversationRenderStore get() = conversationUi.renderStore
    internal val indicators = activity.selected(
        convRepo, currentConversationId, conversationUi.loadedMessagesConversationId, viewModelScope,
    )
    internal val regenerationTransitions = BranchReplacementTransitionCoordinator()
    private val phoneClient: PhoneChatClient = PhoneChatClient(
        selectionController, conversationUi, conversationWorkspaces, scrollRequests,
        regenerationTransitions, viewModelScope, { emitSnackbar(it) }, ::displayText,
        accepted = { id, message -> onSendAccepted?.invoke(id, message) },
        frozen = { conversationComposerSubmission.isFrozen(it) },
    )
    internal val messageCommands = PhoneMessageCommands(chatRuntime, phoneClient, selectionController, conversationUi)
    internal val conversationCommands = PhoneConversationCommands(chatRuntime, phoneClient)
    val conversationShareText = phoneClient.conversationShareText
    val firstMessageCommitted = phoneClient.firstMessageCommitted
    internal val content: ConversationMessageState get() = conversationUi

    private val providerModelSyncUi by lazy {
        models.discovery(appContext, viewModelScope) { _snackbarMessage.emit(it) }
    }
    val isSyncingModels: StateFlow<Boolean> get() = providerModelSyncUi.isSyncing

    // replay=0: with replay=1 an Activity recreation (rotation) re-collected the flow and
    // re-showed the last snackbar. The 1-slot buffer keeps tryEmit lossless for slow collectors;
    // events emitted during the brief recreation gap are dropped rather than replayed stale.
    private val _snackbarMessage = MutableSharedFlow<SnackbarEvent>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )
    val snackbarMessage = merge(_snackbarMessage, chatRuntime.snackbarEvents)
        .map { it.forDisplay(settings.providers.customProviders.value) }
    fun displayText(text: String): String =
        replaceCustomProviderIdsForDisplay(text, settings.providers.customProviders.value)

    fun emitSnackbar(message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        viewModelScope.launch { _snackbarMessage.emit(SnackbarEvent(message, actionLabel, onAction)) }
    }
    private val _updateDialogData = MutableStateFlow<UpdateInfo?>(null)
    val updateDialogData: StateFlow<UpdateInfo?> = _updateDialogData.asStateFlow()
    fun dismissUpdateDialog() { _updateDialogData.value = null }
    fun showUpdateDialog(info: UpdateInfo) { _updateDialogData.value = info }

    /** PDF / text-file preview state shared by the existing UI consumers. */
    val mediaPreview = MediaPreviewState { limit ->
        emitSnackbar(
            appContext.getString(
                R.string.text_preview_truncated,
                java.text.NumberFormat.getIntegerInstance().format(limit),
            ),
        )
    }

    val pendingSystemPromptId: StateFlow<String?> =
        conversationWorkspaces.newChatSystemPromptId

    fun setPendingSystemPrompt(promptId: String?) {
        conversationWorkspaces.setSystemPrompt(NEW_CHAT_WORKSPACE_ID, promptId)
    }

    val pendingConversationSettings: StateFlow<ConversationSettings?> =
        conversationWorkspaces.newChatConversationSettings
    internal val compactUi = ConversationCompactUiCoordinator(
        currentConversationId = currentConversationId,
        registry = activity.registry,
        scope = viewModelScope,
        configuredModel = { settings.compaction.contextCompactModel.state.value },
        currentModel = { selection.currentActiveModel.value },
        configuredPrompt = { settings.compaction.contextCompactPrompt.state.value },
        configuredRetainCount = { settings.compaction.contextCompactRetainCount.state.value },
        configuredPreserveSystemPrompt = { settings.compaction.contextCompactPreserveSystemPrompt.state.value },
        compactManual = { request ->
            generationController.compactManual(currentConversationId.value, request)
        },
        failureMessage = { result -> compactFailureMessage(appContext, result) },
        onFailure = { message -> emitSnackbar(message) },
    )
    private val contextProjector by lazy {
        ConversationContextProjector(
            conversations = convRepo,
            appContext = appContext,
            requestBuilder = chatRuntime.requestBuilder,
            generationManager = { generationManager },
            generationErrorFormatter = { raw ->
                normalizePersistedGenerationErrorText(appContext, raw)
            },
            newChatSystemPromptId = { pendingSystemPromptId.value },
            newChatConversationSettings = { pendingConversationSettings.value },
        )
    }

    internal val conversationContextProjection: StateFlow<ConversationContextProjection>
        get() = contextProjector.projection
    internal val conversationContextInvalidationRevision: StateFlow<Long>
        get() = contextProjector.invalidationRevision

    internal fun requestConversationContext(
        conversationId: String?,
        selectedBranchesJson: String?,
        selectedModelId: String,
        tokenBudget: Int,
    ) = contextProjector.request(
        viewModelScope,
        conversationId,
        selectedBranchesJson,
        selectedModelId,
        tokenBudget,
    )

    /**
     * Captures the tool list this conversation currently sends. Reads the same admission inputs
     * as the context indicator, so a group's token figure matches what the request pays.
     */
    internal suspend fun captureSessionToolCatalog(): SessionToolCatalog? {
        val isNewChat = selection.isNewChatMode.value
        return generationController.captureSessionToolCatalog(
            conversationId = currentConversationId.value,
            modelId = selection.currentActiveModel.value,
            systemPromptIdOverride = if (isNewChat) pendingSystemPromptId.value else null,
            conversationSettingsOverride = if (isNewChat) pendingConversationSettings.value else null,
        )
    }

    private val generationController: MessageGenerationController get() = chatRuntime.messageGeneration
    internal val conversationComposerSubmission: ConversationComposerSubmissionController by lazy {
        ConversationComposerSubmissionController(
            scope = viewModelScope,
            composers = conversationComposer,
            peerDraft = conversationComposer.peerDraft,
            onSyncReviewRequired = { emitSnackbar(appContext.getString(R.string.peer_review)) },
            drafts = composerDrafts,
            captureTarget = { ownerId ->
                generationController.captureForegroundSendTarget(
                    ownerId = ownerId,
                    currentId = currentConversationId.value,
                    isNewChatMode = selection.isNewChatMode.value,
                    newChatEntryId = selection.newChatEntryId.value,
                    modelId = selection.currentActiveModel.value,
                    captureNewChatWorkspace = conversationWorkspaces::captureNewChatSnapshot,
                )
            },
            prepare = { target, composer ->
                generationController.prepareForegroundSend(target, composer, phoneClient)
            },
            send = { admission, text, attachments, onAccepted ->
                generationController.sendMessage(admission, text, attachments, onAccepted, phoneClient)
            },
            onAcceptedClearFailed = { _, retry ->
                emitSnackbar(
                    message = appContext.getString(R.string.composer_clear_failed),
                    actionLabel = appContext.getString(R.string.retry),
                    onAction = retry,
                )
            },
        )
    }

    fun updateConversationSetting(
        convId: String?,
        update: (ConversationSettings) -> ConversationSettings,
    ) = conversationWorkspaces.updateConversationSettings(convId ?: NEW_CHAT_WORKSPACE_ID, update)

    fun completeSwitchingScroll(requestId: Long): Boolean =
        selectionController.completeSwitchingScroll(requestId)

    fun failSwitchingScroll(requestId: Long, reason: String) =
        selectionController.failSwitchingScroll(requestId, reason)

    /** Full-duplex Voice Chat session orchestrator (VAD, Smart Turn v3.2, streaming TTS, live vision). */
    val voiceChat: VoiceChatController by lazy {
        VoiceChatController(
            context = appContext,
            scope = viewModelScope,
            speechInput = speechInput,
            speechOutput = speechOutput,
            composer = conversationComposer,
            composerSubmission = conversationComposerSubmission,
            conversation = VoiceConversationState(
                currentConversationId = currentConversationId,
                messages = content.messages,
                isLoading = content.isLoading,
                stopGeneration = messageCommands::stopGeneration,
            ),
            emitSnackbar = { emitSnackbar(it) },
            callPreferences = VoiceCallPreferences(com.newoether.agora.data.VoiceCallSettingsStore(appContext.dataStore), viewModelScope),
            appLanguage = { settings.application.appLanguage.value },
        )
    }

    private val voicePromptRegistration: AutoCloseable

    init {
        chatRuntime.clients.attach(phoneClient)
        voicePromptRegistration = chatRuntime.requestBuilder.attachVoicePrompt { conversationId ->
            voiceChat.extraSystemPromptFor(conversationId)
        }
        startInitJobs()
        unreadGenerationAcknowledger.start()
        conversationUi.start()
    }

    private fun getCurrentVersion(): String {
        return try { appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: "?" } catch (_: Exception) { "?" }
    }
    suspend fun checkForUpdates(): UpdateInfo? {
        return withContext(Dispatchers.IO) {
            UpdateChecker.check(getCurrentVersion())
        }
    }
    suspend fun semanticSearch(query: String, limit: Int = 20) =
        semanticSearchService.search(query, limit)
    suspend fun searchMessages(query: String, limit: Int = 20) = convRepo.searchMessages(query, limit)
    internal val sshHostKeyVerifier = SshHostKeyVerifier()
    internal val remoteEmbeddingConnectionTester by lazy {
        RemoteEmbeddingConnectionTester()
    }

    fun createNewChat() = selectionController.createNewChat()

    internal fun restoreNewChatDestination(onFailure: (() -> Unit)? = null) =
        selectionController.restoreNewChatDestination(onFailure)

    fun selectConversation(
        id: String,
        hapticOnCompletion: Boolean = true,
    ) = selectionController.selectConversation(id, hapticOnCompletion)

    internal fun restoreConversationDestination(id: String, onFailure: (() -> Unit)? = null) =
        selectionController.restoreConversationDestination(id, onFailure)

    fun setConversationSystemPrompt(id: String, promptId: String?) =
        conversationWorkspaces.setSystemPrompt(id, promptId)

    fun setActiveModel(model: String) = selectionController.setActiveModel(model)

    internal suspend fun deletionTarget(id: String): ConversationDeletionTarget? =
        convRepo.getConversation(id)?.deletionTarget()

    internal fun deleteConversation(target: ConversationDeletionTarget, onResult: (Boolean) -> Unit): Boolean =
        chatRuntime.conversationLifecycle.deleteDeviceCopy(phoneClient, target, onResult)

    fun isConversationDeleteLocked(id: String): Boolean = chatRuntime.clients.isSubmissionFrozen(id)

    internal val queue = CurrentConversationRuntimeFacade(
        currentConversationId = currentConversationId,
        registry = activity.registry,
        scope = viewModelScope,
    )

    suspend fun fetchModelsForProvider(name: String): List<String> = providerRegistry.fetchModelsForProvider(name)

    fun fetchAvailableModels(onlyIfChanged: Boolean = false) = providerModelSyncUi.fetchAvailableModels(onlyIfChanged)
}
