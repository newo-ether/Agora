package com.newoether.agora.viewmodel

import com.newoether.agora.tool.SubagentAccess
import android.app.Application
import android.content.Context
import com.newoether.agora.R
import com.newoether.agora.automation.ConversationExecutionCoordinator
import com.newoether.agora.data.MemoryManager
import com.newoether.agora.data.SkillManager
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.sandbox.SandboxManagerFactory
import com.newoether.agora.tool.ScopedToolProvider
import com.newoether.agora.util.SnackbarEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.io.File

public class ChatToolBindings(
    val memoryManager: MemoryManager,
    val skillManager: SkillManager,
    val sandboxFactory: SandboxManagerFactory?,
    val additionalToolProviders: () -> List<ScopedToolProvider<*>>,
    val phoneReady: suspend (String) -> Boolean,
    val remoteRevision: suspend () -> String?,
    val onConfirmShellCommand: suspend (String, String, String?, ShellActionDetail?, String) -> Boolean,
)

public class ChatLifecycleHooks(
    val onConversationIdle: (String) -> Unit,
    val stopConversationLoop: suspend (String) -> Unit,
)

/**
 * Process-scoped chat runtime shared by every client of this process (the phone UI and, later,
 * the WebUI). It lives for the whole process on the app scope, so chat work it owns keeps running
 * when no Activity or ViewModel exists.
 *
 * It owns the foreground generation core, RAG indexing, the message commands (send,
 * regenerate, edit, delete, compact, stop) and the conversation commands (rename, delete, fork,
 * share). Commands name their conversation and origin client
 * explicitly. It binds the generation registry's callbacks so queued sends continue without any
 * Activity. AppContainer connects the foreground automation bridge to the same Send path.
 * Per-client state (open conversation, scroll, composer drafts, new-chat workspace) stays with each client.
 */
