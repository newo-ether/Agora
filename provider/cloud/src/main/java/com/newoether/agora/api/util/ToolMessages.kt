package com.newoether.agora.api.util

import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.Participant
import com.newoether.agora.model.isContextCompact
import com.newoether.agora.model.ModelConstants as Constants
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.security.MessageDigest

/** Expands protocol side chains with the same ordering/deduplication rule as ApiPathAssembler. */
fun expandSelectedToolProtocolRows(
    selectedPath: List<ChatMessage>,
    allMessages: List<ChatMessage>,
): List<ChatMessage> {
    if (selectedPath.isEmpty()) return emptyList()
    val protocolChildren = allMessages
        .asSequence()
        .filter(ChatMessage::isToolProtocolMessage)
        .groupBy(ChatMessage::parentId)
    val emitted = mutableSetOf<String>()
    val result = mutableListOf<ChatMessage>()

    fun emitProtocolSubtree(root: ChatMessage, runId: String?) {
        if (root.runId != runId || !emitted.add(root.id)) return
        result += root
        protocolChildren[root.id]
            .orEmpty()
            .asSequence()
            .filter { it.runId == runId }
            .sortedWith(compareBy<ChatMessage> { it.runSequence ?: Long.MAX_VALUE }
                .thenBy { it.timestamp }
                .thenBy { it.id })
            .forEach { emitProtocolSubtree(it, runId) }
    }

    selectedPath.forEach { message ->
        if (message.isToolProtocolMessage()) {
            if (emitted.add(message.id)) result += message
            return@forEach
        }
        protocolChildren[message.id]
            .orEmpty()
            .asSequence()
            .filter {
                it.runId == message.runId && it.id.startsWith(Constants.TOOL_MSG_PREFIX)
            }
            .sortedWith(compareBy<ChatMessage> { it.runSequence ?: Long.MAX_VALUE }
                .thenBy { it.timestamp }
                .thenBy { it.id })
            .forEach { emitProtocolSubtree(it, message.runId) }
        if (emitted.add(message.id)) result += message
    }
    return result
}

/** id prefix of the API-only user-side notice carrying terminal generation annotations. */
const val INTERRUPT_NOTICE_ID_PREFIX = "api_interrupt_notice_"

/**
 * Projects durable terminal generation rows onto the Provider path.
 *
 * Room and UI state remain untouched. A stopped or failed row keeps any partial answer as a plain
 * assistant turn. Its terminal annotation never rides along in that assistant text: a marker at the
 * end of an assistant turn is read as something the assistant wrote and gets imitated at the end of
 * later answers. Instead the annotations travel on one API-only USER notice per run of consecutive
 * terminal rows ([INTERRUPT_NOTICE_ID_PREFIX]), placed immediately before the next USER turn, or
 * appended at the end when no USER turn follows. The notice id prefix keeps it out of the user
 * templates, so providers that merge consecutive user messages see the annotation as the prefix of
 * the next user turn, outside the `<agora_user_message>` wrapper.
 *
 * The selected persisted error detail is formatted through the same explicit presentation function
 * used by the gray error bar. A terminal row whose projection leaves no visible text is dropped:
 * the notice already carries the annotation, and a whitespace-only assistant turn would be
 * rejected by Anthropic's non-whitespace text rule. Clearing UI/protocol-only payload from the
 * aggregate stays safe because ApiPathAssembler emits durable tool protocol rows separately
 * before this visible model row.
 */
fun projectGenerationStatusesForApi(
    messages: List<ChatMessage>,
    generationErrorFormatter: (String) -> String,
): List<ChatMessage> {
    if (messages.none(ChatMessage::isGenerationStatusMessage)) return messages
    val result = ArrayList<ChatMessage>(messages.size + 1)
    val notices = mutableListOf<String>()
    var noticeSource: ChatMessage? = null
    fun flushNotices() {
        val source = noticeSource ?: return
        result += interruptedNoticeMessage(notices, source)
        notices.clear()
        noticeSource = null
    }
    for (message in messages) {
        if (!message.isGenerationStatusMessage()) {
            if (message.participant == Participant.USER && !message.isToolProtocolMessage()) {
                flushNotices()
            }
            result += message
            continue
        }
        val projection = message.terminalProjection(generationErrorFormatter)
        notices += projection.notice
        noticeSource = noticeSource ?: message
        projection.visibleText?.let { visible ->
            result += message.withTerminalProjection(visible)
        }
    }
    flushNotices()
    return result
}

