package com.newoether.agora.viewmodel

import com.newoether.agora.api.ProviderConfig
import com.newoether.agora.api.ToolDefinition
import com.newoether.agora.api.util.ContextTokenEstimator
import com.newoether.agora.api.util.projectGenerationStatusesForApi
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.util.Constants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class GenerationApiPathRequest(
    val parentId: String?,
    val conversationId: String,
    val config: GenerationConfig,
    val context: ToolAdmission,
    val loadedMessages: List<MessageEntity>? = null,
    val imageTranscriptionEnabled: Boolean = false,
)

internal data class GenerationApiPath(
    val messages: List<ChatMessage>,
    val providerConfig: ProviderConfig,
)

internal fun interface GenerationToolDefinitionSource {
    fun definitions(context: ToolAdmission): List<ToolDefinition>

    /**
     * Low Context Mode pays only for the two surfaces its composer still exposes: shell_list,
     * shell_exec and file_view_image behind the shell switch, web_search and web_fetch behind the
     * web-search switch. Every other tool family is dropped before pricing, dispatch and
     * authorization, and the kept schemas use compact descriptions so the small window stays
     * affordable.
     */
    fun minimalDefinitions(context: ToolAdmission): List<ToolDefinition> =
        definitions(context)
}

/**
 * Builds one immutable Provider request path from durable Room state.
 *
 * [loadedMessages] remains an explicit test/import seam. Production requests load only the
 * canonical selected path and never materialize off-path message payloads.
 */
