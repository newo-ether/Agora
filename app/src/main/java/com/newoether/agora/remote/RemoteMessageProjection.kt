package com.newoether.agora.remote

import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.Participant
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.MessageSource
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

internal fun RemoteSession.displayTitle(untitled: String): String = agentName?.takeIf { parentId != null && it.isNotBlank() } ?: title.takeUnless { it.isBlank() || it == id } ?: untitled

/** Windows extended paths are retained for native operations, but not shown as device syntax. */
internal fun RemoteSession.displayDirectory(): String = when {
    cwd.startsWith("\\\\?\\UNC\\", ignoreCase = true) -> "\\\\" + cwd.substring(8)
    cwd.startsWith("\\\\?\\") && cwd.length >= 7 && cwd[4].isLetter() && cwd[5] == ':' && cwd[6] == '\\' -> cwd.substring(4)
    else -> cwd
}

internal fun String?.toTerminalStatus(error: Boolean = false): MessageStatus? = when {
    this == "stopped" -> MessageStatus.STOPPED
    this == "failed" || error -> MessageStatus.ERROR
    else -> null
}

/** Native records stay in the Remote cache; only presentation groups adjacent assistant records. */
internal fun projectRemoteMessages(
    messages: List<RemoteMessage>,
    runtime: RemoteRuntime? = null,
    adapterId: String? = null,
    formatRetry: (RemoteRetry) -> String? = { null },
): List<ChatMessage> = buildList {
    val source = RemoteSource.forPresentation(adapterId)
    var index = 0
    while (index < messages.size) {
        val first = messages[index++]
        require(first.role == "user" || first.role == "assistant")
        val answerText = StringBuilder()
        val inlineImages = mutableMapOf<String, com.newoether.agora.model.MarkdownImage>()
        var previousAnswerId: String? = null
        val userImages = mutableListOf<String>()
        var userText = first.displayText()
        var outgoing = first.clientId != null
        if (first.role == "user") {
            inlineImages.putAll(first.inlineImages)
            val nativeId = first.nativeId ?: first.id
            while (messages.getOrNull(index)?.let {
                it.role == "user" && (it.nativeId ?: it.id) == nativeId
            } == true) {
                val next = messages[index++]
                outgoing = outgoing || next.clientId != null
                userText += next.displayText()
            }
        }
        var nativeLabel = first.modelName
        var reported: RemoteTokenUsage? = null
        val segments = if (first.role == "assistant") buildList<MessageSegment> {
            var current = first
            val hasFinal = messages.asSequence().drop(index - 1)
                .takeWhile { it.role == "assistant" && it.turnId == first.turnId }.any { it.phase == "final_answer" }
            var previousNativeId: String? = null
            while (true) {
                // Use the native owner's terminal report. Repeated wire fragments
                // describe the same message and must not be summed.
                current.tokenUsage?.let { reported = it }
                current.modelName?.let { nativeLabel = it }
                if (current.activity?.type != "tool") current.imageLinks.forEach { link ->
                    inlineImages[link] = current.inlineImages[link] ?: com.newoether.agora.model.MarkdownImage()
                }
                val activity = current.activity
                val segment = if (current.error) MessageSegment(type = "error", content = current.displayText(), errorCode = current.errorCode) else when (activity?.type) {
                    null -> MessageSegment(type = if (hasFinal && current.phase == "commentary") "thought" else "answer", content = current.displayText(),
                        streamingTextDeltas = current.streamingTextDeltas)
                    "thought" -> MessageSegment(type = "thought", content = current.displayText(), durationMs = activity.durationMs)
                    "tool" -> MessageSegment(
                        type = "tool", toolName = activity.toolName,
                        remoteToolSource = if (source == RemoteSource.AGORA) source.id else "filo",
                        toolCallId = current.id, durationMs = activity.durationMs, toolImages = activity.images,
                    ).withRemoteToolContent(activity)
                    else -> error("Unsupported Remote activity")
                }
                val nativeId = current.nativeId ?: current.id
                if (segment.type == "answer" && (segment.content.isNotBlank() || current.textContinues)) {
                    if (answerText.isNotEmpty() && previousAnswerId != nativeId) answerText.append("\n\n")
                    answerText.append(segment.content)
                    previousAnswerId = nativeId
                }
                if (segment.type == "tool" || segment.content.isNotBlank() || current.textContinues) {
                    val previous = lastOrNull()
                    if (segment.type != "tool" && previous?.type == segment.type && previousNativeId == nativeId) {
                        set(lastIndex, previous.copy(content = previous.content + segment.content,
                            streamingTextDeltas = previous.streamingTextDeltas + segment.streamingTextDeltas))
                    } else {
                        // Different native text records remain separate paragraphs.
                        val row = segment.copy(remoteSegmentId = if (current.displayResult) "result:${current.id}" else "node:${current.id}")
                        add(if (segment.type != "tool" && previous?.type == segment.type) {
                            row.copy(content = "\n\n" + segment.content)
                        } else row)
                    }
                    previousNativeId = nativeId
                }
                val next = messages.getOrNull(index)
                if (next?.role != "assistant" || next.turnId != first.turnId) break
                current = next
                index++
            }
        } else null
        val last = messages[index - 1].takeIf { first.role == "assistant" }
        val terminal = last?.generationStatus.toTerminalStatus(segments?.any { it.type == "error" } == true || last?.error == true)
        val retry = last?.retry?.takeIf { terminal == null && it.attempt > 0 && (it.maximum == -1 || it.maximum > 0) }
        if (segments != null && segments.isEmpty() && terminal == null && retry == null &&
            !runtime.waitingForRemoteAnswer(first.turnId, lastOrNull())) continue
        val usage = reported?.toUsage()
        val reply = if (first.role == "user" && source?.usesCodexMessages == true) codexQuestionReply(userText) else null
        add(ChatMessage(
            id = first.groupId ?: first.nativeId ?: first.id, parentId = lastOrNull()?.id,
            attachmentMeta = first.attachmentNames.takeIf { first.role == "user" && it.isNotEmpty() }?.let { names ->
                com.newoether.agora.model.AttachmentMeta(names.mapIndexed { slot, name ->
                    val link = first.imageLinks.firstOrNull { it.startsWith("attachment:$slot:") }
                    val image = first.inlineImages[link]?.attachment
                    if (image == null) {
                        com.newoether.agora.model.AttachmentItem(type = "file", fileName = name)
                    } else {
                        userImages.add(image.path)
                        com.newoether.agora.model.AttachmentItem(
                            type = "image", fileName = name, imageIndex = userImages.lastIndex,
                        )
                    }
                })
            },
            images = userImages,
            source = reply,
            text = when {
                segments != null -> answerText.toString()
                reply != null -> reply.askUserReadableText()
                source == RemoteSource.CODEX_DESKTOP && !outgoing -> codexDesktopUserText(userText)
                else -> userText
            },
            participant = if (first.role == "user") Participant.USER else Participant.MODEL,
            timestamp = first.timestamp ?: 0L, modelName = nativeLabel, modelNameIsLabel = true, runId = first.turnId,
            tokenUsage = usage, tokenCount = usage?.totalTokenCount ?: 0,
            segments = segments, markdownImages = inlineImages,
            status = terminal ?: MessageStatus.SUCCESS,
            retryText = retry?.let(formatRetry),
        ))
    }
    if (runtime != null && !runtime.compacting && (runtime.hasVisibleGeneration(messages) ||
            lastOrNull()?.participant == Participant.MODEL &&
                runtime.waitingForRemoteAnswer(last().runId.orEmpty(), getOrNull(lastIndex - 1)))) {
        val tail = lastOrNull() ?: return@buildList
        val progress = tail.remoteProgress(runtime, tail.segments?.lastOrNull()?.type) ?: return@buildList
        if (tail.participant == Participant.USER) add(progress) else set(lastIndex, progress)
    }
}