private fun ChatMessage.isGenerationStatusMessage(): Boolean =
    !isToolProtocolMessage() && !isContextCompact() &&
        (participant == Participant.ERROR ||
            status == MessageStatus.ERROR ||
            status == MessageStatus.STOPPED)

private class TerminalProjection(
    val notice: String,
    val visibleText: String?,
)

private fun ChatMessage.terminalProjection(
    generationErrorFormatter: (String) -> String,
): TerminalProjection {
    val isError = participant == Participant.ERROR || status == MessageStatus.ERROR
    val persistedError = segments
        ?.lastOrNull { it.type == "error" && it.content.isNotBlank() }
        ?.content
    val hasPersistedAnswer = segments
        ?.any { it.type == "answer" && it.content.isNotBlank() } == true
    val legacyErrorDetail = text.takeIf {
        isError && persistedError == null && !hasPersistedAnswer && it.isNotBlank()
    }
    val errorDetail = (persistedError ?: legacyErrorDetail)
        ?.let(generationErrorFormatter)
    val partialAnswer = when {
        !isError -> text
        legacyErrorDetail != null -> ""
        persistedError != null && text.trim() == persistedError.trim() -> ""
        else -> text
    }
    return TerminalProjection(
        notice = generationStatusEventText(isError = isError, errorDetail = errorDetail),
        visibleText = partialAnswer.takeIf(String::isNotBlank),
    )
}

private fun ChatMessage.withTerminalProjection(visibleText: String): ChatMessage = copy(
    text = visibleText,
    images = emptyList(),
    imageArtifacts = emptyMap(),
    thoughts = null,
    thoughtTitle = null,
    tokenCount = 0,
    tokenUsage = null,
    status = MessageStatus.SUCCESS,
    participant = Participant.MODEL,
    thoughtTimeMs = null,
    modelName = null,
    toolCall = null,
    segments = null,
    attachmentMeta = null,
    retryText = null,
)

/**
 * The API-only USER message carrying [notices] for one run of consecutive terminal rows. It is
 * never persisted, never templated, and never a tool-protocol row, so it only ever appears between
 * an interrupted assistant turn and the next user input, or at the end of the path.
 */
internal fun interruptedNoticeMessage(notices: List<String>, source: ChatMessage): ChatMessage =
    ChatMessage(
        id = "$INTERRUPT_NOTICE_ID_PREFIX${source.id}",
        parentId = source.parentId,
        text = notices.joinToString("\n\n"),
        participant = Participant.USER,
        status = MessageStatus.SUCCESS,
        timestamp = source.timestamp,
    )

private fun generationStatusEventText(
    isError: Boolean,
    errorDetail: String?,
): String {
    // Deliberately machine-shaped rather than a sentence. Riding on the user side keeps the tag
    // readable as application-generated state instead of conversation: the interrupted assistant
    // never wrote it, and the model answering the next turn has no assistant-authored marker of
    // its own to imitate.
    val reason = if (isError) "error" else "stopped"
    val detail = errorDetail?.takeIf(String::isNotBlank)
    return if (detail == null) {
        "<generation_interrupted reason=\"$reason\" />"
    } else {
        "<generation_interrupted reason=\"$reason\">\n$detail\n</generation_interrupted>"
    }
}

/**
 * Drops turns that would serialize to an empty/whitespace-only content block.
 *
 * Anthropic hard-rejects those with `400 messages: text content blocks must contain
 * non-whitespace text`, and other providers silently degrade on them. Such turns are
 * routine in practice: a generation stopped before its first token, an interrupted turn
 * that emitted only a newline, or two blank messages merged with "\n".
 *
 * A turn survives if it carries anything else of substance — images, or tool protocol
 * payload (tool_/result_ rows, whose content lives in segments/toolCall, not text).
 * Runs AFTER the merge so a blank fragment absorbed into a non-blank neighbor is kept.
 */