internal class GenerationApiPathBuilder(
    private val conversations: ConversationRepository,
    private val generationErrorFormatter: (String) -> String,
    appContext: android.content.Context? = null,
    private val contextLoader: DurableSelectedContextLoader =
        DurableSelectedContextLoader(conversations, generationErrorFormatter, appContext = appContext),
    private val toolDefinitions: GenerationToolDefinitionSource,
) {
    /** The only path that may append a plan change. Tool continuations replay that input. */
    suspend fun buildInitial(runId: String, pass: Int, request: GenerationApiPathRequest): GenerationApiPath {
        val path = build(request)
        val messages = request.context.planInput.reconcileInputPlan(path.messages, runId) { id, snapshot ->
            conversations.recordInputPlan(request.conversationId, runId, pass, id, snapshot)
        }
        return if (messages === path.messages) path else path.copy(messages = messages)
    }

    suspend fun build(request: GenerationApiPathRequest): GenerationApiPath =
        withContext(Dispatchers.Default) {
            val config = request.config
            val definitions = if (config.lowContextModeEnabled) {
                toolDefinitions.minimalDefinitions(request.context)
            } else {
                toolDefinitions.definitions(request.context)
            }
            val includeAssistantReasoning = config.includesAssistantReasoning { definitions.isNotEmpty() }
            val fixedTokenCost = if (config.prompt.requestResolver == null) {
                ContextTokenEstimator.forModel(
                    config.modelId, com.newoether.agora.api.LocalModelRuntime::exactTokenCountOrNull,
                ).estimateFixed(
                    systemPrompt = config.prompt.effectiveSystemPrompt,
                    tools = definitions,
                    // The API-only invocation is materialized as a message of the path below,
                    // so counting it here would bill it twice and shrink the history budget.
                    initialUserPrompt = null,
                    codeExecutionEnabled = config.providerOptions.codeExecutionEnabled,
                    googleSearchEnabled = config.providerOptions.googleSearchEnabled,
                    openAiWebSearchEnabled = config.providerOptions.openAiWebSearchEnabled,
                )
            } else {
                0
            }
            val providerTokenBudget = if (config.prompt.requestResolver == null) {
                (config.maxContextWindow - fixedTokenCost).coerceAtLeast(1)
            } else {
                config.maxContextWindow
            }
            val currentPath = request.loadedMessages?.let { loaded ->
                projectLoadedSnapshot(
                    parentId = request.parentId,
                    loadedMessages = loaded,
                    includeStoredTranscriptions =
                        request.imageTranscriptionEnabled,
                )
            } ?: contextLoader.load(
                DurableSelectedContextRequest(
                    conversationId = request.conversationId,
                    anchorMessageId = request.parentId,
                    includeStoredTranscriptions =
                        request.imageTranscriptionEnabled,
                ),
            ).messages

            GenerationApiPath(
                messages = request.context.planInput.withCompactPlan(currentPath),
                providerConfig = ProviderConfig(
                    apiKey = config.endpoint.apiKey,
                    modelId = config.modelId,
                    // Successful stored descriptions have already removed their own image range.
                    // Undescribed images remain part of dispatch and context accounting.
                    includeImages = true,
                    includeAssistantReasoning = includeAssistantReasoning,
                    replayReasoningInHistory = config.reasoning.replayReasoningInHistory,
                    retries = config.retries,
                    userCa = config.endpoint.userCa,
                    systemPrompt = config.prompt.effectiveSystemPrompt,
                    maxContextWindow = providerTokenBudget,
                    codeExecutionEnabled = config.providerOptions.codeExecutionEnabled,
                    googleSearchEnabled = config.providerOptions.googleSearchEnabled,
                    thinkingEnabled = config.reasoning.thinkingEnabled,
                    thinkingLevel = config.reasoning.thinkingLevel,
                    thinkingBudgetEnabled = config.reasoning.thinkingBudgetEnabled,
                    thinkingBudgetTokens = config.reasoning.thinkingBudgetTokens,
                    openAiServiceTier = config.providerOptions.openAiServiceTier,
                    responsesApiEnabled = config.providerOptions.responsesApiEnabled,
                    anthropicCacheEnabled = config.providerOptions.anthropicCacheEnabled,
                    anthropicCacheTtl = config.providerOptions.anthropicCacheTtl,
                    openAiWebSearchEnabled = config.providerOptions.openAiWebSearchEnabled,
                    baseUrl = config.endpoint.baseUrl,
                    tools = definitions,
                    userPrepend = config.prompt.userPrepend,
                    userPostpend = config.prompt.userPostpend,
                    temperature = config.sampling.temperature,
                    maxTokens = config.sampling.maxTokens,
                    topP = config.sampling.topP,
                    frequencyPenalty = config.sampling.frequencyPenalty,
                    presencePenalty = config.sampling.presencePenalty,
                    promptCacheKey = request.conversationId.takeIf {
                        config.providerOptions.promptCacheKeyEnabled
                    },
                    sessionId = request.conversationId.takeIf {
                        config.providerName == Constants.PROVIDER_OPENCODE_GO ||
                            config.providerName == Constants.PROVIDER_OPENCODE_ACCOUNT ||
                            config.providerName == Constants.PROVIDER_COMMAND_CODE ||
                            config.providerName == Constants.PROVIDER_CHATGPT
                    },
                    requestResolver = config.prompt.requestResolver,
                ),
            )
        }

    private fun projectLoadedSnapshot(
        parentId: String?,
        loadedMessages: List<MessageEntity>,
        includeStoredTranscriptions: Boolean,
    ): List<ChatMessage> {
        val messagesById = loadedMessages.associateBy(MessageEntity::id)
        val pathEntities = mutableListOf<MessageEntity>()
        val visited = mutableSetOf<String>()
        var currentId = parentId
        while (currentId != null) {
            check(visited.add(currentId)) { "Provider context ancestry contains a cycle" }
            val message = messagesById[currentId] ?: break
            pathEntities.add(0, message)
            if (
                message.id.startsWith(Constants.COMPACT_MSG_PREFIX) &&
                message.status == MessageStatus.SUCCESS
            ) break
            currentId = message.parentId
        }
        return projectProviderMessages(
            entities = ApiPathAssembler.assemble(pathEntities, loadedMessages),
            includeStoredTranscriptions = includeStoredTranscriptions,
        ).let { messages ->
            projectGenerationStatusesForApi(messages, generationErrorFormatter)
        }
    }
}
