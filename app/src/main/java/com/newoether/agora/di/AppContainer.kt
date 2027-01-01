package com.newoether.agora.di

import android.app.Application
import android.content.Context
import com.newoether.agora.PHONE_USE_SUPPORTED
import com.newoether.agora.data.MemoryManager
import com.newoether.agora.data.SkillManager
import com.newoether.agora.data.SettingsManager
import com.newoether.agora.data.local.ChatDao
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.local.semanticModelSnapshot
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.ConversationSettingsTransferCoordinator
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.data.repository.TaskRepository
import com.newoether.agora.data.AutoBackupManager
import com.newoether.agora.api.LocalModelRuntime
import com.newoether.agora.api.local.LocalProvider
import com.newoether.agora.automation.AutomationScheduler
import com.newoether.agora.automation.AutomationExecutionGate
import com.newoether.agora.automation.ConversationExecutionCoordinator
import com.newoether.agora.automation.LoopManager
import com.newoether.agora.automation.TaskExecutionEngine
import com.newoether.agora.automation.TaskManager
import com.newoether.agora.tool.AutomationToolProvider
import com.newoether.agora.tool.McpToolProvider
import com.newoether.agora.mcp.McpRegistry
import com.newoether.agora.sandbox.ProotSandboxManagerFactory
import com.newoether.agora.sandbox.SandboxManagerFactory
import com.newoether.agora.service.MaintenanceDebtWorker
import com.newoether.agora.service.AskUserNotifier
import com.newoether.agora.service.ShellConfirmationNotifier
import com.newoether.agora.service.TaskWorker
import com.newoether.agora.viewmodel.ChatRuntime
import com.newoether.agora.viewmodel.ChatLifecycleHooks
import com.newoether.agora.viewmodel.ChatToolBindings
import com.newoether.agora.viewmodel.ChatViewModel
import com.newoether.agora.viewmodel.ChatViewModelFactory
import com.newoether.agora.viewmodel.PhoneAutomation
import com.newoether.agora.viewmodel.PhoneChatActivity
import com.newoether.agora.viewmodel.PhoneChatDataFactory
import com.newoether.agora.viewmodel.PhoneChatModelFactory
import com.newoether.agora.viewmodel.ConversationStateRegistry
import com.newoether.agora.viewmodel.ProviderRegistry
import com.newoether.agora.viewmodel.ShellConfirmationController
import com.newoether.agora.data.dataStore
import com.newoether.agora.webui.WebUiController
import com.newoether.agora.webui.WebUiSettingsStore
import com.newoether.agora.util.appLanguageResources
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Centralized dependency container (manual DI).
 *
 * Replaces the ad-hoc dependency creation previously spread across MainActivity.
 * The validated database is injected by AgoraApplication's startup gate; all shared
 * dependencies are then created once and reused.
 *
 * This is a stepping stone toward a full DI framework (Hilt/Koin);
 * for a single-module project it provides sufficient decoupling and
 * testability without annotation processing overhead.
 */
