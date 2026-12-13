package com.newoether.agora.speech

import com.newoether.agora.util.DebugLog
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
 * substantive in the final transcript. A short opening such as "stop" can still become a
 * longer request. Never interrupt permanently on partial recognizer output.
 */
internal class BargeInCoordinator(
    private val scope: CoroutineScope,
    private val suspendPlayback: () -> Unit,
    private val resumePlayback: () -> Unit,
    private val commitStop: () -> Unit,
    private val holdOffBargeIn: (Long) -> Unit,
) {
    @Volatile
    var state: BargeInState = BargeInState.Idle
        private set

    private val lock = Any()
    private var watchdogJob: Job? = null
    /** Repeated onsets prolong the same reversible hold without pausing twice. */
    fun beginHold() {
        val pause = synchronized(lock) {
            val first = state != BargeInState.Holding
            state = BargeInState.Holding
            armWatchdog(HOLD_TIMEOUT_MS)
            first
        }
        if (pause) suspendPlayback()
    }

    fun sustainedSpeech() = synchronized(lock) {
        if (state == BargeInState.Holding) armWatchdog(StreamingVadStateMachine.MAX_UTTERANCE_MS)
    }

    fun awaitingTranscript() = synchronized(lock) {
        if (state == BargeInState.Holding) armWatchdog(HOLD_TIMEOUT_MS)
    }

    private fun armWatchdog(durationMs: Long) {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            delay(durationMs)
            finish(commit = false, reason = "hold timeout", source = coroutineContext[Job])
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
            state = BargeInState.Idle
            holding
        }
        // A hold dropped without a verdict must never leave the reply silent for good.
        if (wasHolding) resumePlayback()
    }

    private fun finish(commit: Boolean, reason: String, source: Job? = null): Boolean {
        synchronized(lock) {
            // A cancelled watchdog may still return after the next hold has begun.
            if (source != null && !source.isActive) return false
            if (state == BargeInState.Committed) return false
            if (!commit && state != BargeInState.Holding) return false
            state = if (commit) BargeInState.Committed else BargeInState.Idle
            watchdogJob?.cancel()
            watchdogJob = null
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
        /** Longest a pending transcript may keep the assistant silent. */
        const val HOLD_TIMEOUT_MS = 4_000L

        /** Playback restored by a hold ignore echoed onsets for this long, so holds cannot oscillate. */
        const val RESUME_HOLD_OFF_MS = 800L
    }
}
