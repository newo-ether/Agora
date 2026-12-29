package com.newoether.agora.viewmodel

import com.newoether.agora.api.util.MALFORMED_TOOL_CALL_NAME
import com.newoether.agora.api.util.malformedToolCallResultText
import android.app.Application
import com.newoether.agora.api.ToolDefinition
import com.newoether.agora.data.MemoryManager
import com.newoether.agora.data.SkillManager
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.model.RunEffectIdentity
import com.newoether.agora.model.ToolCallData
import com.newoether.agora.model.ToolExecutionStates
import com.newoether.agora.sandbox.SandboxManagerFactory
import com.newoether.agora.tool.BuiltInToolNames
import com.newoether.agora.tool.ImageGenToolProvider
import com.newoether.agora.tool.MemoryToolProvider
import com.newoether.agora.tool.SkillToolProvider
import com.newoether.agora.tool.RagToolProvider
import com.newoether.agora.tool.SessionToolGroup
import com.newoether.agora.tool.ShellToolProvider
import com.newoether.agora.tool.ToolExecutionEvent
import com.newoether.agora.tool.ToolExecutionResult
import com.newoether.agora.tool.ToolImageStore
import com.newoether.agora.tool.ToolPresentationMetadata
import com.newoether.agora.tool.ScopedToolProvider
import com.newoether.agora.tool.WebSearchToolProvider
import com.newoether.agora.util.Constants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

internal data class AuthorizedToolCall(
    val batchIdentity: RunEffectIdentity,
    val callId: String,
    val name: String,
    val arguments: String,
    val context: ToolAdmission,
    val authorizedToolNames: Set<String>,
    val childAdmission: ChildAdmission? = null,
    /** When set, the call is never executed and this text is returned as its error result. */
    val rejectionText: String? = null,
    /** Per-generation single-image transcription flow; null disables it. */
    val toolImageTranscriber: (suspend (com.newoether.agora.model.ToolImageAttachment, suspend (String) -> Unit) -> String?)? = null,
)

internal data class AuthorizedToolResult(
    val batchIdentity: RunEffectIdentity,
    val callId: String,
    val result: ToolExecutionResult,
)

internal interface GenerationToolPresentationSource {
    fun presentationMetadata(name: String, arguments: String? = null): ToolPresentationMetadata?
}

/**
 * Executes one tool call from an already mailbox-authorized batch.
 *
 * This component owns the ToolProvider instances and their provider-local resources. It never
 * chooses a tool round, advances a Provider pass, persists a result, invokes the reducer, or
 * releases a runtime slot. Progress is presentation-only; the returned result retains the exact
 * accepted batch identity and call id supplied by the caller.
 */