internal fun RemoteMessage.displayText(): String = if (textContinues) text else text.trimEnd('\r', '\n')

// The desktop rich-text composer can encode an indented continuation as a literal space
// reference. Decode this one layout artifact on assembled prose only. No HTML parsing.
private const val ENCODED_SPACE = "&#x20;"
private val continuationIndent = Regex("\\n(?:$ENCODED_SPACE)++(?=[\\p{L}\\p{N}])")

private val codeFence = Regex("(?m)^ {0,3}(`{3,}|~{3,})([^\\r\\n]*)")

private fun codexDesktopUserText(raw: String): String {
    if ("\n$ENCODED_SPACE" !in raw || raw.contains("<pre", true) || raw.contains("<code", true)) return raw
    if ('`' !in raw && "~~~" !in raw) return decodeContinuationIndent(raw)
    // Restrict changes to prose outside complete line fences. Inline examples and
    // ambiguous or unfinished fences remain literal, including while text streams in.
    val result = StringBuilder()
    var marker: String? = null
    var start = 0
    for (match in codeFence.findAll(raw)) {
        val run = match.groupValues[1]
        val suffix = match.groupValues[2]
        val open = marker
        if (open == null) {
            if (run.first() == '`' && '`' in suffix) return raw
            result.append(decodeContinuationIndent(raw.substring(start, match.range.first)))
            start = match.range.first
            marker = run
        } else if (run.startsWith(open) && suffix.isBlank()) {
            val end = match.range.last + 1
            result.append(raw, start, end)
            start = end
            marker = null
        }
    }
    if (marker != null || start == 0) return raw
    return result.append(decodeContinuationIndent(raw.substring(start))).toString()
}