class ChatRuntime(
    application: Application,
    appContext: Context,
    speechStore: com.newoether.agora.data.SpeechRecognitionSettingsStore,
    conversations: ConversationRepository,
    settings: SettingsRepository,
    internal val onConversationOpened: (String) -> Unit,
    registry: ConversationStateRegistry,
    executionCoordinator: ConversationExecutionCoordinator,
    scope: CoroutineScope,
    private val tools: ChatToolBindings,
    private val lifecycle: ChatLifecycleHooks,
    providerRegistry: ProviderRegistry,
) {
    // replay=0: events raised while no client is collecting are dropped rather than replayed
    // stale to the next client. The 1-slot buffer keeps tryEmit lossless for slow collectors.
    private val _snackbarEvents = MutableSharedFlow<SnackbarEvent>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Clients currently attached to this runtime (see [ChatClient]). */
    internal val clients = ChatClients()

    /** Runtime-wide messages every connected client may show (for example RAG cache prompts). */
    val snackbarEvents: SharedFlow<SnackbarEvent> = _snackbarEvents.asSharedFlow()

    // One phone microphone owner across Activity recreation. Headless clients never initialize it.
    internal val speechInput by lazy {
        SpeechInputController(
            appContext, speechStore,
            CoroutineScope(scope.coroutineContext + kotlinx.coroutines.Dispatchers.Main.immediate),
        ) { _snackbarEvents.tryEmit(SnackbarEvent(it)) }
    }

    /** Embedding subsystem: model CRUD + RAG cache + single-message indexing + key resolution. */
    val ragManager = RagManager(
        conversations = conversations,
        settings = settings,
        appContext = appContext,
        scope = scope,
    ) { _snackbarEvents.emit(it) }

    internal val generationManager: GenerationManager by lazy {
        GenerationManager(
            app = application,
            conversations = conversations,
            memoryManager = tools.memoryManager,
            skillManager = tools.skillManager,
            context = appContext,
            sandboxFactory = tools.sandboxFactory,
            additionalToolProviders = tools.additionalToolProviders(),
            notificationOptions = { settings.notifications.options.value },
            customProviders = { settings.providers.customProviders.value },
            generatingConversationIds = {
                registry.activeConversationIds.value + executionCoordinator.activeAutomationConversationIds.value
            },
        ).also { gm ->
            // Gate lives in RagManager.indexMessageForRag (autoCacheEnabled + active model).
            gm.onMessagePersisted = { messageId, text -> ragManager.indexMessageForRag(messageId, text) }
            gm.onConfirmShellCommand = tools.onConfirmShellCommand
        }
    }

    /** Stateless request assembly shared by every command; context previews read it too. */
    internal val requestBuilder = GenerationRequestBuilder(
        phoneReady = tools.phoneReady,
        remoteRevision = tools.remoteRevision,
        settings = settings,
        convRepo = conversations,
        memoryManager = tools.memoryManager,
        skillManager = tools.skillManager,
        providerRegistry = providerRegistry,
        ragManager = ragManager,
        appContext = appContext,
    )

    private val subagentMessageQueue = SubagentMessageQueue(
        conversations, registry, executionCoordinator,
        prepareSnapshot = { id, run, model -> requestBuilder.captureAdmissionSnapshot(id, run, model) },
    )

    internal suspend fun enqueueSubagentMessage(id: String, text: String, context: SubagentAccess): String =
        subagentMessageQueue.enqueue(id, text, context)

    internal val messageGeneration: MessageGenerationController by lazy {
        MessageGenerationController(
            scope = scope,
            application = application,
            appContext = appContext,
            convRepo = conversations,
            settings = settings,
            registry = registry,
            providers = GenerationModelSources(
                generationManagerProvider = { generationManager },
                providerRegistry = providerRegistry,
            ),
            requestBuilder = requestBuilder,
            payloadBuilder = MessagePayloadBuilder(),
            executionCoordinator = executionCoordinator,
            clients = clients,
            notices = GenerationObservers(
                onSnackbar = { message -> _snackbarEvents.tryEmit(SnackbarEvent(message)) },
                onUserMessagePersisted = ragManager::indexMessageForRag,
            ),
        )
    }

    internal val generationStop: GenerationStopAdapter by lazy {
        GenerationStopAdapter(
            registry = registry,
            clients = clients,
            finalizer = GenerationFinalizer(conversations, ragManager::indexMessageForRag),
            failureText = { appContext.getString(R.string.failed_to_generate) },
        )
    }

    internal val conversationLifecycle = ConversationLifecycleController(
        conversations = conversations,
        scope = scope,
        clients = clients,
        stopLoop = lifecycle.stopConversationLoop,
        tryWithConversationLock = { conversationId, block ->
            executionCoordinator.tryWithConversationLock(conversationId) { block() }
        },
        removeRuntime = registry::remove,
        hasProcessOwner = { id ->
            registry.get(id) != null || conversations.subagents.jobs.value[id] != null ||
                id in executionCoordinator.admittedGenerationIds.value
        },
        stopGeneration = { conversationId, origin -> generationStop.stopAndAwait(conversationId, origin) },
        deletedElsewhereText = { appContext.getString(R.string.conversation_deleted_elsewhere) },
        deletedByParentText = { appContext.getString(R.string.subagent_deleted_by_parent) },
    )

    internal suspend fun deleteIdleSubagent(id: String, parentId: String): Boolean =
        conversationLifecycle.deleteIdleSubagent(id, parentId)

    internal val conversationForkShare = ConversationForkShareController(
        service = ConversationForkShareService(
            conversations,
            settings.conversationEdits,
            File(application.filesDir, "fork-attachments"),
        ),
        scope = scope,
        forkFailureText = { reason -> appContext.getString(R.string.conversation_fork_failed, reason) },
        shareFailureText = { reason -> appContext.getString(R.string.conversation_share_failed, reason) },
    )

    init {
        // The runtime is the registry's single, process-lifetime callback owner.
        registry.attachUiCallbacks(this) { state ->
            state.onActive = { conversationId ->
                // Published synchronously with the slot claim so Stop and edit closure are immediate.
                clients.generationActivityChanged(conversationId, active = true)
            }
            state.onIdle = { conversationId ->
                clients.generationActivityChanged(conversationId, active = false)
                lifecycle.onConversationIdle(conversationId)
            }
            state.onStreamCommit = clients::commitTerminalStreamingMessage
            state.onQueueDrainRequested = { settledState ->
                settledState.scope.launch {
                    messageGeneration.drainQueuedAfterGeneration(settledState)
                }
            }
        }
    }
}