internal class GenerationToolExecutor private constructor(
    private val providers: List<ScopedToolProvider<*>>,
    private val imageGenProvider: ImageGenToolProvider?,
) : GenerationToolDefinitionSource, GenerationToolPresentationSource {
    companion object {
        private val FILE_TOOL_NAMES = setOf(
            "file_read",
            "file_write",
            "file_edit",
            "file_multi_edit",
            "file_glob",
            "file_grep",
            "file_view_image",
        )

        fun createDefault(
            app: Application,
            conversations: ConversationRepository,
            memoryManager: MemoryManager,
            skillManager: SkillManager,
            sandboxFactory: SandboxManagerFactory?,
            additionalProviders: List<ScopedToolProvider<*>>,
            confirmShellCommand: suspend (
                server: String,
                summary: String,
                conversationId: String?,
                detail: ShellActionDetail?,
                description: String,
            ) -> Boolean,
            generatingConversationIds: () -> Set<String> = { emptySet() },
        ): GenerationToolExecutor {
            val imageGenProvider = ImageGenToolProvider(app, sandboxFactory)
            val shellProvider = ShellToolProvider(
                sandboxFactory = sandboxFactory,
                imageStore = ToolImageStore(app),
            ).also { provider ->
                provider.confirm = confirmShellCommand
            }
            return GenerationToolExecutor(
                providers = listOf(
                    com.newoether.agora.tool.TodoToolProvider(conversations),
                    com.newoether.agora.tool.GoalToolProvider(conversations),
                    MemoryToolProvider(memoryManager),
                    SkillToolProvider(skillManager),
                    WebSearchToolProvider(),
                    RagToolProvider(conversations, generatingConversationIds),
                    imageGenProvider,
                    shellProvider,
                ) + additionalProviders,
                imageGenProvider = imageGenProvider,
            )
        }

        internal fun forTest(providers: List<ScopedToolProvider<*>>): GenerationToolExecutor =
            GenerationToolExecutor(providers, imageGenProvider = null)
    }

    override fun definitions(context: ToolAdmission): List<ToolDefinition> =
        enabledProviders(context).flatMap { it.requestDefinitions(context, lowContextMode = false) }

    override fun minimalDefinitions(context: ToolAdmission): List<ToolDefinition> =
        enabledProviders(context).flatMap { it.requestDefinitions(context, lowContextMode = true) }

    // The selector and the request must price and send exactly the same schema for a mode.
    private fun ScopedToolProvider<*>.requestDefinitions(
        context: ToolAdmission,
        lowContextMode: Boolean,
    ): List<ToolDefinition> = when {
        !lowContextMode -> definitionsFor(context)
        this is ShellToolProvider -> minimalDefinitions(context.shellAccess)
        this is WebSearchToolProvider -> definitionsFor(context)
        else -> emptyList()
    }

    /**
     * Providers this session still exposes. A provider that maps to no group is never hidden, so a
     * provider added by an extension keeps behaving exactly as it did before grouping existed.
     */
    private fun enabledProviders(context: ToolAdmission): List<ScopedToolProvider<*>> {
        val disabled = SessionToolGroup.fromIds(context.disabledToolGroups)
        if (disabled.isEmpty()) return providers
        return providers.filter { provider ->
            SessionToolGroup.of(provider)?.let { it !in disabled } ?: true
        }
    }

    private fun isGroupEnabled(group: SessionToolGroup, context: ToolAdmission): Boolean =
        group !in SessionToolGroup.fromIds(context.disabledToolGroups)

    /**
     * Definitions per user-facing group, ignoring the session's disabled set. Selector only.
     * Low Context Mode sends only the compact Shell and Web definitions, so the selector prices
     * exactly those instead of the full catalog the request never carries.
     */
    fun sessionToolGroups(
        context: ToolAdmission,
        lowContextMode: Boolean = false,
    ): Map<SessionToolGroup, List<ToolDefinition>> {
        // Only the preview lists switchable tools even while their session group is off.
        val preview = context.copy(disabledToolGroups = emptySet())
        val groups = linkedMapOf<SessionToolGroup, MutableList<ToolDefinition>>()
        for (provider in providers) {
            val group = SessionToolGroup.of(provider) ?: continue
            val definitions = provider.requestDefinitions(preview, lowContextMode)
            groups.getOrPut(group) { mutableListOf() }.addAll(definitions)
        }
        return groups
    }

    fun imageDefinitions(context: ToolAdmission): List<ToolDefinition> =
        imageGenProvider
            ?.takeIf { isGroupEnabled(SessionToolGroup.IMAGE, context) }
            ?.definitionsFor(context)
            .orEmpty()

    fun memoryDefinitions(context: ToolAdmission): List<ToolDefinition> =
        providers.filterIsInstance<MemoryToolProvider>()
            .filter { isGroupEnabled(SessionToolGroup.MEMORY, context) }
            .flatMap { it.definitionsFor(context) }

    fun webSearchDefinitions(context: ToolAdmission): List<ToolDefinition> =
        providers.filterIsInstance<WebSearchToolProvider>()
            .filter { isGroupEnabled(SessionToolGroup.WEB, context) }
            .flatMap { it.definitionsFor(context) }

    fun ragDefinitions(context: ToolAdmission): List<ToolDefinition> =
        providers.filterIsInstance<RagToolProvider>()
            .filter { isGroupEnabled(SessionToolGroup.PAST_CONVERSATIONS, context) }
            .flatMap { it.definitionsFor(context) }

    fun shellDefinitions(context: ToolAdmission): List<ToolDefinition> =
        providers.filterIsInstance<ShellToolProvider>()
            .filter { isGroupEnabled(SessionToolGroup.TERMINAL, context) }
            .flatMap { it.definitionsFor(context) }
            .filter { it.function.name !in FILE_TOOL_NAMES }

    fun fileDefinitions(context: ToolAdmission): List<ToolDefinition> =
        providers.filterIsInstance<ShellToolProvider>()
            .filter { isGroupEnabled(SessionToolGroup.TERMINAL, context) }
            .flatMap { it.definitionsFor(context) }
            .filter { it.function.name in FILE_TOOL_NAMES }

    override fun presentationMetadata(name: String, arguments: String?): ToolPresentationMetadata? {
        if (name.isBlank()) return null
        val canonicalName = BuiltInToolNames.canonical(name)
        for (provider in providers) {
            provider.presentationMetadata(canonicalName, arguments)?.let { return it }
        }
        return null
    }

    suspend fun semanticSearch(
        query: String,
        limit: Int,
        context: SemanticSearchInput,
    ): List<Pair<MessageEntity, Float>> = providers.filterIsInstance<RagToolProvider>()
        .first()
        .semanticSearch(query, limit, context)

    /** Cleanup side effect only; it cannot authorize continuation or change runtime state. */
    suspend fun acknowledgeCommittedShellJobs(
        calls: List<ToolCallData>,
        context: ToolAdmission,
    ) {
        providers.filterIsInstance<ShellToolProvider>()
            .firstOrNull()
            ?.acknowledgeCommittedJobs(calls, context.shellAccess)
    }

    suspend fun execute(
        call: AuthorizedToolCall,
        onEvent: suspend (ToolExecutionEvent) -> Unit,
    ): AuthorizedToolResult {
        val toolName = BuiltInToolNames.canonical(call.name)
        val authorizedNames = call.authorizedToolNames.mapTo(mutableSetOf(), BuiltInToolNames::canonical)
        call.rejectionText?.let { text ->
            return call.result(ToolExecutionResult(text = text, isError = true))
        }
        if (call.name == MALFORMED_TOOL_CALL_NAME) {
            // Stand-in for a damaged call: never executed, answered with what was wrong.
            return call.result(
                ToolExecutionResult(text = malformedToolCallResultText(call.arguments), isError = true),
            )
        }
        if (toolName !in authorizedNames) {
            return call.result(
                ToolExecutionResult(
                    text = "Error executing tool '${call.name}': tool was not authorized for this provider pass",
                    isError = true,
                ),
            )
        }
        val completeArguments = call.arguments.ifBlank { "{}" }
        val argumentsAreCompleteObject = runCatching {
            Json.parseToJsonElement(completeArguments).jsonObject
        }.isSuccess
        if (!argumentsAreCompleteObject) {
            return call.result(
                ToolExecutionResult(
                    text = "Error executing tool '${call.name}': arguments are not a complete JSON object",
                    isError = true,
                ),
            )
        }

        val executionTimeoutMs = toolExecutionTimeoutMs(
            toolName = toolName,
            defaultTimeoutMs = call.context.toolTimeoutMs,
        )
        val result = try {
            val provider = providers.firstOrNull { it.handles(toolName) }
                ?: return call.result(
                    ToolExecutionResult(text = "Unknown tool: ${call.name}", isError = true),
                )
            SessionToolGroup.of(provider)
                ?.takeUnless { isGroupEnabled(it, call.context) }
                ?.let { group ->
                    return call.result(
                        ToolExecutionResult(
                            text = "Error executing tool '${call.name}': " +
                                "the ${group.id} tool group is disabled for this session",
                            isError = true,
                        ),
                    )
                }
            // A blocking provider must not pin the stream consumer forever. The detached attempt
            // lets the deadline stop awaiting immediately; cancellation still reaches cooperative
            // provider work and the tool round receives a recoverable error.
            val attemptJob = Job()
            val attempt = CoroutineScope(currentCoroutineContext() + attemptJob).async {
                var completedResult: ToolExecutionResult? = null
                provider.dispatch(
                    toolName, completeArguments, call.context, call.batchIdentity, call.childAdmission,
                ).collect { event ->
                    currentCoroutineContext().ensureActive()
                    // An extension may emit stale progress or a second completion after settlement.
                    if (completedResult != null) return@collect
                    if (event is ToolExecutionEvent.Completed) {
                        completedResult = event.result
                    }
                    onEvent(event)
                }
                completedResult
                    ?: ToolExecutionResult(
                        text = "Error executing tool '${call.name}': provider ended without a result",
                        isError = true,
                    )
            }
            try {
                withTimeout(executionTimeoutMs) { attempt.await() }
            } finally {
                attemptJob.cancel()
            }
        } catch (error: TimeoutCancellationException) {
            ToolExecutionResult(
                text = "Error executing tool '${call.name}': timed out after ${executionTimeoutMs}ms",
                isError = true,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            ToolExecutionResult(
                text = "Error executing tool '${call.name}': ${error.localizedMessage ?: "Unknown error"}",
                isError = true,
            )
        }
        return call.result(result)
    }

    private fun AuthorizedToolCall.result(result: ToolExecutionResult) = AuthorizedToolResult(
        batchIdentity = batchIdentity,
        callId = callId,
        result = result,
    )
}

internal fun toolExecutionTimeoutMs(
    toolName: String,
    defaultTimeoutMs: Long,
): Long = when (BuiltInToolNames.canonical(toolName)) {
    "image_generate" -> Constants.IMAGE_GENERATION_TIMEOUT_MS
    // Ask User owns one configured deadline for its whole question set.
    "ask_user" -> Long.MAX_VALUE
    else -> defaultTimeoutMs
}

internal fun appendBoundedToolOutput(
    current: String?,
    delta: String,
    maxChars: Int = 32 * 1024,
): String {
    if (delta.isEmpty()) return current.orEmpty()
    val combined = current.orEmpty() + delta
    return if (combined.length <= maxChars) combined
    else combined.takeLast(maxChars)
}

internal fun finalToolState(result: ToolExecutionResult, originalToolName: String): String {
    val toolName = BuiltInToolNames.canonical(originalToolName)
    val protocol = result.structuredContent ?: result.text.takeUnless {
        toolName == "memory_read" || toolName == "active_memory_read" ||
            toolName == "skill_read" || toolName.startsWith("mcp_")
    }
    val resultObject = runCatching {
        Json.parseToJsonElement(protocol.orEmpty()).jsonObject
    }.getOrNull()
    val jobTool = toolName in setOf("shell_exec", "shell_job_get", "shell_job_wait", "shell_job_stop")
    val payload = if (jobTool) resultObject?.get("result") as? JsonObject ?: resultObject else resultObject
    val errorCode = (payload?.get("error") as? JsonPrimitive)?.contentOrNull
        ?: (resultObject?.get("error") as? JsonPrimitive)?.contentOrNull
    if (errorCode == "no_results") return ToolExecutionStates.EMPTY
    val failedFlag = (payload?.get("failed") as? JsonPrimitive)?.content == "true" ||
        (resultObject?.get("failed") as? JsonPrimitive)?.content == "true"
    if (result.isError || failedFlag || !errorCode.isNullOrBlank()) {
        return ToolExecutionStates.FAILED
    }
    if (result.text.isEmpty() && result.structuredContent == null && result.images.isEmpty()) {
        return ToolExecutionStates.EMPTY
    }
    val jobState = if (jobTool) (payload?.get("state") as? JsonPrimitive)?.content?.lowercase() else null
    if (jobState == "stopped" || jobState == "interrupted") return ToolExecutionStates.STOPPED
    val isBackground = (resultObject?.get("background") as? JsonPrimitive)
        ?.content
        ?.toBooleanStrictOrNull() == true ||
        (
            jobState in setOf("running", "stopping", "settling") &&
                (payload?.get("job_id") ?: resultObject?.get("job_id")) != null
            )
    return if (isBackground) ToolExecutionStates.BACKGROUND_RUNNING
    else ToolExecutionStates.SUCCEEDED
}