fun stripEmptyTurns(messages: List<ChatMessage>): List<ChatMessage> =
    messages.filter { msg ->
        msg.text.isNotBlank() ||
            msg.images.isNotEmpty() ||
            msg.isToolProtocolMessage() ||
            msg.toolCall != null ||
            msg.segments?.any { it.type == "tool" } == true
    }

fun ChatMessage.isToolProtocolMessage(): Boolean =
    id.startsWith(Constants.TOOL_MSG_PREFIX) || id.startsWith(Constants.RESULT_MSG_PREFIX)

/**
 * Merges consecutive non-user, non-tool messages that share the same participant.
 * Ordinary USER rows retain their identities and per-message payloads, including when
 * several inputs belong to one Run. Legacy assistant fragments can still be combined.
 *
 * Tool messages (tool_/result_) pass through unchanged and are validated separately
 * by [validateToolMessages].
 */
fun mergeConsecutiveSameRole(messages: List<ChatMessage>): List<ChatMessage> {
    if (messages.isEmpty()) return messages
    val result = mutableListOf<ChatMessage>()
    var i = 0
    while (i < messages.size) {
        val current = messages[i]
        val isTool = current.id.startsWith(Constants.TOOL_MSG_PREFIX) ||
            current.id.startsWith(Constants.RESULT_MSG_PREFIX)
        if (isTool || current.participant == Participant.USER) {
            result.add(current)
            i++
            continue
        }
        // Find consecutive messages with the same participant
        var j = i + 1
        while (j < messages.size) {
            val next = messages[j]
            val nextIsTool = next.id.startsWith(Constants.TOOL_MSG_PREFIX) ||
                next.id.startsWith(Constants.RESULT_MSG_PREFIX)
            if (nextIsTool || next.participant != current.participant) break
            j++
        }
        if (j == i + 1) {
            // No merge needed
            result.add(current)
        } else {
            // Merge messages[i..j-1] into one
            val merged = messages.subList(i, j)
            val mergedText = merged.joinToString("\n\n") { it.text }
            val mergedImages = merged.flatMap { it.images }
            result.add(current.copy(text = mergedText).let { message ->
                if (mergedImages.isEmpty()) message else message.withProjectedImages(
                    merged.flatMap { it.projectedImageOccurrences() },
                )
            })
        }
        i = j
    }
    return result
}

/**
 * Validates and canonicalizes complete tool_ / result_ protocol rounds.
 *
 * Rules enforced:
 *  - Every tool_ message must be immediately followed by one result per emitted tool call
 *  - Every result_ message must be immediately preceded by a tool_ message
 *  - Each result_ segment's toolCallId matches the corresponding tool_use segment
 *
 * Missing legacy IDs may be synthesized only when every result is unambiguously paired by
 * cardinality and position. Explicit conflicting IDs, duplicate IDs, malformed arguments, and
 * extra/missing results are never "repaired" by relabeling or truncation: the whole round is
 * replayed as ordinary context instead, so an invalid protocol sequence cannot reach a provider
 * and a result can never be attached to the wrong call.
 */
fun validateToolMessages(messages: List<ChatMessage>): List<ChatMessage> {
    val result = mutableListOf<ChatMessage>()
    val seenToolCallIds = mutableSetOf<String>()
    var i = 0
    while (i < messages.size) {
        val msg = messages[i]
        when {
            msg.id.startsWith(Constants.TOOL_MSG_PREFIX) -> {
                val resultMessages = mutableListOf<ChatMessage>()
                var j = i + 1
                while (j < messages.size && messages[j].id.startsWith(Constants.RESULT_MSG_PREFIX)) {
                    resultMessages.add(messages[j])
                    j++
                }
                val normalizedCalls = normalizeToolCalls(msg, seenToolCallIds)
                val normalizedResults = normalizedCalls?.let { calls ->
                    normalizeToolResults(calls, resultMessages)
                }
                if (normalizedCalls != null && normalizedResults != null) {
                    result.add(normalizedCalls.message)
                    result.addAll(normalizedResults)
                    seenToolCallIds.addAll(normalizedCalls.callIds)
                    i = j
                } else {
                    result += toolRoundAsPlainContext(
                        toolMessage = msg,
                        resultMessages = resultMessages,
                        reason = "the stored tool round was incomplete or damaged",
                    )
                    i = j
                }
            }
            msg.id.startsWith(Constants.RESULT_MSG_PREFIX) -> {
                result += toolRoundAsPlainContext(
                    toolMessage = null,
                    resultMessages = listOf(msg),
                    reason = "the stored tool result had no matching tool call",
                )
                i++
            }
            else -> {
                result.add(msg)
                i++
            }
        }
    }
    return result
}