private fun decodeContinuationIndent(prose: String): String {
    if ('`' in prose || "~~~" in prose) return prose
    return continuationIndent.replace(prose) { match ->
        "\n" + " ".repeat((match.value.length - 1) / ENCODED_SPACE.length)
    }
}

/** Only unwrap a complete native reply. Pasted examples and malformed payloads stay readable verbatim. */
private fun codexQuestionReply(raw: String): MessageSource? {
    val start = "<send_user_message_question_reply>"
    val end = "</send_user_message_question_reply>"
    val text = raw.trim()
    if (!text.startsWith(start) || !text.endsWith(end) || text.length > 256 * 1024) return null
    fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    return try {
        val entries = Json.parseToJsonElement(text.removePrefix(start).removeSuffix(end)) as? JsonArray ?: return null
        if (entries.isEmpty()) return null
        MessageSource.askUser(entries.map { element ->
            val entry = element as? JsonObject ?: return null
            val id = Json.parseToJsonElement(entry.string("questionItemId") ?: return null) as? JsonArray ?: return null
            if (id.size != 3 || id[0] != JsonPrimitive("request_user_input_async") ||
                (id[1] as? JsonPrimitive)?.takeIf { it.isString }?.content.isNullOrBlank() ||
                (id[2] as? JsonPrimitive)?.intOrNull?.let { it >= 0 } != true) return null
            val question = entry.string("question")?.takeIf(String::isNotBlank) ?: return null
            val answer = if (entry["answer"] == JsonNull) null else entry.string("answer") ?: return null
            MessageSource.AskUserItem(question, answer?.takeIf(String::isNotBlank))
        })
    } catch (_: SerializationException) {
        null
    }
}

// Regenerate keeps the previous user row. The new, empty native assistant is
// the first evidence for the new turn and keeps its ID through the first token.
internal fun RemoteRuntime?.waitingForRemoteAnswer(turn: String, prior: ChatMessage?) =
    this?.isRunning == true && !compacting && question == null &&
        turn.isNotBlank() && activeTurnId == turn && prior?.participant == Participant.USER

internal fun ChatMessage.pendingRemoteReply(turn: String?, model: String?) = ChatMessage(
    id = "remote-active-" + (turn ?: "input-$id"), parentId = id, text = "", participant = Participant.MODEL,
    timestamp = timestamp, modelName = model, runId = turn,
    status = MessageStatus.SENDING, displayPageId = displayPageId,
)

// Body and topology have different evidence for admitting a live turn. Once admitted,
// both project the same tail without reviving a failure or inventing a user bubble.
internal fun ChatMessage.remoteProgress(runtime: RemoteRuntime, activity: String?): ChatMessage? {
    val turn = runtime.activeTurnId?.takeIf { it.isNotBlank() } ?: return null
    if (!runtime.isRunning || status == MessageStatus.ERROR || status == MessageStatus.STOPPED) return null
    if (participant == Participant.USER) {
        // Claude Mod publishes the input UUID separately from the engine turn.
        // The acknowledgement admits presentation only. Never retag the native user.
        if (runId != turn && !(runId.isNullOrBlank() && runtime.activeTurnHasUserMessage)) return null
        return pendingRemoteReply(turn, runtime.model)
    }
    if (participant != Participant.MODEL || runId != turn) return null
    val progress = when (activity) {
        "thought" -> MessageStatus.THINKING
        "tool" -> MessageStatus.TOOL_CALLING
        else -> MessageStatus.SENDING
    }
    return copy(status = progress, modelName = modelName ?: runtime.model)
}

internal fun RemoteRuntime?.hasVisibleGeneration(messages: List<RemoteMessage>): Boolean =
    this?.isRunning == true && activeTurnId != null && (activeTurnHasUserMessage ||
        messages.any { it.role == "user" && it.turnId == activeTurnId })
