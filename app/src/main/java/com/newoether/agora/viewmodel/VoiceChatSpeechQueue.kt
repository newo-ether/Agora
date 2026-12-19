package com.newoether.agora.viewmodel

import com.newoether.agora.api.util.isToolProtocolMessage
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.model.isContextCompact
import com.newoether.agora.speech.SpeechSources
import com.newoether.agora.speech.StreamingTtsChunker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A row whose text the voice call may read: the main model's own answer.
 *
 * Tool-protocol rows (`tool_` / `result_`), context summaries and rows carrying an automation
 * [com.newoether.agora.model.MessageSource] are excluded by those markers, never by looking at the
 * text. A subagent receipt, a task prompt or a tool result therefore stays silent even when it
 * carries a paragraph of prose.
 */
internal fun ChatMessage.isSpeakableAssistantRow(): Boolean =
    participant == Participant.MODEL &&
        !isToolProtocolMessage() &&
        !isContextCompact() &&
        source == null

/**
 * Reads assistant answers aloud without waiting for the user to speak first.
 *
 * The queue owns a read watermark: the last answer row reading reached and the number of characters
 * of it already handed to TTS. Every chunk that leaves this class advances the watermark, so text is
 * never spoken twice. Reading a row is a continuous stream of its own; the row that follows it in the
 * same run continues without a pause, while a stream that starts from rest (a background task, a
 * subagent-triggered answer, a scheduled run) waits for [onUpdate]'s idle flag. The owner decides
 * what idle means; this class only refuses to start on a busy line.
 *
 * All state is plain fields; the owner serializes calls (one lock around every entry point).
 */
internal class VoiceChatSpeechQueue(private val chunker: StreamingTtsChunker) {

    /** What one stream pass produced. An empty update means the pass changed nothing. */
    data class Update(
        val chunks: List<String> = emptyList(),
        /** No more text is coming for the open stream: the pipeline should be closed. */
        val finishInput: Boolean = false,
        val firstTextSeen: Boolean = false,
        val cleanlyFinished: Boolean = false,
    )

    /** Last assistant row reading reached, and how many characters of it were spoken. */
    var watermarkId: String? = null
        private set
    var watermarkChars: Int = 0
        private set

    private val sources = SpeechSources()

    /** Row being read right now; null between rows and after a row was finished or dropped. */
    private var trackedId: String? = null

    /** Reading reached [anchorId] and closed it; the next candidate is the row after it. */
    private var anchorId: String? = null

    /** True while a reading stream is open, so later rows of the same run skip the idle gate. */
    private var streaming = false
    private var flushed = false

    /** True while this queue still expects or is reading assistant text. */
    val isReading: Boolean get() = streaming || trackedId != null

    /**
     * Anchors the watermark at the conversation's newest answer so a call never reads history back.
     * An answer that is still streaming when the call connects stays in front of the watermark and
     * is read from its first word once the line goes quiet.
     */
    fun beginSession(messages: List<ChatMessage>) {
        clear()
        val newestIndex = messages.indexOfLast { it.isSpeakableAssistantRow() }
        if (newestIndex < 0) return
        anchorId = if (messages[newestIndex].isSettledAnswerRow()) {
            messages[newestIndex].id
        } else {
            messages.subList(0, newestIndex).lastOrNull { it.isSpeakableAssistantRow() }?.id
        }
        watermarkId = anchorId
    }

    /**
     * A user turn starts: [lastAssistantId] is the newest answer that existed before the user spoke,
     * so whatever it still has to say stays unspoken.
     */
    fun beginTurn(lastAssistantId: String?) {
        drop()
        anchorId = lastAssistantId
        watermarkId = anchorId
        watermarkChars = 0
        flushed = false
    }

    /** Submission was rejected, so nothing will stream for this turn. */
    fun abandon() {
        streaming = false
    }

    /** Barge-in cutoff: the rest of the row in flight is dropped and nothing resumes by itself. */
    fun stopReading() {
        anchorId = trackedId ?: anchorId
        watermarkId = anchorId
        drop()
        flushed = true
    }

    /** Session teardown. */
    fun clear() {
        anchorId = null
        watermarkId = null
        watermarkChars = 0
        drop()
        flushed = false
    }