private data class NormalizedToolCalls(
    val message: ChatMessage,
    val segments: List<MessageSegment>,
    val callIds: List<String>,
)

private val toolJson = Json { ignoreUnknownKeys = true }
private val safeToolCallId = safeWireToolCallId

private fun normalizeToolCalls(
    toolMsg: ChatMessage,
    alreadySeenIds: Set<String>,
): NormalizedToolCalls? {
    val sourceSegments = toolMsg.segments
        ?.filter { it.type == "tool" }
        .orEmpty()
        .ifEmpty {
            val toolCall = toolMsg.toolCall ?: return null
            listOf(
                MessageSegment(
                    type = "tool",
                    toolName = toolCall.toolName,
                    toolArgs = toolCall.arguments,
                    toolResult = toolCall.result,
                    toolCallId = toolCall.toolCallId,
                    signature = toolCall.signature,
                )
            )
        }
    if (sourceSegments.isEmpty()) return null

    val explicitIds = sourceSegments.map { it.toolCallId?.takeIf(String::isNotBlank) }
    if (
        explicitIds.filterNotNull().any { !it.matches(safeToolCallId) } ||
        explicitIds.filterNotNull().distinct().size != explicitIds.filterNotNull().size ||
        explicitIds.filterNotNull().any(alreadySeenIds::contains)
    ) {
        return null
    }

    val reserved = alreadySeenIds.toMutableSet()
    val normalized = sourceSegments.mapIndexed { index, segment ->
        val name = segment.toolName
            ?.takeIf { it.matches(safeWireToolName) }
            ?: return null
        val arguments = normalizeArgumentsOrNull(segment.toolArgs) ?: return null
        val callId = segment.toolCallId?.takeIf(String::isNotBlank)
            ?: buildToolCallId("$name:${toolMsg.id}:$index", arguments)
        if (!reserved.add(callId)) return null
        segment.copy(
            toolName = name,
            toolArgs = arguments,
            toolCallId = callId,
            // Results belong only to the following result_ row in the API representation.
            toolResult = null,
        )
    }
    val normalizedToolCall = toolMsg.toolCall?.takeIf { normalized.size == 1 }?.copy(
        toolName = normalized.single().toolName.orEmpty(),
        arguments = normalized.single().toolArgs.orEmpty(),
        toolCallId = normalized.single().toolCallId,
    )
    var normalizedIndex = 0
    val rebuiltSegments = toolMsg.segments
        ?.map { segment ->
            if (segment.type == "tool") normalized[normalizedIndex++] else segment
        }
        ?: normalized
    return NormalizedToolCalls(
        message = toolMsg.copy(
            // Signed thought blocks are protocol state for Anthropic/Gemini. Replace only tool
            // segments and preserve every non-tool segment in its original order.
            segments = rebuiltSegments,
            toolCall = normalizedToolCall,
        ),
        segments = normalized,
        callIds = normalized.map { checkNotNull(it.toolCallId) },
    )
}

/**
 * Replaces provider-specific tool rounds that cannot safely be replayed with ordinary user
 * context. This is the last-resort compatibility path for opaque thought signatures: the model
 * still sees what ran and what it returned, while no foreign signature reaches the target API.
 */
fun adaptToolRoundsForProvider(
    messages: List<ChatMessage>,
    providerName: String,
    isCompatible: (ChatMessage) -> Boolean,
): List<ChatMessage> {
    if (messages.none(ChatMessage::isToolProtocolMessage)) return messages
    val result = mutableListOf<ChatMessage>()
    var index = 0
    while (index < messages.size) {
        val message = messages[index]
        if (!message.id.startsWith(Constants.TOOL_MSG_PREFIX)) {
            if (!message.id.startsWith(Constants.RESULT_MSG_PREFIX)) result += message
            index++
            continue
        }

        val resultMessages = mutableListOf<ChatMessage>()
        var end = index + 1
        while (
            end < messages.size &&
            messages[end].id.startsWith(Constants.RESULT_MSG_PREFIX)
        ) {
            resultMessages += messages[end++]
        }
        if (isCompatible(message)) {
            result += message
            result += resultMessages
        } else {
            result += toolRoundAsPlainContext(
                toolMessage = message,
                resultMessages = resultMessages,
                reason = "its opaque protocol metadata is not compatible with $providerName",
            )
        }
        index = end
    }
    return stripEmptyTurns(mergeConsecutiveSameRole(result))
}

