package com.newoether.agora.speech

import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where the current barge-in attempt stands. Only [Committed] ever silences a reply. */
internal enum class BargeInState {
    /** Nobody is interrupting; the assistant plays at full volume. */
    Idle,

    /** Playback is suspended in place and reply text is queued, waiting for a verdict. */
    Holding,

    /** The interruption was accepted: playback stopped and the cut note was recorded. */
    Committed,
}

/**
 * Owns the reversible half of barge-in. Speech over the assistant's voice only *holds* playback:
 * the track pauses on its current sample and the text that keeps arriving queues up instead of
 * being synthesized. A hold becomes a commit (stop + cut note) only when the user's speech proves
 * substantive, either through the short probe transcription or the full utterance. Every other
 * exit resumes playback, and a hold that nobody resolves resumes after [HOLD_TIMEOUT_MS], so
 * generation can never keep running while the audio stays stopped for good.
 */
internal class BargeInCoordinator(
    private val scope: CoroutineScope,
    private val suspendPlayback: () -> Unit,
    private val resumePlayback: () -> Unit,
    private val commitStop: () -> Unit,
    private val holdOffBargeIn: (Long) -> Unit,
    private val probeTranscript: suspend () -> String,
) {
    @Volatile
    var state: BargeInState = BargeInState.Idle
        private set

    private val lock = Any()
    private var watchdogJob: Job? = null
    private var probeJob: Job? = null

    /** Enters a hold: playback pauses in place and the resume watchdog is armed. */
    fun beginHold() {
        synchronized(lock) {
            if (state == BargeInState.Holding) return
            state = BargeInState.Holding
            probeJob?.cancel()
            probeJob = null
            watchdogJob?.cancel()
            watchdogJob = scope.launch {
                delay(HOLD_TIMEOUT_MS)
                finish(commit = false, reason = "hold timeout", source = coroutineContext[Job])
            }
        }
        suspendPlayback()
    }

    /** Fires the one-shot probe transcription over the opening of the interruption. */
    fun startProbe() {
        synchronized(lock) {
            if (state != BargeInState.Holding || probeJob != null) return
            probeJob = scope.launch {
                val transcript = try {
                    probeTranscript()
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    null
                }
                finish(
                    source = coroutineContext[Job],
                    commit = transcript != null && VoiceBargeInClassifier.hasSubstantiveSpeech(transcript),
                    reason = if (transcript == null) "probe failed" else "probe",
                )
            }
        }
    }

    /** The full utterance is being classified; its verdict outranks any in-flight probe. */
    fun cancelProbe() {
        synchronized(lock) {
            probeJob?.cancel()
            probeJob = null
        }
    }

    /** Restores playback and ignores the assistant's own echoed onset while it ramps back up. */
    fun resumeFromHold(reason: String): Boolean = finish(commit = false, reason = reason)

    /** Commits the interruption: playback stops for good and the cut note is recorded. */
    fun commitHold(reason: String): Boolean = finish(commit = true, reason = reason)

    /** Drops hold bookkeeping; used when the voice session ends or a new turn starts. */
    fun reset() {
        val wasHolding = synchronized(lock) {
            val holding = state == BargeInState.Holding
            watchdogJob?.cancel()
            watchdogJob = null
            probeJob?.cancel()
            probeJob = null
            state = BargeInState.Idle
            holding
        }
        // A hold dropped without a verdict must never leave the reply silent for good.
        if (wasHolding) resumePlayback()
    }

    /**
     * Single exit for both outcomes. Cancelling [probeJob] here can cancel the probe coroutine
     * itself; nothing below suspends, so its own commit or resume still completes.
     */
    private fun finish(commit: Boolean, reason: String, source: Job? = null): Boolean {
        synchronized(lock) {
            // A cancelled recognizer may still return after the next hold has begun.
            if (source != null && !source.isActive) return false
            if (state == BargeInState.Committed) return false
            if (!commit && state != BargeInState.Holding) return false
            state = if (commit) BargeInState.Committed else BargeInState.Idle
            watchdogJob?.cancel()
            watchdogJob = null
            probeJob?.cancel()
            probeJob = null
        }
        if (commit) {
            DebugLog.voiceStage("barge-in commit reason=$reason")
            commitStop()
        } else {
            DebugLog.voiceStage("barge-in resume reason=$reason")
            resumePlayback()
            holdOffBargeIn(RESUME_HOLD_OFF_MS)
        }
        return true
    }

    companion object {
        /** Longest an unresolved hold may keep the assistant silent. */
        const val HOLD_TIMEOUT_MS = 4_000L

        /** Playback restored by a hold ignore echoed onsets for this long, so holds cannot oscillate. */
        const val RESUME_HOLD_OFF_MS = 800L

        /** Probe window: 500 ms of speech plus the 320 ms pre-roll the VAD buffer already carries. */
        const val PROBE_WINDOW_MS = 800L
    }
}