    /**
     * Reads every assistant row the watermark has not covered and returns the chunks to speak.
     * [loading] marks a run that is still generating, so a settled row hands over to the next answer
     * of the same run instead of closing the stream. [idle] gates only the start of a stream: an
     * open stream keeps flowing while its own audio plays, which is exactly what streaming TTS needs.
     */
    fun onUpdate(messages: List<ChatMessage>, loading: Boolean, idle: Boolean): Update {
        val chunks = mutableListOf<String>()
        var finishInput = false
        var firstTextSeen = false
        var cleanlyFinished = false

        while (true) {
            if (trackedId == null) {
                if (!streaming && !idle) break
                val next = nextCandidate(messages)
                if (next == null) {
                    if (streaming && !loading) {
                        // The run ended with every row read: this is a clean end of the stream.
                        streaming = false
                        finishInput = true
                        cleanlyFinished = true
                    }
                    break
                }
                trackedId = next.id
                watermarkId = next.id
                watermarkChars = 0
                flushed = false
                sources.reset()
                chunker.reset()
                streaming = true
            }

            val tracked = messages.firstOrNull { it.id == trackedId } ?: break
            if (tracked.status == MessageStatus.ERROR) {
                flushed = true
                anchorId = tracked.id
                trackedId = null
                streaming = false
                finishInput = true
                break
            }

            val settled = tracked.isSettledAnswerRow()
            val markdown = extractSpeakableMarkdown(tracked, settled, sources)
            if (markdown.isNotEmpty()) firstTextSeen = true
            // An answer can shrink to just a silent citation. Replace any partial
            // Markdown in the chunker before flush() can read its stale label.
            chunks += chunker.onMarkdownUpdate(markdown, speakableTailClosed(tracked))
            watermarkChars = chunker.consumedLength

            if (!settled || flushed) break

            flushed = true
            chunks += chunker.flush()
            watermarkChars = chunker.consumedLength
            anchorId = tracked.id
            trackedId = null

            if (tracked.status == MessageStatus.STOPPED) {
                streaming = false
                finishInput = true
                break
            }
            if (nextCandidate(messages) != null) {
                // Another answer of the same run is already here: keep reading it.
                continue
            }
            if (!loading) {
                streaming = false
                finishInput = true
                cleanlyFinished = true
                break
            }
            // The run is still generating; a later row will resume reading without a gate.
            break
        }
        return Update(chunks, finishInput, firstTextSeen, cleanlyFinished)
    }

    /** Drops the open row without moving the anchor: its remaining text is never read. */
    private fun drop() {
        sources.reset()
        trackedId = null
        streaming = false
        chunker.reset()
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

    private fun ChatMessage.isSettledAnswerRow(): Boolean =
        status == MessageStatus.SUCCESS || status == MessageStatus.STOPPED || status == MessageStatus.ERROR
}

/**
 * Holds new speech back until the line has been quiet for [quietMs].
 *
 * [markActive] is called by anything that makes noise (the user's speech, reply audio, a filler line)
 * and shuts the gate at once; [settle] restarts the countdown that opens it again. Opening also
 * re-checks [quiet], so a long utterance that outlives the countdown never lets the gate open on its
 * own, and the latch stays set for the next [quiet] evaluation instead of polling.
 */
internal class AssistantSpeechGate(
    private val scope: CoroutineScope,
    private val quietMs: Long = SILENCE_MS,
    private val quiet: () -> Boolean,
    private val onQuiet: () -> Unit,
) {
    @Volatile private var settled = false
    private var armed: Job? = null

    /** True only when the countdown elapsed and nothing else is talking right now. */
    val isOpen: Boolean get() = settled && quiet()

    /** Something is talking (or the session is not ready): close now, cancel the countdown. */
    fun markActive() {
        settled = false
        armed?.cancel()
        armed = null
    }

    /** The line just went quiet; one cancellable timer measures the silence window. */
    fun settle() {
        markActive()
        armed = scope.launch {
            delay(quietMs)
            armed = null
            settled = true
            if (quiet()) onQuiet()
        }
    }

    fun clear() = markActive()

    companion object {
        const val SILENCE_MS = 300L
    }
}