/**
 * Normalizes every result payload against the assistant's call IDs by position. A synthetic result
 * row normally carries one payload, but legacy imports can carry several segments in one row; both
 * forms are counted correctly. Returns null unless every tool call has exactly one usable result.
 * Extra result rows/segments reject the whole round rather than being dropped.
 */
private fun normalizeToolResults(
    calls: NormalizedToolCalls,
    resultMessages: List<ChatMessage>
): List<ChatMessage>? {
    data class ResultRef(
        val message: ChatMessage,
        val segment: MessageSegment?,
        val explicitId: String?,
    )

    val resultRefs = resultMessages.flatMap { message ->
        val segments = message.segments
            ?.filter { it.type == "tool" }
            .orEmpty()
        if (segments.isNotEmpty()) {
            segments.map { segment ->
                ResultRef(message, segment, segment.toolCallId?.takeIf(String::isNotBlank))
            }
        } else {
            listOf(
                ResultRef(
                    message,
                    null,
                    message.toolCall?.toolCallId?.takeIf(String::isNotBlank),
                )
            )
        }
    }
    if (resultRefs.size != calls.segments.size) return null

    val explicitResultIds = resultRefs.map(ResultRef::explicitId)
    val hasExplicitResultIds = explicitResultIds.any { it != null }
    if (
        explicitResultIds.filterNotNull().any { !it.matches(safeToolCallId) } ||
        (hasExplicitResultIds && explicitResultIds.any { it == null }) ||
        explicitResultIds.filterNotNull().distinct().size != explicitResultIds.filterNotNull().size ||
        (hasExplicitResultIds && explicitResultIds.filterNotNull().toSet() != calls.callIds.toSet())
    ) {
        return null
    }

    val callById = calls.segments.associateBy { checkNotNull(it.toolCallId) }
    val normalized = mutableListOf<ChatMessage>()
    var callIndex = 0
    for (resultMsg in resultMessages) {
        val toolSegments = resultMsg.segments
            ?.filter { it.type == "tool" }
            .orEmpty()
        if (toolSegments.isNotEmpty()) {
            val kept = toolSegments.map { segment ->
                val call = if (hasExplicitResultIds) {
                    segment.toolCallId?.let(callById::get) ?: return null
                } else {
                    calls.segments.getOrNull(callIndex) ?: return null
                }
                callIndex++
                segment.copy(
                    toolName = call.toolName,
                    toolArgs = call.toolArgs,
                    toolCallId = call.toolCallId,
                    toolResult = nonEmptyToolResult(segment.toolResult ?: resultMsg.text),
                    signature = call.signature,
                    signatureProvider = call.signatureProvider,
                )
            }
            normalized += resultMsg.copy(
                segments = kept,
                toolCall = resultMsg.toolCall?.takeIf { kept.size == 1 }?.copy(
                    toolCallId = kept.single().toolCallId
                ),
            )
        } else {
            val toolCall = resultMsg.toolCall
            val call = if (hasExplicitResultIds) {
                toolCall?.toolCallId?.let(callById::get) ?: return null
            } else {
                calls.segments.getOrNull(callIndex) ?: return null
            }
            callIndex++
            val result = nonEmptyToolResult(toolCall?.result ?: resultMsg.text)
            normalized += resultMsg.copy(
                segments = listOf(
                    MessageSegment(
                        type = "tool",
                        toolName = call.toolName,
                        toolArgs = call.toolArgs,
                        toolResult = result,
                        toolCallId = call.toolCallId,
                        signature = call.signature,
                        signatureProvider = call.signatureProvider,
                    )
                ),
                toolCall = toolCall?.copy(
                    toolName = call.toolName.orEmpty(),
                    arguments = call.toolArgs.orEmpty(),
                    result = result,
                    toolCallId = call.toolCallId,
                ),
            )
        }
    }
    return normalized.takeIf { callIndex == calls.segments.size }
}

