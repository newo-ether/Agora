package com.newoether.agora.viewmodel

import com.newoether.agora.api.util.isToolProtocolMessage
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.model.isContextCompact
import com.newoether.agora.speech.StreamingTtsChunker

/**
 * A row whose text the voice call may read: a real assistant answer, not a tool-protocol row
 * (`tool_` / `result_`), not an error row and not a compact summary.
 */
internal fun ChatMessage.isSpeakableAssistantRow(): Boolean =
    participant == Participant.MODEL && !isToolProtocolMessage() && !isContextCompact()

/**
 * Picks the assistant rows of the current voice turn, in conversation order, and feeds their text
 * into the streaming chunker.
 *
 * Only [isSpeakableAssistantRow] rows are candidates, so a task prompt, a loop prompt, a subagent
 * receipt, a tool result or an error row never starts, stops or restarts reading. Rows are ordered by
 * their position in [onUpdate]'s list and anchored on the newest answer that existed before the user
 * spoke, so a turn continues into the next answer row it produces without the user speaking again.
 *
 * All state is plain fields; the owner serializes calls (one lock around every entry point).
 */
internal class VoiceChatSpeechQueue(private val chunker: StreamingTtsChunker) {

    /** What one stream pass produced. An empty update means the pass changed nothing. */
    data class Update(
        val chunks: List<String> = emptyList(),
        val finishInput: Boolean = false,
        val firstTextSeen: Boolean = false,
        val cleanlyFinished: Boolean = false,
    )

    private var awaitingReply = false
    private var seenLoading = false
    private var anchorId: String? = null
    private var trackedId: String? = null
    private var flushed = false

    /** True while this turn still expects or is reading assistant text. */
    val isReading: Boolean get() = awaitingReply || trackedId != null

    /** Starts a turn; [lastAssistantId] is the newest answer row that existed before the user spoke. */
    fun beginTurn(lastAssistantId: String?) {
        awaitingReply = true
        seenLoading = false
        anchorId = lastAssistantId
        trackedId = null
        flushed = false
        chunker.reset()
    }

    /** Submission was rejected, so nothing will stream for this turn. */
    fun abandon() {
        awaitingReply = false
    }

    /** Barge-in cutoff: stops reading but keeps the audio track for whatever already queued. */
    fun stopReading() {
        awaitingReply = false
        trackedId = null
        flushed = true
        chunker.reset()
    }

    /** Session teardown. */
    fun clear() {
        awaitingReply = false
        seenLoading = false
        anchorId = null
        trackedId = null
        flushed = false
        chunker.reset()
    }

    /**
     * Reads every newly available assistant row of this turn and returns the chunks to speak.
     * [loading] is the generation flag: while it is set, a settled row does not close the turn,
     * because the run may still produce another answer row.
     */
    fun onUpdate(messages: List<ChatMessage>, loading: Boolean): Update {
        if (!isReading) return Update()
        val chunks = mutableListOf<String>()
        var finishInput = false
        var firstTextSeen = false
        var cleanlyFinished = false

        // The anchor only ever moves forward, so this loop consumes at most one row per iteration.
        while (true) {
            if (trackedId == null) {
                if (loading) seenLoading = true
                val next = nextCandidate(messages)
                if (next == null) {
                    if (seenLoading && !loading && awaitingReply) {
                        // Generation ended without a new answer row for this turn.
                        awaitingReply = false
                        finishInput = true
                    }
                    break
                }
                trackedId = next.id
                awaitingReply = false
                flushed = false
                chunker.reset()
            }

            val tracked = messages.firstOrNull { it.id == trackedId } ?: break
            if (tracked.status == MessageStatus.ERROR) {
                flushed = true
                anchorId = tracked.id
                trackedId = null
                awaitingReply = false
                finishInput = true
                break
            }

            val markdown = extractSpeakableMarkdown(tracked)
            if (markdown.isNotEmpty()) {
                firstTextSeen = true
                chunks += chunker.onMarkdownUpdate(markdown, speakableTailClosed(tracked))
            }

            val settled = tracked.status == MessageStatus.SUCCESS ||
                tracked.status == MessageStatus.STOPPED
            if (!settled || flushed) break

            flushed = true
            chunks += chunker.flush()
            anchorId = tracked.id
            trackedId = null

            if (tracked.status == MessageStatus.STOPPED) {
                awaitingReply = false
                finishInput = true
                break
            }
            if (nextCandidate(messages) != null) {
                // Another answer of the same turn is already here: keep reading it.
                continue
            }
            if (!loading) {
                awaitingReply = false
                finishInput = true
                cleanlyFinished = true
                break
            }
            // The run is still generating; a later row will resume reading.
            awaitingReply = true
            break
        }
        return Update(chunks, finishInput, firstTextSeen, cleanlyFinished)
    }

    /** First speakable row after [anchorId]; null when the anchor is gone and order is unknown. */
    private fun nextCandidate(messages: List<ChatMessage>): ChatMessage? {
        val anchor = anchorId
        val start = if (anchor == null) {
            0
        } else {
            val index = messages.indexOfFirst { it.id == anchor }
            if (index < 0) return null
            index + 1
        }
        return messages.asSequence().drop(start).firstOrNull(ChatMessage::isSpeakableAssistantRow)
    }
}
