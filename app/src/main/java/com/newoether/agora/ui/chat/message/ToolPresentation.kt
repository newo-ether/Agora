package com.newoether.agora.ui.chat.message

import com.newoether.agora.api.util.MALFORMED_TOOL_CALL_NAME
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.ToolExecutionStates
import com.newoether.agora.remote.RemoteSource
import com.newoether.agora.remote.tools.RemoteToolCatalog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** Only Agora's own remote session carries the same built-in tool schema as local chat. */
internal val MessageSegment.usesNativeToolPresentation: Boolean
    get() = remoteToolSource == null || remoteToolSource == RemoteSource.AGORA.id

internal val MessageSegment.isDeferredAgoraTool: Boolean
    get() = remoteToolSource == RemoteSource.AGORA.id && remoteDetailRevision != null

internal enum class ToolKind {
    MEMORY_LIST,
    MEMORY_READ,
    MEMORY_CREATE,
    MEMORY_EDIT,
    MEMORY_DELETE,
    MEMORY_UPDATE_ACTIVE,
    SKILL_LIST,
    SKILL_READ,
    SKILL_CREATE,
    SKILL_EDIT,
    SKILL_DELETE,
    WEB_SEARCH,
    WEB_FETCH,
    CONVERSATION_SEARCH,
    CONVERSATION_LIST,
    CONVERSATION_READ,
    SHELL_LIST,
    SHELL_EXECUTE,
    SHELL_JOB_LIST,
    SHELL_JOB_GET,
    SHELL_JOB_WAIT,
    SHELL_JOB_STOP,
    FILE_READ,
    FILE_WRITE,
    FILE_TRANSFER,
    FILE_EDIT,
    FILE_GLOB,
    FILE_GREP,
    IMAGE_VIEW,
    IMAGE_GENERATE,
    TASK_CREATE,
    TASK_LIST,
    TASK_DELETE,
    LOOP_START,
    LOOP_STATUS,
    LOOP_STOP,
    PHONE,
    ASK_USER,
    TODO_READ,
    TODO_UPDATE,
    SUBAGENT_SPAWN,
    SUBAGENT_SEND,
    SUBAGENT_WAIT,
    SUBAGENT_LIST,
    SUBAGENT_STOP,
    SUBAGENT_DELETE,
    MCP_LIST,
    MCP_SEARCH,
    MCP,
    UNKNOWN,
}

internal enum class ToolPresentationState {
    CALLING,
    RUNNING,
    COMPLETED,
    EMPTY,
    FAILED,
    TIMED_OUT,
    STOPPED,
    BACKGROUND_RUNNING,
}

internal data class ToolPresentation(
    val toolName: String,
    val kind: ToolKind,
    val state: ToolPresentationState,
    val arguments: JsonObject?,
    val result: JsonElement?,
    val rawArguments: String?,
    val rawResult: String?,
    val rawTextResult: String?,
    val rawStructuredResult: String?,
    val liveOutput: String?,
    /** Live copy completion for long file transfers, 0..1; null outside a running transfer. */
    val liveFraction: Float? = null,
    val subject: String?,
    val device: String?,
    /** Web-search backend that answered, as reported by the search tool's envelope. */
    val provider: String? = null,
    val count: Int?,
    val errorMessage: String?,
    val exitCode: Int?,
    val jobId: String?,
    val outputLength: Int?,
    val jobState: String? = null,
    val operation: String? = null,
    val destination: String? = null,
    val outcome: String? = null,
    val answeredCount: Int? = null,
    val transferBytes: Long? = null,
) {
    /**
     * Drives the group loading indicator. BACKGROUND_RUNNING is deliberately excluded: a
     * detached background shell job must not occupy the loading bar once its tool round ends —
     * the card shows its own "running in background" status instead.
     */
    val isActive: Boolean
        get() = state == ToolPresentationState.CALLING ||
            state == ToolPresentationState.RUNNING
}

internal object ToolPresentationResolver {
    private val json = Json { ignoreUnknownKeys = true }

    /** What Agora's malformed-call stand-in carried: the tool name and arguments the model sent. */
    internal data class MalformedCallOriginals(val name: String?, val arguments: String?)

