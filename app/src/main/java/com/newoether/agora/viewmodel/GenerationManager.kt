package com.newoether.agora.viewmodel

import android.app.Application
import android.content.Context
import com.newoether.agora.api.HttpClient
import com.newoether.agora.api.util.tokens.FixedContextComposition
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.MemoryManager
import com.newoether.agora.data.SkillManager
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.replaceCustomProviderIdsForDisplay
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.service.AgoraForegroundService
import com.newoether.agora.service.AppForegroundTracker
import com.newoether.agora.speech.VoiceCallService
import com.newoether.agora.tool.ScopedToolProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext

/** Preserve-Context Compact refuses tool rounds without persisting them; bound the retries. */
internal const val MAX_REFUSED_TOOL_ROUNDS = 4

class GenerationManager(
    private val app: Application,
    private val conversations: com.newoether.agora.data.repository.ConversationRepository,
    private val memoryManager: MemoryManager,
    private val skillManager: SkillManager,
    private val context: android.content.Context,
    private val sandboxFactory: com.newoether.agora.sandbox.SandboxManagerFactory? = null,
    additionalToolProviders: List<ScopedToolProvider<*>> = emptyList(),
    private val customProviders: () -> List<CustomProviderConfig> = { emptyList() },
    private val notificationOptions: () -> com.newoether.agora.data.NotificationOptions = { com.newoether.agora.data.NotificationOptions() },
    generatingConversationIds: () -> Set<String> = { emptySet() },
) {
    var onMessagePersisted: ((messageId: String, text: String) -> Unit)? = null

    /** User-confirmation gate for remote shell mutations. Set by the ViewModel.
     *  Returns true to proceed, false to deny. */
    var onConfirmShellCommand: (suspend (
        server: String,
        summary: String,
        conversationId: String?,
        detail: ShellActionDetail?,
        description: String,
    ) -> Boolean)? = null

    private val toolExecutor = GenerationToolExecutor.createDefault(
        app = app,
        conversations = conversations,
        memoryManager = memoryManager,
        skillManager = skillManager,
        sandboxFactory = sandboxFactory,
        additionalProviders = additionalToolProviders,
        generatingConversationIds = generatingConversationIds,
        confirmShellCommand = { server, summary, conversationId, detail, description ->
            onConfirmShellCommand?.invoke(server, summary, conversationId, detail, description) ?: true
        },
    )
    private val contextAccounting = GenerationContextAccounting(toolExecutor)
    private val runFinalizationExecutor = GenerationRunFinalizationExecutor(conversations)
    private val apiPathBuilder = GenerationApiPathBuilder(
        conversations = conversations,
        appContext = context,
        generationErrorFormatter = { raw ->
            normalizePersistedGenerationErrorText(context, raw)
        },
        toolDefinitions = toolExecutor,
    )
    private val completionEffects = GenerationCompletionEffectsExecutor(
        isAppInForeground = { AppForegroundTracker.isInForeground },
        notify = ::showTerminalNotification,
        isVoiceCallActive = { VoiceCallService.isCallActive },
    )

    /** Semantic message search — delegates to the RAG tool provider, which owns the
     *  embedding-search logic. Kept here as the entry point used by ChatViewModel's
     *  in-app conversation search. */
    internal suspend fun semanticSearch(query: String, limit: Int, ctx: SemanticSearchInput): List<Pair<MessageEntity, Float>> =
        toolExecutor.semanticSearch(query, limit, ctx)

    internal fun showTerminalNotification(
        text: String,
        conversationId: String,
        status: MessageStatus,
    ) {
        val category = com.newoether.agora.service.NotificationOrigins.category(conversationId)
        if (!notificationOptions()[category]) return
        AgoraForegroundService.showTerminalNotification(
            category = category,
            context = app,
            responseText = replaceCustomProviderIdsForDisplay(text, customProviders()),
            conversationId = conversationId,
            isError = status == MessageStatus.ERROR,
        )
    }

    internal fun fixedContextTokenCost(config: GenerationConfig, context: ToolAdmission): Int =
        contextAccounting.fixedContextTokenCost(config, context)

    internal fun fixedContextComposition(
        config: GenerationConfig,
        context: ToolAdmission,
    ): FixedContextComposition = contextAccounting.fixedContextComposition(config, context)

    internal fun includesAssistantReasoning(config: GenerationConfig, context: ToolAdmission): Boolean =
        contextAccounting.includesAssistantReasoning(config, context)

    /** Session tool selector data; [probe] is explained at [SessionToolCatalog.build]. */
    internal fun sessionToolCatalog(config: GenerationConfig, context: ToolAdmission, probe: ToolAdmission = context) =
        SessionToolCatalog.build(
            modelId = config.modelId,
            context = context,
            definitionsByGroup = toolExecutor.sessionToolGroups(probe, config.lowContextModeEnabled),
            lowContextMode = config.lowContextModeEnabled,
            probe = probe,
        )

    internal suspend fun resolvedFixedContextTokenCost(config: GenerationConfig, context: ToolAdmission): Int =
        contextAccounting.resolvedFixedContextTokenCost(config, context)

    internal suspend fun buildApiPath(request: GenerationApiPathRequest): GenerationApiPath =
        apiPathBuilder.build(request)

    internal suspend fun generate(
        request: BoundRunGenerationRequest,
        generationJob: Job?,
        callbacks: GenerationCallbacks,
        streamScope: StreamScope? = null,
        requestTrace: HttpClient.RequestTrace? = null,
    ): GenerationExecutionResult = HttpClient.withStreamScope(streamScope, requestTrace) {
        // The coroutine-local StreamScope keeps cancellation private to this generation.
        val execution = GenerationExecution(
            request, generationJob, callbacks, requestTrace, conversations,
            toolExecutor, context, CoroutineScope(currentCoroutineContext()),
        )
        execution.execute(app, apiPathBuilder, runFinalizationExecutor, completionEffects) { onMessagePersisted }
    }
}