class AppContainer(
    private val appContext: Context,
    val database: ChatDatabase,
) {
    private val application = appContext.applicationContext as Application

    private fun currentAppVersion(): String =
        try {
            appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: "?"
        } catch (_: Exception) {
            "?"
        }

    init {
        LocalModelRuntime.initialize(application.applicationInfo.nativeLibraryDir)
    }

    /** App-lifetime scope that backs the shared settings StateFlows.
     *  The handler is the last line of defense: children launched directly on this scope
     *  (settings sync, scheduler, task runners) have no other parent to report to, and an
     *  uncaught exception here would otherwise kill the whole process. */
    private val appScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default +
            kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
                com.newoether.agora.util.DebugLog.e("AppContainer", "Uncaught in appScope", e)
            }
    )

    init {
        // Every Provider request reports its usage here once it ends; start the writer before
        // any generation can run. The DAO is resolved lazily so startup does not open the database.
        com.newoether.agora.data.UsageRecorder.initialize({ database.usageLedgerDao() }, appScope)
    }

    // ── Data Layer ────────────────────────────────────────────

    internal val remoteConnections by lazy {
        com.newoether.agora.remote.RemoteConnectionStore(
            java.io.File(appContext.noBackupFilesDir, "remote-connections.json")
        )
    }

    internal val remoteToolStore by lazy {
        com.newoether.agora.remote.tools.RemoteToolStore(
            java.io.File(appContext.noBackupFilesDir, "remote-tools.json"), remoteConnections, appScope,
        )
    }
    private val remoteToolDirectory by lazy { com.newoether.agora.remote.tools.RemoteToolDirectory(remoteConnections) }

    private val remoteToolProvider by lazy {
        com.newoether.agora.remote.tools.remoteProvider(
            appContext, remoteToolStore, remoteToolDirectory, settingsRepository, shellConfirmationController,
        )
    }

    val settingsManager: SettingsManager by lazy { SettingsManager(appContext) }
    val memoryManager: MemoryManager by lazy { MemoryManager(appContext) }
    val skillManager: SkillManager by lazy { SkillManager(appContext) }
    val chatDao: ChatDao by lazy { database.chatDao() }

    // ── Repositories ──────────────────────────────────────────

    val conversationRepository: ConversationRepository by lazy {
        ConversationRepository(
            chatDao = chatDao,
            database = database,
            scheduleMaintenance = { MaintenanceDebtWorker.schedule(appContext) },
            snapshotContext = appContext,
            subagentGenerationIds = conversationExecutionCoordinator.admittedGenerationIds,
            generationErrorFormatter = { raw ->
                com.newoether.agora.viewmodel.normalizePersistedGenerationErrorText(
                    appContext, raw.ifBlank { appContext.getString(com.newoether.agora.R.string.failed_to_generate) },
                )
            },
            semanticModelSnapshotProvider = {
                settingsRepository.awaitInitialLoad()
                val catalog = settingsRepository.search.embeddingCatalog.value
                semanticModelSnapshot(
                    activeModelId = catalog.activeId,
                    configuredModelIds = catalog.models.map { it.id },
                )
            },
        )
    }

    @Volatile
    private var processServicesStarted = false
    internal val peerSync by lazy {
        val root = java.io.File(appContext.noBackupFilesDir, "library-sync")
        val owner = com.newoether.agora.sync.LibraryNative(appContext.filesDir, root, settingsManager, memoryManager, skillManager)
        com.newoether.agora.sync.PeerSyncService(appContext, database, appScope, com.newoether.agora.sync.LibraryGrants(root, owner))
    }

    /** Starts necessary process work after the narrow conversation list has published. */
    @Synchronized
    fun startProcessServices() {
        if (processServicesStarted) return
        providerRegistry.ensureStarted()
        taskManager.start()
        automationScheduler.start()
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            settingsRepository.notifications.options.collect { options ->
                com.newoether.agora.service.clearDisabledCompletions(appContext, options)
            }
        }
        processServicesStarted = true
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            if (peerSync.state.value.enabled) peerSync.resume()
        }
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                if (database.maintenanceDebtDao().hasDebt()) MaintenanceDebtWorker.schedule(appContext)
            } catch (error: Exception) {
                com.newoether.agora.util.DebugLog.e(
                    "AppContainer",
                    "Failed to schedule maintenance debt",
                    error,
                )
            }
        }
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            conversationSettingsTransfers.replayPending()
        }
    }
    val taskRepository: TaskRepository by lazy {
        TaskRepository(chatDao)
    }
    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(
            settingsManager,
            appScope,
            touchConversationData = { conversationId ->
                conversationRepository.touchConversationData(conversationId)
            },
        ).also {
            LocalModelRuntime.bindIdleRetention(it.localModels.idleRetention.state, appScope)
        }
    }
    val conversationSettingsTransfers: ConversationSettingsTransferCoordinator by lazy {
        ConversationSettingsTransferCoordinator(chatDao, settingsRepository.conversationEdits)
    }

    /** One process-wide ask_user queue, so a background run can reach the same interaction bar. */
    val askUserController: com.newoether.agora.viewmodel.AskUserController by lazy {
        com.newoether.agora.viewmodel.AskUserController().also {
            // The interaction bar only exists inside the chat screen, so a question asked from
            // anywhere else needs the notification to stay answerable.
            AskUserNotifier.start(appScope, appContext, it, settingsRepository.notifications.options)
            // Answers to non-blocking questions leave through the send queue. The controller is
            // process-wide, so its answers get exactly one process-wide collector; one per chat
            // screen delivered each answer once per live screen.
            com.newoether.agora.viewmodel.DeferredAskUserAnswerDelivery(
                askUser = it,
                registry = conversationStateRegistry,
                scope = appScope,
                conversationModelId = { id -> conversationRepository.getConversation(id)?.modelId },
                fallbackModelId = { settingsRepository.models.selected.value },
            ).start()
        }
    }

    /** One process-wide confirmation queue shared by Chat, Task, and Loop generation. */
    val shellConfirmationController: ShellConfirmationController by lazy {
        ShellConfirmationController(settingsRepository).also {
            // Observe from the moment the queue exists: a background automation run must be able
            // to offer its decision on the notification shade without any Activity having started.
            ShellConfirmationNotifier.start(appScope, appContext, it, settingsRepository.notifications.options)
        }
    }

    // ── Generation singletons (process-scoped) ────────────────
    // Shared by both the foreground ChatViewModel and background task execution.
    // [localProvider] must be unique per process; LocalModelRuntime owns the one embedded model
    // lifecycle. [providerRegistry] holds the live provider map the
    // generation pipeline reads and runs the long-lived credential/model sync jobs.

    val localProvider: LocalProvider by lazy { LocalProvider(appContext, settingsRepository.localModels) }

    private fun accountResources() = appContext.appLanguageResources(settingsRepository.application.appLanguage.value)

    /** Account sign-ins backing account-based providers. */
    val chatGptAccount: com.newoether.agora.auth.ChatGptAccount by lazy {
        com.newoether.agora.auth.ChatGptAccount(appContext, displayResources = ::accountResources)
    }
    val deepSeekAccount: com.newoether.agora.auth.DeepSeekAccount by lazy {
        com.newoether.agora.auth.DeepSeekAccount(appContext, currentAppVersion(), displayResources = ::accountResources)
    }

    val openCodeAccount: com.newoether.agora.auth.OpenCodeAccount by lazy {
        com.newoether.agora.auth.OpenCodeAccount(appContext, currentAppVersion(), displayResources = ::accountResources)
    }

    fun oauthAccount(providerName: String): com.newoether.agora.auth.OAuthAccount? = when (providerName) {
        com.newoether.agora.util.Constants.PROVIDER_CHATGPT -> chatGptAccount
        com.newoether.agora.util.Constants.PROVIDER_DEEPSEEK_ACCOUNT -> deepSeekAccount
        com.newoether.agora.util.Constants.PROVIDER_OPENCODE_ACCOUNT -> openCodeAccount
        else -> null
    }

    private val accountActions = com.newoether.agora.auth.AccountActions(appScope) {
        providerRegistry.refreshAccountProvider(it)
    }

    fun launchAccountAction(providerName: String, signIn: Boolean) {
        accountActions.launch(providerName, oauthAccount(providerName) ?: return, signIn)
    }

    fun cancelAccountAction(providerName: String) = accountActions.cancel(providerName)


    val providerRegistry: ProviderRegistry by lazy {
        ProviderRegistry(
            settingsRepository,
            com.newoether.agora.data.repository.ProviderStartup(
                settingsManager.modelPreferenceStore, conversationRepository,
                settingsManager.providerListStore, settingsRepository::awaitInitialLoad,
            ),
            settingsManager.providerCatalog,
            localProvider,
            appScope,
            currentAppVersion(),
            accountProviders = mapOf(
                com.newoether.agora.util.Constants.PROVIDER_CHATGPT to
                    com.newoether.agora.api.openai.ChatGptProvider(chatGptAccount),
                com.newoether.agora.util.Constants.PROVIDER_DEEPSEEK_ACCOUNT to
                    com.newoether.agora.api.openai.DeepSeekAccountProvider(deepSeekAccount, currentAppVersion()),
                com.newoether.agora.util.Constants.PROVIDER_OPENCODE_ACCOUNT to
                    com.newoether.agora.api.openai.OpenCodeAccountProvider(openCodeAccount, currentAppVersion()),
            ),
        )
    }

    /** Serializes every foreground/background generation touching the same conversation. */
    val conversationExecutionCoordinator: ConversationExecutionCoordinator by lazy {
        ConversationExecutionCoordinator(
            parentConversationId = { id ->
                chatDao.observeParentConversationId(id).first()?.also {
                    settingsRepository.awaitInitialLoad()
                }
            },
            subagentMaxConcurrent = settingsRepository.automation.subagentMaxConcurrent.state,
        )
    }

    /** Foreground generation slots survive Activity/ViewModel recreation within this process. */
    private val phoneLease by lazy { com.newoether.agora.phone.PhoneControlLease(
        recordRelease = { release -> com.newoether.agora.util.DebugLog.phoneRelease(
            release.reason, release.epoch, release.heldMs, release.mode) },
        now = android.os.SystemClock::elapsedRealtime,
    ) }
    internal val phoneUse by lazy {
        com.newoether.agora.phone.PhoneUseRuntime(appContext, settingsRepository, phoneLease,
            askUserController, conversationStateRegistry, conversationRepository, appScope,
            shellConfirmationController)
    }
    val conversationStateRegistry: ConversationStateRegistry by lazy {
        ConversationStateRegistry(
            onRunStateChanged = phoneLease::onRunStateChanged,
            onRunHandoffFinished = phoneLease::finishHandoff,
        ) { attachments ->
            appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                conversationRepository.drafts.deleteUnreferencedDraftAttachmentFiles(attachments)
            }
        }
    }

    val mcpRegistry: McpRegistry by lazy {
        McpRegistry(appContext, settingsRepository.mcp.enabled.state, settingsRepository.mcp.servers, appScope)
    }

    val mcpToolProvider: McpToolProvider by lazy {
        McpToolProvider(mcpRegistry)
    }

    /** Lets native import quiesce Task/Loop generation without serializing ordinary executions. */
    val automationExecutionGate: AutomationExecutionGate by lazy { AutomationExecutionGate() }

    // Chat, attachments and background tasks share one manager in both distributions.
    val sandboxManagerFactory: SandboxManagerFactory by lazy {
        ProotSandboxManagerFactory(appContext) { settingsRepository }
    }

    // ── Headless task execution (process-scoped) ──────────────
    // Drives a full generation with no ViewModel/UI, reusing the shared generation
    // singletons above. Background Task/Loop runners call its runOnce(...).

    val taskExecutionEngine: TaskExecutionEngine by lazy {
        TaskExecutionEngine(
            application = application,
            appContext = appContext,
            convRepo = conversationRepository,
            settings = settingsRepository,
            memoryManager = memoryManager,
            skillManager = skillManager,
            providerRegistry = providerRegistry,
            localProvider = localProvider,
            sandboxFactory = sandboxManagerFactory,
            appScope = appScope,
            executionCoordinator = conversationExecutionCoordinator,
            shellConfirmation = shellConfirmationController,
            automationExecutionGate = automationExecutionGate,
            mcpToolProvider = mcpToolProvider,
            askUser = askUserController,
            generationRegistry = conversationStateRegistry,
            pauseConversationLoop = { conversationId -> loopManager.stopLoop(conversationId) },
            additionalTools = {
                listOfNotNull(
                    automationToolProvider,
                    subagentToolProvider,
                    if (PHONE_USE_SUPPORTED) phoneUse.provider else null,
                )
            },
            phoneReady = { PHONE_USE_SUPPORTED && phoneUse.readiness(it) },
        )
    }

    internal val subagentCompletionDelivery by lazy {
        com.newoether.agora.viewmodel.SubagentCompletionQueueDelivery(
            conversationRepository, conversationStateRegistry,
            fallbackModelId = { settingsRepository.models.selected.value },
        )
    }

    val subagentManager: com.newoether.agora.automation.SubagentManager by lazy {
        com.newoether.agora.automation.SubagentManager(
            conversations = conversationRepository,
            settings = settingsRepository,
            transfers = conversationSettingsTransfers,
            engine = taskExecutionEngine,
            registry = conversationStateRegistry,
            coordinator = conversationExecutionCoordinator,
            gate = automationExecutionGate,
            scope = appScope,
            enqueueCompletions = { parentId ->
                // Evaluated only on a completion/open event, after AppContainer lazy creation.
                chatRuntime
                subagentCompletionDelivery.deliver(parentId)
            },
            enqueueMessage = { id, text, context -> chatRuntime.enqueueSubagentMessage(id, text, context) },
            stopLoop = { loopManager.stopLoop(it) },
            deleteIdleChild = { id, parentId -> chatRuntime.deleteIdleSubagent(id, parentId) },
        )
    }
    val subagentToolProvider: com.newoether.agora.tool.SubagentToolProvider by lazy {
        com.newoether.agora.tool.SubagentToolProvider(subagentManager)
    }

    val taskManager: TaskManager by lazy {
        TaskManager(
            taskRepository = taskRepository,
            conversationRepository = conversationRepository,
            engine = taskExecutionEngine,
            scope = appScope,
            cancelScheduledExecution = { taskId ->
                TaskWorker.cancel(appContext, taskId)
                automationScheduler.cancelTask(taskId)
            },
            cancelConversationLoop = { conversationId ->
                loopManager.stopLoop(conversationId)
            },
            refreshScheduling = { automationScheduler.refresh() },
            conversationExecutionCoordinator = conversationExecutionCoordinator,
            automationExecutionGate = automationExecutionGate,
            titleExecutionConversation = taskExecutionEngine::updateTaskExecutionTitle,
        )
    }

    val loopManager: LoopManager by lazy {
        LoopManager(
            taskRepository = taskRepository,
            conversationRepository = conversationRepository,
            engine = taskExecutionEngine,
            cancelWork = { conversationId ->
                com.newoether.agora.service.LoopWorker.cancel(appContext, conversationId)
            },
            cancelAlarm = { conversationId -> automationScheduler.cancelLoop(conversationId) },
            executionCoordinator = conversationExecutionCoordinator,
            executionGate = automationExecutionGate,
        )
    }

    /** Scheduled contexts disable this provider; delegated contexts inherit the parent's switch. */
    val automationToolProvider: AutomationToolProvider by lazy {
        AutomationToolProvider(taskManager, loopManager, { settingsManager.systemPromptStore.systemPrompts.first() }) {
            settingsManager.automation.automationToolsEnabled.first()
        }
    }

    val automationScheduler: AutomationScheduler by lazy {
        AutomationScheduler(appContext, taskRepository, settingsRepository, appScope)
    }

    // ── Auto Backup ───────────────────────────────────────────

    private val autoBackupSettings by lazy {
        com.newoether.agora.viewmodel.AutoBackupSettings(
            settingsManager.backupPreferenceStore,
            com.newoether.agora.viewmodel.AndroidAutoBackupSchedulePort(application),
            appScope,
        )
    }

    val autoBackupManager: AutoBackupManager by lazy {
        AutoBackupManager(appContext, settingsManager, memoryManager, skillManager) { chatDao.hasBackupHistory() }
    }

    // Process-scoped chat runtime shared by every client (phone UI now, WebUI later).
    val chatRuntime: ChatRuntime by lazy {
        ChatRuntime(
            application = application,
            appContext = appContext,
            speechStore = settingsManager.speechRecognition,
            conversations = conversationRepository,
            settings = settingsRepository,
            tools = ChatToolBindings(
                memoryManager = memoryManager,
                skillManager = skillManager,
                sandboxFactory = sandboxManagerFactory,
                additionalToolProviders = run {
                    // Capture the same process owners now; build the list and Ask User wrapper lazily.
                    val phone = if (PHONE_USE_SUPPORTED) phoneUse.provider else null
                    val automation = automationToolProvider
                    val subagent = subagentToolProvider
                    val mcp = mcpToolProvider
                    val remote = remoteToolProvider
                    val askUser = askUserController
                    return@run {
                        listOfNotNull(
                            phone,
                            automation,
                            subagent,
                            mcp,
                            remote,
                            com.newoether.agora.tool.AskUserToolProvider(askUser),
                        )
                    }
                },
                remoteRevision = remoteToolStore::revision,
                phoneReady = { PHONE_USE_SUPPORTED && phoneUse.readiness(it) },
                onConfirmShellCommand = { server, summary, conversationId, detail, description ->
                    shellConfirmationController.confirm(server, summary, conversationId, detail, description)
                },
            ),
            onConversationOpened = subagentManager::conversationOpened,
            lifecycle = ChatLifecycleHooks(
                onConversationIdle = subagentManager::conversationIdle,
                stopConversationLoop = { loopManager.stopLoop(it) },
            ),
            registry = conversationStateRegistry,
            providerRegistry = providerRegistry,
            executionCoordinator = conversationExecutionCoordinator,
            scope = appScope,
        ).also { runtime ->
            // Capture this completed runtime; do not re-enter the chatRuntime lazy initializer.
            com.newoether.agora.viewmodel.ForegroundAutomationBridgeController(
                isConversationOpen = runtime.clients::isConversationOpen,
                send = { conversationId, userText, modelId, requestKind ->
                    runtime.messageGeneration.sendMessageFromAutomationAwaitingCompletion(
                        conversationId,
                        userText,
                        modelId,
                        requestKind,
                    )
                },
                loadMessage = conversationRepository::getMessage,
                attach = taskExecutionEngine::attachForegroundSendBridge,
                detach = taskExecutionEngine::detachForegroundSendBridge,
            ).start()
        }
    }
    // WebUI remote control: settings, authentication and the embedded server.
    internal val webUi: WebUiController by lazy {
        val previewMedia = com.newoether.agora.ui.chat.message.ShellMarkdownMedia(
            context = appContext,
            devices = { settingsRepository.shell.devices.value },
            sandboxEnabled = { settingsRepository.tools.sandboxEnabled.state.value },
            sandbox = { sandboxManagerFactory.create() },
            scope = appScope,
        )
        val loadWebUiMessage: suspend (String, String) -> com.newoether.agora.model.ChatMessage? =
            { conversationId, messageId ->
                val persisted = conversationRepository.getMessagesByIds(listOf(messageId))
                    .any { it.id == messageId && it.conversationId == conversationId }
                if (persisted) conversationStateRegistry.get(conversationId)?.generationSnapshot?.value
                    ?.streamingMessage?.takeIf { it.id == messageId }
                    ?: com.newoether.agora.viewmodel.ConversationMessagePayloadHydration(
                        conversations = conversationRepository,
                        appContext = appContext,
                    ).loadMessages(conversationId, listOf(messageId)).singleOrNull()
                else null
            }
        WebUiController(
            appContext = appContext,
            store = WebUiSettingsStore(appContext.dataStore),
            scope = appScope,
            // No-backup storage: the TLS key never leaves the device.
            certificates = com.newoether.agora.webui.WebUiCertificateStore(
                directory = java.io.File(appContext.noBackupFilesDir, "webui"),
                seal = com.newoether.agora.util.SecretCrypto::encrypt,
                unseal = com.newoether.agora.util.SecretCrypto::decrypt,
                addresses = WebUiController::interfaceAddresses,
            ),
            syncSession = { login, incoming, send -> webUiSync.serve(login, incoming, send) },
            upload = { login, id, seq, name, mime, type, size, input, uploadId ->
                webUiSync.upload(login, id, seq, name, mime, type, size, input, uploadId)
            },
            previewAttachment = { login, connection, seq, id, kind, index, consume ->
                webUiSync.previewAttachment(login, connection, seq, id, kind, index, consume)
            },
            toolImages = com.newoether.agora.webui.WebUiToolImages(
                directory = java.io.File(appContext.filesDir, "tool-media"),
                attachmentDirectory = appContext.filesDir,
                markdownImage = previewMedia::previewImage,
                loadMessage = loadWebUiMessage,
            ),
            markdownVideos = com.newoether.agora.webui.WebUiMarkdownVideos(
                context = appContext,
                devices = { settingsRepository.shell.devices.value },
                sandboxEnabled = { settingsRepository.tools.sandboxEnabled.state.value },
                sandbox = { sandboxManagerFactory.create() },
                loadMessage = loadWebUiMessage,
            ),
            htmlPreviewImage = { previewMedia.previewImage(it) },
        )
    }
    // Built on the first browser connection, so app start never touches conversation data here.
    private val webUiSync: com.newoether.agora.webui.WebUiSync by lazy {
        com.newoether.agora.webui.WebUiSync(
            peerSync = { peerSync },
            conversations = conversationRepository,
            registry = conversationStateRegistry,
            executionCoordinator = conversationExecutionCoordinator,
            hydration = com.newoether.agora.viewmodel.ConversationMessagePayloadHydration(
                conversations = conversationRepository,
                appContext = appContext,
            ),
            customProviders = settingsRepository.providers.customProviders,
            openChatSession = { scope ->
                com.newoether.agora.webui.WebUiChatSession(
                    peerDraft = com.newoether.agora.viewmodel.PeerNewChatScope(application as? com.newoether.agora.AgoraApplication, scope),
                    generation = chatRuntime.messageGeneration,
                    generationStop = chatRuntime.generationStop,
                    clients = chatRuntime.clients,
                    conversations = conversationRepository,
                    registry = conversationStateRegistry,
                    executionCoordinator = conversationExecutionCoordinator,
                    settings = settingsRepository,
                    transfers = conversationSettingsTransfers,
                    attachmentProcessor = com.newoether.agora.viewmodel.AttachmentImportProcessor(application),
                    scope = scope,
                    uploadDirectory = appContext.filesDir,
                    text = com.newoether.agora.webui.WebUiSessionText(
                        accountTemplate = settingsRepository.application.appLanguage.map {
                            appContext.appLanguageResources(it).getString(com.newoether.agora.R.string.provider_account_name)
                        },
                        compactFailureMessage = { com.newoether.agora.viewmodel.compactFailureMessage(appContext, it) },
                    ),
                    onConversationOpened = chatRuntime.onConversationOpened,
                    attachmentPolicy = {
                        val enabled = settingsRepository.tools.sandboxEnabled.state.value
                        com.newoether.agora.viewmodel.AttachmentPolicy(
                            settingsRepository.attachments.modes.value, enabled,
                            enabled && sandboxManagerFactory.create().let { !it.isInstallingRootfs.value && it.isAvailableSync() },
                        )
                    },
                    sandboxHomeDir = { sandboxManagerFactory.create().getSandboxHomeDir() },
                )
            },
            forkShare = chatRuntime.conversationForkShare,
            conversationLifecycle = chatRuntime.conversationLifecycle,
            generation = chatRuntime.messageGeneration,
            askUser = askUserController,
            shellConfirmation = shellConfirmationController,
            contextAccounting = com.newoether.agora.webui.WebUiContextAccounting(
                conversations = conversationRepository,
                appContext = appContext,
                requestBuilder = chatRuntime.requestBuilder,
                generationManager = { chatRuntime.generationManager },
                generationErrorFormatter = { raw ->
                    com.newoether.agora.viewmodel.normalizePersistedGenerationErrorText(appContext, raw)
                },
                compactThresholdPercent = settingsRepository.compaction.contextCompactThresholdPercent.state,
                compactEnabled = settingsRepository.compaction.contextCompactEnabled.state,
            ),
            search = { query ->
                // A stored semantic method may outlive its embedding model; only use it while a
                // model is actually active, otherwise the drawer falls back to keyword results.
                val semantic = settingsRepository.search.manualSearchMethod.state.value ==
                    com.newoether.agora.util.Constants.SEARCH_METHOD_RAG &&
                    chatRuntime.ragManager.activeEmbeddingModel.value != null
                if (semantic) {
                    com.newoether.agora.viewmodel.SemanticSearchService(
                        settings = settingsRepository,
                        activeEmbeddingConfig = { chatRuntime.ragManager.activeEmbeddingModel.value },
                        search = chatRuntime.generationManager::semanticSearch,
                    ).search(query, 20)
                } else conversationRepository.searchMessages(query, 20).map { it to 0f }
            },
            display = kotlinx.coroutines.flow.combine(
                settingsRepository.application.appLanguage,
                settingsRepository.appearance.toolCallDisplayMode.state,
                settingsRepository.appearance.thinkingSegmentDisplayMode.state,
                settingsRepository.appearance.autoExpandActiveGroup.state,
                // combine takes at most five typed flows, so the two Markdown switches travel as a pair.
                kotlinx.coroutines.flow.combine(
                    settingsRepository.appearance.parseInlineDollarMath.state,
                    settingsRepository.appearance.autoWrapCodeBlocks.state,
                    ::Pair,
                ),
            ) { language, toolMode, thinkingMode, autoExpand, (inlineMath, autoWrap) ->
                com.newoether.agora.webui.WebDisplayContext(
                    resources = appContext.appLanguageResources(language),
                    toolCallDisplayMode = toolMode,
                    thinkingSegmentDisplayMode = thinkingMode,
                    autoExpandActiveGroup = autoExpand,
                    parseInlineDollarMath = inlineMath,
                    autoWrapCodeBlocks = autoWrap,
                )
            }.combine(
                kotlinx.coroutines.flow.combine(
                    settingsRepository.appearance.blurEffectsEnabled.state,
                    settingsRepository.appearance.reduceMotion.state,
                    ::Pair,
                ),
            ) { context, (blur, reduceMotion) ->
                context.copy(blurEffectsEnabled = blur, reduceMotion = reduceMotion)
            }.combine(
                kotlinx.coroutines.flow.combine(
                    settingsRepository.models.aliases,
                    settingsRepository.models.providerNames,
                    ::Pair,
                ),
            ) { context, (aliases, providerNames) ->
                context.copy(modelAliases = aliases, modelProviderNames = providerNames)
            }.combine(
                settingsRepository.appearance.subagentCapsuleDisplayMode.state,
            ) { context, capsuleDisplayMode ->
                context.copy(subagentCapsuleDisplayMode = capsuleDisplayMode)
            }.combine(
                settingsRepository.appearance.stickToBottom.state,
            ) { context, stickToBottom ->
                context.copy(stickToBottom = stickToBottom)
            },
        )
    }
    // ── ViewModel Factory ─────────────────────────────────────

    fun chatViewModelFactory(): ChatViewModelFactory = ChatViewModelFactory {
        ChatViewModel(
            application = application,
            conversationRepository = conversationRepository,
            settingsRepository = settingsRepository,
            data = PhoneChatDataFactory(
                database, chatDao, settingsManager, memoryManager, skillManager,
                conversationSettingsTransfers, autoBackupSettings,
            ),
            models = PhoneChatModelFactory(providerRegistry, settingsManager),
            speechStore = settingsManager.textToSpeech,
            activity = PhoneChatActivity(conversationStateRegistry, shellConfirmationController, askUserController),
            automation = PhoneAutomation(taskManager, loopManager, conversationExecutionCoordinator, automationExecutionGate),
            sandboxFactory = sandboxManagerFactory,
            mcpRegistry = mcpRegistry,
            chatRuntime = chatRuntime,
            startProcessServices = ::startProcessServices,
        )
    }
}
