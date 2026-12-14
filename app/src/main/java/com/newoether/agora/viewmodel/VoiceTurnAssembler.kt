package com.newoether.agora.viewmodel

import com.newoether.agora.speech.VoiceBargeInClassifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal data class VoiceClip(val pcm: ByteArray, val samples: FloatArray, val speechMs: Long)

/**
 * Main-thread owner of the interval between acoustic endpointing and a conversational turn.
 * A continuation while recognition is pending joins the same turn. Never publish half a
 * sentence on a failed segment or race two requests against the same local recognizer.
 */
internal class VoiceTurnAssembler(
    private val scope: CoroutineScope,
    private val recognize: suspend (VoiceClip) -> String,
    private val complete: suspend (String, Long, Boolean, Throwable?) -> Unit,
) {
    private val pending = ArrayDeque<VoiceClip>()
    private val parts = mutableListOf<String>()
    private var duringAi = false
    private var duration = 0L
    private var failure: Throwable? = null
    private var capturing = false
    private var worker: Job? = null

    fun begin(aiBusy: Boolean): Boolean {
        capturing = true
        duringAi = duringAi || aiBusy
        return duringAi
    }

    fun end(clip: VoiceClip) {
        if (!capturing) return
        capturing = false
        // Bound queued PCM and its float mirror even if the network stalls. Keep one
        // entry to drive the failure callback after an in-flight submission returns.
        if (pending.size >= 8 || pending.sumOf { it.pcm.size } + clip.pcm.size > 4_000_000) {
            failure = IllegalStateException("Voice recognition queue full")
            pending.clear()
        }
        pending += clip
        if (worker != null) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                while (pending.isNotEmpty()) {
                    val next = pending.removeFirst()
                    if (failure == null && next.speechMs >= 160L) {
                        try {
                            val part = withTimeoutOrNull(60_000L) { recognize(next) }
                                ?: error("Voice recognition timed out")
                            currentCoroutineContext().ensureActive()
                            if (VoiceBargeInClassifier.isSpeech(part)) {
                                duration += next.speechMs
                                parts += part.trim()
                            }
                        } catch (e: Exception) {
                            currentCoroutineContext().ensureActive()
                            failure = e
                        }
                    }
                    if (!capturing && pending.isEmpty()) {
                        val text = parts.joinToString("\n")
                        val ms = duration
                        val interrupted = duringAi
                        val error = failure
                        clearTurn()
                        complete(if (error == null) text else "", ms, interrupted, error)
                    }
                }
            } finally {
                if (worker === currentCoroutineContext()[Job]) worker = null
            }
        }
        worker = job
        job.start()
    }

    fun reset() {
        worker?.cancel()
        worker = null
        pending.clear()
        capturing = false
        clearTurn()
    }

    private fun clearTurn() {
        failure = null
        duration = 0
        duringAi = false
        parts.clear()
    }
}