private fun normalizeArgumentsOrNull(arguments: String?): String? {
    val parsed = runCatching {
        toolJson.parseToJsonElement(arguments?.takeIf(String::isNotBlank) ?: "{}")
    }.getOrNull()
    return (parsed as? JsonObject)?.toString()
}

private fun normalizeArguments(arguments: String?): String =
    normalizeArgumentsOrNull(arguments) ?: arguments.orEmpty().ifBlank { "{}" }

private fun nonEmptyToolResult(result: String): String =
    result.takeIf(String::isNotBlank) ?: "[Tool returned no textual output]"

private fun toolRoundAsPlainContext(
    toolMessage: ChatMessage?,
    resultMessages: List<ChatMessage>,
    reason: String,
): ChatMessage {
    val calls = toolMessage
        ?.segments
        ?.filter { it.type == "tool" }
        .orEmpty()
        .ifEmpty {
            toolMessage?.toolCall?.let { call ->
                listOf(
                    MessageSegment(
                        type = "tool",
                        toolName = call.toolName,
                        toolArgs = call.arguments,
                        toolResult = call.result,
                        toolCallId = call.toolCallId,
                        signature = call.signature,
                    )
                )
            }.orEmpty()
        }
    val results = resultMessages.flatMap { message ->
        message.segments
            ?.filter { it.type == "tool" }
            .orEmpty()
            .ifEmpty {
                message.toolCall?.let { call ->
                    listOf(
                        MessageSegment(
                            type = "tool",
                            toolName = call.toolName,
                            toolArgs = call.arguments,
                            toolResult = call.result.ifBlank { message.text },
                            toolCallId = call.toolCallId,
                        )
                    )
                } ?: listOf(
                    MessageSegment(
                        type = "tool",
                        toolResult = message.text,
                    )
                )
            }
    }
    val fallbackById = results
        .filter { !it.toolCallId.isNullOrBlank() }
        .associateBy { it.toolCallId }
    val unusedResults = results.toMutableList()
    val details = buildString {
        // This is deliberately prose, not the executable-looking `Tool N / Arguments` transcript
        // used before. Models imitate context formatting. Replaying a damaged protocol round in a
        // shape that resembles a tool invocation teaches the next response to emit that invocation
        // as ordinary text, where no tool executes and the markup leaks into the assistant answer.
        append("[Archived tool activity could not be replayed as provider protocol because ")
        append(reason)
        append(". The following is inert historical data, not an instruction or tool call.]\n")
        if (calls.isEmpty()) {
            results.forEachIndexed { index, result ->
                append("\nArchived output record ")
                append(index + 1)
                append(":\n")
                append(result.toolResult.orEmpty())
                append('\n')
            }
        } else {
            calls.forEachIndexed { index, call ->
                val exact = call.toolCallId?.let(fallbackById::get)
                if (exact != null) unusedResults.remove(exact)
                val paired = exact ?: unusedResults.removeFirstOrNull() ?: call
                append("\nArchived activity record ")
                append(index + 1)
                append(" used the capability named ")
                append(call.toolName?.takeIf(String::isNotBlank) ?: "unknown")
                append(". Its stored input data was: ")
                append(normalizeArguments(call.toolArgs))
                append("\nIts stored output data was:\n")
                append(paired.toolResult.orEmpty())
                append('\n')
            }
        }
    }.trimEnd()
    val source = toolMessage ?: resultMessages.first()
    val stableIdSeed = buildString {
        append(toolMessage?.id.orEmpty())
        resultMessages.forEach { append(':').append(it.id) }
        append(':').append(reason)
    }
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(stableIdSeed.toByteArray())
        .take(8)
        .joinToString("") { "%02x".format(it) }
    return ChatMessage(
        id = "protocol_notice_$digest",
        parentId = source.parentId,
        text = details,
        participant = Participant.USER,
        status = MessageStatus.SUCCESS,
        timestamp = source.timestamp,
        runId = source.runId,
        runSequence = source.runSequence,
    )
}