    /**
     * Agora replaces a call it cannot execute with a stand-in under [MALFORMED_TOOL_CALL_NAME], and
     * keeps what the model actually sent inside the argument envelope so the round stays pairable.
     * That envelope is transport bookkeeping, not what the user asked to see: the card should show
     * the tool the model named and the arguments it streamed.
     */
    internal fun malformedCallOriginals(
        toolName: String,
        rawArguments: String?,
    ): MalformedCallOriginals? {
        if (toolName != MALFORMED_TOOL_CALL_NAME) return null
        val fields = runCatching { json.parseToJsonElement(rawArguments.orEmpty()) as? JsonObject }
            .getOrNull()
            ?: return null
        fun text(key: String) = (fields[key] as? JsonPrimitive)?.contentOrNull
        return MalformedCallOriginals(
            name = text("original_name")?.takeIf { it.isNotBlank() },
            arguments = text("original_arguments"),
        )
    }

    fun kindForToolName(toolName: String?): ToolKind =
        kindFor(com.newoether.agora.tool.BuiltInToolNames.canonical(toolName.orEmpty()))

    private const val RESOLVED_CACHE_SIZE = 64

    // Composition resolves every visible tool row on each stream snapshot. A finished segment no
    // longer changes, so its presentation is computed once instead of re-parsing its result JSON.
    private val resolvedFinished = object : LinkedHashMap<MessageSegment, ToolPresentation>(
        RESOLVED_CACHE_SIZE, 0.75f, true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<MessageSegment, ToolPresentation>) =
            size > RESOLVED_CACHE_SIZE
    }

    fun resolve(segment: MessageSegment): ToolPresentation {
        if (segment.toolResult == null) return compute(segment)
        synchronized(resolvedFinished) { resolvedFinished[segment] }?.let { return it }
        val presentation = compute(segment)
        synchronized(resolvedFinished) { resolvedFinished[segment] = presentation }
        return presentation
    }

    private fun compute(segment: MessageSegment): ToolPresentation {
        val toolName = if (segment.usesNativeToolPresentation) {
            com.newoether.agora.tool.BuiltInToolNames.canonical(segment.toolName.orEmpty())
        } else if (segment.isImageGenerationSegment()) "image_generate" else segment.toolName.orEmpty()
        val remoteShell = if (!segment.usesNativeToolPresentation && isRemoteShellTool(toolName)) {
            mapRemoteToolDetail(segment.remoteToolSource, toolName, segment.toolArgs,
                segment.toolResult ?: segment.toolProgress, segment.toolState)
        } else null
        val remoteShellBody = remoteShell?.body as? ToolDetailBody.Shell
        val malformed = malformedCallOriginals(toolName, segment.toolArgs)
        val kind = if (remoteShellBody != null) ToolKind.SHELL_EXECUTE else kindForToolName(toolName)
        val displayArguments = malformed?.arguments ?: segment.toolArgs
        val resultElement = parseElement(
            segment.toolStructuredResult ?: segment.toolResult.takeUnless {
                kind == ToolKind.MEMORY_READ || kind == ToolKind.SKILL_READ || kind == ToolKind.MCP
            },
        )
        val resultEnvelope = resultElement as? JsonObject
        val resultObject = effectiveResultObject(kind, resultEnvelope)
        val remoteFailure = if (segment.usesNativeToolPresentation) remoteFailure(toolName, resultEnvelope) else null
        val errorCode = resultObject.string("error") ?: resultEnvelope.string("error")
        val provider = if (kind == ToolKind.WEB_SEARCH) {
            resultObject.string("provider") ?: resultEnvelope.string("provider")
        } else null
        val exitCode = remoteShellBody?.status?.toIntOrNull()
            ?: resultObject.int("exit_code") ?: resultEnvelope.int("exit_code")
        val explicitState = stateFromWire(segment.toolState)
        // Until a result arrives, arguments can still be a JSON prefix and can also contain a very
        // large file payload. Never strictly parse that growing buffer on the UI thread. The
        // bounded prefix resolver below extracts only live summary hints; final semantic parsing
        // remains available once the call has produced a result.
        val argumentsAwaitingResult =
            segment.toolResult == null && segment.toolStructuredResult == null
        val args = if (argumentsAwaitingResult) null else parseObject(displayArguments)
        val remoteAction = segment.remoteCardKey(args)
        val streamingHints = StreamingToolArgumentHintResolver.resolve(kind, displayArguments)
        val jobState = if (kind in setOf(ToolKind.SHELL_EXECUTE, ToolKind.SHELL_JOB_GET,
                ToolKind.SHELL_JOB_WAIT, ToolKind.SHELL_JOB_STOP)) resultObject.string("state")?.lowercase() else null
        // A timed-out job is its own terminal state, not a failure. The `timed_out` flag alone only
        // counts when no lifecycle state was reported: shell_job_wait's wait expiry also sets it,
        // but that payload carries state "running" and must stay BACKGROUND_RUNNING.
        val timedOut = segment.toolState == "timed_out" || jobState == "timed_out" ||
            (jobState == null && (resultObject.boolean("timed_out") == true ||
                resultEnvelope.boolean("timed_out") == true))
        val background = resultEnvelope.boolean("background") == true ||
            jobState in setOf("running", "stopping", "settling") &&
            (resultObject.string("job_id") ?: resultEnvelope.string("job_id")) != null
        // Only revision-bound native previews omit large results. A prefix is not a page count.
        val deferred = segment.isDeferredAgoraTool
        val sizes = if (deferred) resultObject?.get("_previewArraySizes") as? JsonObject else null
        val count = semanticCount(kind, resultObject, sizes)
            ?: (if (deferred) null else tolerantSemanticCount(kind, segment.toolStructuredResult ?: segment.toolResult))
            ?: if (kind == ToolKind.MEMORY_READ || kind == ToolKind.SKILL_READ) {
                selectedReadNames(kind, args)?.size ?: streamingHints.count
            } else null
        // Failure semantics are authoritative. A Conch error envelope, an explicit `failed` flag, a
        // FAILED wire state must never render as an empty or
        // completed card just because the payload has no readable content field. The one exception
        // is a provider-declared empty result (`no_results`), which is an explicit success even when
        // the protocol row carries a terminal FAILED state.
        val declaredEmpty = kind != ToolKind.FILE_TRANSFER && errorCode == "no_results"
        val failureCode = errorCode?.takeIf { it.isNotBlank() && !declaredEmpty }
        val failedFlag = resultObject.boolean("failed") == true ||
            resultEnvelope.boolean("failed") == true
        val wireFailure = explicitState == ToolPresentationState.FAILED
        val invalidTransferReceipt = kind == ToolKind.FILE_TRANSFER &&
            explicitState != ToolPresentationState.STOPPED &&
            (segment.toolResult != null || segment.toolStructuredResult != null ||
                explicitState in setOf(ToolPresentationState.COMPLETED, ToolPresentationState.EMPTY)) &&
            !validFileTransferReceipt(resultObject)
        val failed = !declaredEmpty && (failureCode != null || remoteFailure != null || failedFlag || wireFailure ||
            kind == ToolKind.FILE_TRANSFER && (fileTransferFailed(resultObject) || invalidTransferReceipt))
        // Desktop resolves empty reads before the gateway drops the content from the preview.
        val semanticEmpty = !failed && isSemanticEmpty(
            kind = kind,
            rawResult = segment.toolResult.orEmpty(),
            deferred = deferred,
            result = resultObject,
            value = resultElement,
            count = count,
            errorCode = errorCode,
        )
        // A timeout carries no error text: the capsule already says Timeout, and the old
        // "command timed out" detail line only restated that.
        val error = if (!failed || timedOut) {
            null
        } else if (kind == ToolKind.FILE_TRANSFER) {
            fileTransferError(resultObject, segment.toolResultText ?: segment.toolResult)
        } else {
            remoteFailure.string("message")?.takeIf(String::isNotBlank)
                ?: remoteFailure.string("code")?.takeIf(String::isNotBlank)?.replace('_', ' ')
                ?: failureCode?.let { code ->
                (resultObject.string("message") ?: resultEnvelope.string("message")
                    ?: resultObject.string("detail") ?: resultEnvelope.string("detail"))
                    ?.takeIf { it.isNotBlank() }
                    ?: code.replace('_', ' ')
            } ?: (resultObject.string("message") ?: resultEnvelope.string("message"))
                ?.takeIf { it.isNotBlank() }
                ?: (segment.toolResultText ?: segment.toolResult)
                    ?.takeIf {
                        resultElement !is JsonObject && it.isNotBlank() && parseElement(it) == null
                    }
        }
        val state = when {
            remoteAction != null && explicitState == ToolPresentationState.STOPPED -> ToolPresentationState.STOPPED
            remoteAction != null && explicitState == ToolPresentationState.TIMED_OUT -> ToolPresentationState.TIMED_OUT
            remoteAction != null && (failed || resultEnvelope.boolean("ok") == false) -> ToolPresentationState.FAILED
            remoteAction != null && !argumentsAwaitingResult -> ToolPresentationState.COMPLETED
            kind == ToolKind.FILE_TRANSFER -> when {
                explicitState == ToolPresentationState.STOPPED -> ToolPresentationState.STOPPED
                failed -> ToolPresentationState.FAILED
                segment.toolResult != null || segment.toolStructuredResult != null -> ToolPresentationState.COMPLETED
                else -> explicitState ?: if (segment.toolProgress.isNullOrEmpty()) ToolPresentationState.CALLING
                    else ToolPresentationState.RUNNING
            }
            segment.toolResult == null -> explicitState ?: run {
                if (segment.toolProgress.isNullOrEmpty()) ToolPresentationState.CALLING
                else ToolPresentationState.RUNNING
            }
            timedOut -> ToolPresentationState.TIMED_OUT
            failed -> ToolPresentationState.FAILED
            jobState == "stopped" || jobState == "interrupted" -> ToolPresentationState.STOPPED
            semanticEmpty -> ToolPresentationState.EMPTY
            background -> ToolPresentationState.BACKGROUND_RUNNING
            explicitState == ToolPresentationState.STOPPED -> ToolPresentationState.STOPPED
            else -> explicitState ?: ToolPresentationState.COMPLETED
        }
        return ToolPresentation(
            toolName = malformed?.name ?: toolName,
            kind = kind,
            state = state,
            arguments = args,
            result = resultObject ?: resultElement,
            rawArguments = displayArguments,
            rawResult = segment.toolResult,
            rawTextResult = segment.toolResultText,
            rawStructuredResult = segment.toolStructuredResult,
            liveOutput = segment.toolProgress,
            liveFraction = segment.toolProgressFraction,
            subject = normalizeToolSummarySubject(
                remoteShell?.codeArgument?.text ?: subject(kind, args, resultObject)
                    ?: subject(kind, args, resultEnvelope)
                    ?: streamingHints.subject,
            ),
            device = resultEnvelope.string("server")
                ?: resultObject.string("server")
                ?: segment.toolTarget
                ?: args.string("server")
                ?: streamingHints.server,
            provider = provider,
            count = count,
            errorMessage = error,
            exitCode = exitCode,
            jobId = resultEnvelope.string("job_id") ?: resultObject.string("job_id"),
            outputLength = resultObject.string("output")?.length,
            jobState = jobState,
            operation = if (toolName == RemoteToolCatalog.CALL || toolName == RemoteToolCatalog.SEARCH) remoteAction
                else (args.string("operation") ?: streamingHints.operation)?.trim()?.lowercase(),
            destination = normalizeToolSummarySubject(if (kind == ToolKind.FILE_TRANSFER) {
                fileTransferEndpoint(resultObject.transferText("destination_server") ?: args.string("destination_server"),
                    resultObject.transferText("destination_path") ?: args.string("destination_path")) ?: streamingHints.destination
            } else args.string("new_name") ?: streamingHints.destination),
            outcome = when (kind) {
                ToolKind.ASK_USER -> when {
                    resultObject.string("delivery") == "queued" -> "queued"
                    resultObject.boolean("answered") == true -> "answered"
                    resultObject.boolean("answered") == false -> "skipped"
                    resultObject.array("answers") != null || sizes.previewCount("answers") != null -> "answers"
                    else -> null
                }
                ToolKind.FILE_TRANSFER -> if (invalidTransferReceipt && !fileTransferFailed(resultObject)) "invalid_receipt"
                    else resultObject.transferText("status")
                ToolKind.LOOP_STOP -> resultObject.string("status")
                else -> null
            },
            transferBytes = if (kind == ToolKind.FILE_TRANSFER && validFileTransferReceipt(resultObject)) {
                resultObject?.get("bytes")?.let { (it as? JsonPrimitive)?.contentOrNull?.toLongOrNull() }
            } else null,
            answeredCount = if (kind == ToolKind.ASK_USER) {
                resultObject.array("answers")?.count { (it as? JsonObject).boolean("answered") == true }
                    ?: sizes.previewCount("answers")?.let { total ->
                        resultObject.previewCount("_previewAnsweredCount")?.takeIf { it <= total }
                    }
            } else null,
        )
    }

    internal fun remoteFailure(toolName: String, result: JsonObject?): JsonObject? {
        if (toolName != RemoteToolCatalog.CALL && toolName != RemoteToolCatalog.SEARCH) return null
        if (result.boolean("ok") != false) return null
        return result?.get("error") as? JsonObject
    }

    /** Durable foreground Shell results wrap the terminal job payload in a `result` envelope. */
    private fun effectiveResultObject(
        kind: ToolKind,
        envelope: JsonObject?,
    ): JsonObject? {
        if (envelope == null) return null
        if (kind != ToolKind.SHELL_EXECUTE && kind != ToolKind.SHELL_JOB_GET &&
            kind != ToolKind.SHELL_JOB_WAIT && kind != ToolKind.SHELL_JOB_STOP) return envelope
        return envelope["result"] as? JsonObject ?: envelope
    }

    private fun kindFor(name: String): ToolKind = when (name) {
        "memory_list" -> ToolKind.MEMORY_LIST
        "memory_read", "active_memory_read" -> ToolKind.MEMORY_READ
        "memory_create" -> ToolKind.MEMORY_CREATE
        "memory_edit" -> ToolKind.MEMORY_EDIT
        "memory_delete" -> ToolKind.MEMORY_DELETE
        "active_memory_update" -> ToolKind.MEMORY_UPDATE_ACTIVE
        "skill_list" -> ToolKind.SKILL_LIST
        "skill_read" -> ToolKind.SKILL_READ
        "skill_create" -> ToolKind.SKILL_CREATE
        "skill_edit" -> ToolKind.SKILL_EDIT
        "skill_delete" -> ToolKind.SKILL_DELETE
        "web_search", "openai_search", "deepseek_search", "google_search" -> ToolKind.WEB_SEARCH
        "web_fetch" -> ToolKind.WEB_FETCH
        "conversation_search" -> ToolKind.CONVERSATION_SEARCH
        "conversation_list" -> ToolKind.CONVERSATION_LIST
        "conversation_read" -> ToolKind.CONVERSATION_READ
        "shell_list" -> ToolKind.SHELL_LIST
        "shell_exec" -> ToolKind.SHELL_EXECUTE
        "shell_job_list" -> ToolKind.SHELL_JOB_LIST
        "shell_job_get" -> ToolKind.SHELL_JOB_GET
        "shell_job_wait" -> ToolKind.SHELL_JOB_WAIT
        "shell_job_stop" -> ToolKind.SHELL_JOB_STOP
        "file_read" -> ToolKind.FILE_READ
        "file_write" -> ToolKind.FILE_WRITE
        "file_transfer" -> ToolKind.FILE_TRANSFER
        "file_edit", "file_multi_edit" -> ToolKind.FILE_EDIT
        "file_glob" -> ToolKind.FILE_GLOB
        "file_grep" -> ToolKind.FILE_GREP
        "file_view_image" -> ToolKind.IMAGE_VIEW
        "image_generate" -> ToolKind.IMAGE_GENERATE
        "task_create" -> ToolKind.TASK_CREATE
        "task_list" -> ToolKind.TASK_LIST
        "task_delete" -> ToolKind.TASK_DELETE
        "loop_start" -> ToolKind.LOOP_START
        "loop_status" -> ToolKind.LOOP_STATUS
        "loop_stop" -> ToolKind.LOOP_STOP
        "phone_claim", "phone_release", "phone_screenshot", "phone_ui_tree", "phone_tap",
        "phone_long_press", "phone_swipe", "phone_type", "phone_key", "phone_app_launch", "phone_app_list" -> ToolKind.PHONE
        "ask_user" -> ToolKind.ASK_USER
        "todo_read" -> ToolKind.TODO_READ
        "todo_update" -> ToolKind.TODO_UPDATE
        "agent_spawn" -> ToolKind.SUBAGENT_SPAWN
        "agent_send_message" -> ToolKind.SUBAGENT_SEND
        "agent_wait" -> ToolKind.SUBAGENT_WAIT
        "agent_list" -> ToolKind.SUBAGENT_LIST
        "agent_stop" -> ToolKind.SUBAGENT_STOP
        "agent_delete" -> ToolKind.SUBAGENT_DELETE
        "mcp_list_servers" -> ToolKind.MCP_LIST
        "mcp_search_tools" -> ToolKind.MCP_SEARCH
        else -> if (name.startsWith("mcp_")) ToolKind.MCP else ToolKind.UNKNOWN
    }

    private fun stateFromWire(value: String?): ToolPresentationState? = when (value) {
        ToolExecutionStates.CALLING -> ToolPresentationState.CALLING
        ToolExecutionStates.RUNNING -> ToolPresentationState.RUNNING
        ToolExecutionStates.SUCCEEDED -> ToolPresentationState.COMPLETED
        ToolExecutionStates.EMPTY -> ToolPresentationState.EMPTY
        ToolExecutionStates.FAILED -> ToolPresentationState.FAILED
        ToolExecutionStates.STOPPED -> ToolPresentationState.STOPPED
        ToolExecutionStates.BACKGROUND_RUNNING -> ToolPresentationState.BACKGROUND_RUNNING
        else -> null
    }

    private fun parseObject(value: String?): JsonObject? =
        parseElement(value) as? JsonObject

    private fun parseElement(value: String?): JsonElement? {
        if (value == null) return null
        return runCatching { json.parseToJsonElement(value) }.getOrNull()
    }

    private fun semanticCount(kind: ToolKind, result: JsonObject?, sizes: JsonObject?): Int? {
        fun size(key: String) = result.array(key)?.size ?: sizes.previewCount(key)
        return when (kind) {
            ToolKind.MCP_LIST -> result.int("returned") ?: size("servers")
            ToolKind.MCP_SEARCH -> result.int("returned") ?: size("tools")
            ToolKind.MEMORY_LIST,
            ToolKind.SKILL_LIST -> size("files")
            ToolKind.WEB_SEARCH -> size("results")
            ToolKind.CONVERSATION_SEARCH -> size("results")
            ToolKind.CONVERSATION_LIST -> size("conversations")
            ToolKind.CONVERSATION_READ -> size("messages")
            ToolKind.SHELL_LIST -> size("devices")
            ToolKind.SHELL_JOB_LIST -> size("jobs")
            ToolKind.FILE_GLOB -> size("files")
            ToolKind.FILE_GREP -> size("matches")
            ToolKind.TASK_LIST -> size("tasks")
            ToolKind.ASK_USER -> size("answers") ?: result.int("questions")
                ?: result.boolean("answered")?.let { 1 }
            else -> null
        }
    }

    private fun tolerantSemanticCount(kind: ToolKind, rawResult: String?): Int? = when (kind) {
        ToolKind.CONVERSATION_SEARCH -> tolerantConversationCount(rawResult)
        else -> null
    }

    private fun tolerantConversationCount(rawResult: String?): Int? {
        if (rawResult.isNullOrBlank()) return null
        val document = StreamingJsonParser.parse(rawResult)
        val root = document.root as? StreamingJsonObject ?: return null
        val resultsEntry = root.entries.firstOrNull { it.key == "results" }
        val resultsArray = resultsEntry?.value as? StreamingJsonArray
        return resultsArray?.values?.size
    }

    private fun isSemanticEmpty(
        kind: ToolKind,
        rawResult: String,
        deferred: Boolean,
        result: JsonObject?,
        value: JsonElement?,
        count: Int?,
        errorCode: String?,
    ): Boolean {
        if (!deferred && rawResult.isEmpty()) return true
        if (count != null && count == 0) return true
        if (errorCode == "no_results") return true
        return when (kind) {
            ToolKind.TODO_READ, ToolKind.SUBAGENT_LIST -> (value as? JsonArray)?.isEmpty() == true
            ToolKind.SUBAGENT_WAIT -> result.array("results")?.isEmpty() == true
            ToolKind.FILE_READ -> result.string("content")?.isEmpty() ?: !deferred
            else -> false
        }
    }

    private fun subject(
        kind: ToolKind,
        arguments: JsonObject?,
        result: JsonObject?,
    ): String? = when (kind) {
        ToolKind.MEMORY_READ,
        ToolKind.SKILL_READ -> selectedReadNames(kind, arguments)?.singleOrNull()
            ?: arguments.string("name").takeIf { selectedReadNames(kind, arguments) == null }
        ToolKind.MEMORY_CREATE,
        ToolKind.MEMORY_EDIT,
        ToolKind.MEMORY_DELETE,
        ToolKind.SKILL_CREATE,
        ToolKind.SKILL_EDIT,
        ToolKind.SKILL_DELETE -> arguments.string("name")
        ToolKind.WEB_SEARCH,
        ToolKind.MCP_SEARCH,
        ToolKind.CONVERSATION_SEARCH -> arguments.string("query")
        ToolKind.WEB_FETCH -> arguments.string("url")
        ToolKind.CONVERSATION_READ -> result.string("title")
            ?: arguments.string("conversation_id")
        ToolKind.SHELL_EXECUTE -> arguments.string("command")
            ?: result.string("command")
        ToolKind.SHELL_JOB_GET,
        ToolKind.SHELL_JOB_WAIT,
        ToolKind.SHELL_JOB_STOP -> arguments.string("job_id")
            ?: result.string("job_id")
        ToolKind.FILE_READ,
        ToolKind.FILE_WRITE,
        ToolKind.FILE_EDIT,
        ToolKind.IMAGE_VIEW -> arguments.string("path")
            ?: result.string("path")
        ToolKind.FILE_TRANSFER -> fileTransferEndpoint(
            result.transferText("source_server") ?: arguments.string("source_server"),
            result.transferText("source_path") ?: arguments.string("source_path"),
        )
        ToolKind.FILE_GLOB,
        ToolKind.FILE_GREP -> arguments.string("pattern")
            ?: result.string("pattern")
        ToolKind.IMAGE_GENERATE -> arguments.string("prompt")
        ToolKind.TASK_CREATE -> arguments.string("name")
        ToolKind.TASK_DELETE -> arguments.string("id_or_name")
            ?: arguments.string("name")
            ?: arguments.string("task_id")
        else -> null
    }

    private fun selectedReadNames(kind: ToolKind, arguments: JsonObject?): List<String>? {
        val array = arguments.array("names") ?: return null
        val names = array.mapNotNull { it.primitiveContent()?.takeIf { name ->
            if (kind == ToolKind.MEMORY_READ) name.isNotEmpty() else name.isNotBlank()
        } }
        return names.takeIf {
            if (kind == ToolKind.MEMORY_READ) array.isNotEmpty() else names.isNotEmpty()
        }
    }

    private fun JsonObject?.string(key: String): String? =
        (this?.get(key) as? JsonPrimitive)?.contentOrNull

    private fun JsonObject?.int(key: String): Int? =
        (this?.get(key) as? JsonPrimitive)?.intOrNull

    private fun JsonObject?.boolean(key: String): Boolean? =
        (this?.get(key) as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject?.array(key: String): JsonArray? =
        this?.get(key) as? JsonArray

    private fun JsonObject?.previewCount(key: String): Int? =
        (this?.get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it >= 0 }

    private fun JsonElement.primitiveContent(): String? =
        (this as? JsonPrimitive)?.contentOrNull
}
