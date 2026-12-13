package com.newoether.agora.speech

import java.io.ByteArrayOutputStream

/** Discrete events emitted by [StreamingVadStateMachine] on each 32 ms audio frame. */
internal sealed interface VadStepEvent {
    data object SpeechStarted : VadStepEvent
    data object HardBargeIn : VadStepEvent
    data class EvaluateSmartTurn(val generation: Int, val samples: FloatArray) : VadStepEvent
    data class UtteranceReady(
        val pcm16Le: ByteArray,
        val floatSamples: FloatArray,
        val speechDurationMs: Long,
    ) : VadStepEvent
}

/**
 * Pure frame-driven streaming VAD state machine with a pre-roll ring buffer (768 ms while idle,
 * 1.5 s while the assistant speaks), a decaying hard barge-in score (500 ms of net speech over
 * playback), and asynchronous Smart Turn v3.2 endpointing.
 *
 * The playback window is long because a barge-in onset has to clear the stricter playback
 * threshold for several consecutive frames, so confirmation lands well after the user's first
 * word. Keeping only 320 ms there threw that opening away; the longer window reaches back to it.
 */
internal class StreamingVadStateMachine(
    private val frameSamples: Int = VAD_WINDOW_SAMPLES,
    private val frameDurationMs: Long = FRAME_DURATION_MS,
    private val preRollFrames: Int = PRE_ROLL_FRAMES,
    private val playbackPreRollFrames: Int = PLAYBACK_PRE_ROLL_FRAMES,
    private val speechStartFrames: Int = SPEECH_START_MIN_FRAMES,
    private val smartTurnSilenceMs: Long = SMART_TURN_SILENCE_MS,
    private val fallbackSilenceMs: Long = FALLBACK_SILENCE_MS,
    private val hardBargeInMs: Long = VoiceBargeInClassifier.HARD_BARGE_IN_MS,
    private val maxUtteranceMs: Long = MAX_UTTERANCE_MS,
    private val playbackSpeechStartFrames: Int = PLAYBACK_SPEECH_START_FRAMES,
    private val playbackHardBargeInMs: Long = VoiceBargeInClassifier.PLAYBACK_HARD_BARGE_IN_MS,
) {
    private val preRollCapacity = maxOf(preRollFrames, playbackPreRollFrames)
    private val preRoll = ArrayDeque<ShortArray>(preRollCapacity + 1)
    /** Consecutive frames that cleared the idle VAD threshold, used to place the playback onset. */
    private var softRunFrames = 0
    private val utterancePcm = ByteArrayOutputStream(SpeechAudioFormat.BYTES_PER_SECOND * 6)
    // Unboxed samples: a boxed List<Float> costs ~16 bytes per sample, so two minutes of speech
    // would pin ~30 MB. A hand-grown FloatArray holds the same utterance in under 8 MB.
    private var utteranceSamples = FloatArray(INITIAL_SAMPLE_CAPACITY)
    private var utteranceSampleCount = 0

    private var inSpeech = false
    private var onsetCounter = 0
    private var speechMs = 0L
    private var cutoffScoreMs = 0L
    private var silenceMs = 0L
    private var utteranceTotalMs = 0L
    private var hardBargeInFired = false
    private var smartTurnRequestedForPause = false
    private var startedDuringPlayback = false
    private var generation = 0
    private var endAfterSilenceMs = fallbackSilenceMs
    private var softTailFrames = 0
    private var reliableVoiceMs = 0L

    val isSpeaking: Boolean get() = inSpeech

    fun reset() {
        preRoll.clear()
        clearUtterance()
    }

    /** Only confirmed voice resets silence. Soft evidence protects pre-roll and rising syllables. */
    fun onFrame(
        frame: ShortArray,
        isSpeechFrame: Boolean,
        duringPlayback: Boolean = false,
        softSpeechFrame: Boolean = isSpeechFrame,
        speechProbability: Float? = null,
    ): List<VadStepEvent> {
        val events = mutableListOf<VadStepEvent>()
        // Smart Turn can be very confident in a noise-obscured mid-word gap. Require some
        // clear voice in the last voiced frames before letting it shorten the silence wait.
        if (isSpeechFrame) {
            reliableVoiceMs = if (speechProbability == null || speechProbability >= 0.70f) {
                (reliableVoiceMs + frameDurationMs).coerceAtMost(640L)
            } else {
                (reliableVoiceMs - frameDurationMs / 2).coerceAtLeast(0L)
            }
        } else if (!inSpeech) {
            reliableVoiceMs = 0L
        }
        // Net speech energy with per-frame decay: isolated bursts are worth a fraction of the frames
        // they lasted, so only a sustained interruption can reach the cutoff.
        cutoffScoreMs = if (isSpeechFrame) cutoffScoreMs + frameDurationMs else cutoffScoreMs / 2L
        if (!inSpeech) {
            if (preRoll.size >= preRollCapacity) preRoll.removeFirst()
            preRoll.addLast(frame.copyOf())
            softRunFrames = if (softSpeechFrame) softRunFrames + 1 else 0
            if (isSpeechFrame) {
                onsetCounter++
                if (onsetCounter >= if (duringPlayback) playbackSpeechStartFrames else speechStartFrames) {
                    inSpeech = true
                    startedDuringPlayback = duringPlayback
                    generation++
                    speechMs = onsetCounter * frameDurationMs
                    cutoffScoreMs = speechMs
                    silenceMs = 0L
                    hardBargeInFired = false
                    smartTurnRequestedForPause = false
                    // Flush pre-roll into the utterance so the opening syllable is never clipped.
                    // Over playback the window is the long one, trimmed to where the idle
                    // threshold first heard the user instead of the later confirmed onset.
                    flushPreRoll(
                        windowFrames = if (duringPlayback) playbackPreRollFrames else preRollFrames,
                        trimToSoftOnset = duringPlayback,
                    )
                    utteranceTotalMs = utteranceSampleCount * 1000L / SpeechAudioFormat.SAMPLE_RATE
                    events += VadStepEvent.SpeechStarted
                }
            } else {
                onsetCounter = 0
            }
            return events
        }

        appendFrame(frame)
        utteranceTotalMs += frameDurationMs

        if (isSpeechFrame) {
            endAfterSilenceMs = fallbackSilenceMs
            softTailFrames = 0
            speechMs += frameDurationMs
            silenceMs = 0L
            if (smartTurnRequestedForPause) {
                // User resumed speaking after a pause: invalidate any in-flight Smart Turn call.
                smartTurnRequestedForPause = false
                generation++
            }
            val cutoffMs = if (startedDuringPlayback) playbackHardBargeInMs else hardBargeInMs
            if (!hardBargeInFired && cutoffScoreMs >= cutoffMs) {
                hardBargeInFired = true
                events += VadStepEvent.HardBargeIn
            }
        } else {
            silenceMs += frameDurationMs
            softTailFrames = if (softSpeechFrame) softTailFrames + 1 else 0
            val smartTurnAllowed = !startedDuringPlayback || hardBargeInFired ||
                speechMs >= VoiceBargeInClassifier.MIN_VALID_SPEECH_MS
            if (smartTurnAllowed && !smartTurnRequestedForPause && silenceMs >= smartTurnSilenceMs &&
                (speechProbability == null || reliableVoiceMs >= 96L)
            ) {
                smartTurnRequestedForPause = true
                events += VadStepEvent.EvaluateSmartTurn(
                    generation = generation,
                    samples = utteranceSamples.copyOfRange(
                        (utteranceSampleCount - WhisperFeatureExtractor.MAX_SAMPLES).coerceAtLeast(0),
                        utteranceSampleCount,
                    ),
                )
            }
        }

        // Allow up to three frames for an onset to confirm without moving the deadline forever.
        val rising = softTailFrames in 1..3 && silenceMs < endAfterSilenceMs + 3 * frameDurationMs
        if ((silenceMs >= endAfterSilenceMs && !rising) ||
            utteranceTotalMs + frameDurationMs > maxUtteranceMs
        ) {
            events += finalizeUtterance()
        }
        return events
    }

    /** A prediction can shorten this pause only. The next captured frame owns the actual cut. */
    fun onSmartTurnResult(evalGeneration: Int, result: SmartTurnResult) {
        if (!inSpeech || !smartTurnRequestedForPause || evalGeneration != generation) return
        if (result.fallback || !result.completed || result.probability !in 0f..1f) return
        val grace = when {
            result.probability >= 0.85f -> 96L
            result.probability >= 0.65f -> 224L
            else -> 416L
        }
        endAfterSilenceMs = minOf(fallbackSilenceMs, smartTurnSilenceMs + grace)
    }

    /**
     * Moves the retained pre-roll into the utterance, keeping at most [windowFrames] of it.
     * With [trimToSoftOnset] the window also stops at the first frame of the contiguous run that
     * already cleared the idle threshold, so the ASR request opens near the user's first word
     * rather than a second and a half of the assistant's own tail. The minimum guard here is 320 ms
     * with default settings.
     */
    private fun flushPreRoll(windowFrames: Int, trimToSoftOnset: Boolean) {
        val keep = if (trimToSoftOnset) {
            (softRunFrames + PRE_ROLL_GUARD_FRAMES)
                .coerceAtLeast(minOf(preRollFrames, 10))
                .coerceAtMost(windowFrames)
        } else {
            windowFrames
        }
        val skip = (preRoll.size - keep).coerceAtLeast(0)
        for ((index, buffered) in preRoll.withIndex()) {
            if (index < skip) continue
            appendFrame(buffered)
        }
        preRoll.clear()
        softRunFrames = 0
    }

    private fun finalizeUtterance(): VadStepEvent.UtteranceReady {
        val pcm = utterancePcm.toByteArray()
        val floats = utteranceSamples.copyOf(utteranceSampleCount)
        val duration = speechMs
        clearUtterance()
        return VadStepEvent.UtteranceReady(
            pcm16Le = pcm,
            floatSamples = floats,
            speechDurationMs = duration,
        )
    }

    private fun clearUtterance() {
        inSpeech = false
        reliableVoiceMs = 0L
        onsetCounter = 0
        softRunFrames = 0
        speechMs = 0L
        endAfterSilenceMs = fallbackSilenceMs
        softTailFrames = 0
        cutoffScoreMs = 0L
        silenceMs = 0L
        utteranceTotalMs = 0L
        hardBargeInFired = false
        smartTurnRequestedForPause = false
        startedDuringPlayback = false
        generation++
        utterancePcm.reset()
        utteranceSampleCount = 0
        // Release a buffer grown by a long utterance instead of keeping it for the whole session.
        if (utteranceSamples.size > RETAINED_SAMPLE_CAPACITY) utteranceSamples = FloatArray(INITIAL_SAMPLE_CAPACITY)
    }

    private fun appendFrame(frame: ShortArray) {
        ensureSampleCapacity(utteranceSampleCount + frame.size)
        val byteBuf = ByteArray(frame.size * 2)
        for (i in frame.indices) {
            val s = frame[i].toInt()
            byteBuf[i * 2] = (s and 0xFF).toByte()
            byteBuf[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
            utteranceSamples[utteranceSampleCount + i] = s / 32768f
        }
        utteranceSampleCount += frame.size
        utterancePcm.write(byteBuf)
    }

    private fun ensureSampleCapacity(required: Int) {
        if (required <= utteranceSamples.size) return
        var capacity = utteranceSamples.size
        while (capacity < required) capacity *= 2
        utteranceSamples = utteranceSamples.copyOf(capacity)
    }

    companion object {
        const val VAD_WINDOW_SAMPLES = 512
        const val FRAME_DURATION_MS = 32L // 512 / 16000 = 32 ms
        const val PRE_ROLL_FRAMES = 24 // 768 ms for quiet openings
        /** Pre-roll retained while the assistant speaks; tunable without touching the logic. */
        const val PLAYBACK_PRE_ROLL_MS = 1_500L
        val PLAYBACK_PRE_ROLL_FRAMES = ((PLAYBACK_PRE_ROLL_MS + FRAME_DURATION_MS - 1) / FRAME_DURATION_MS).toInt()
        /** Frames kept in front of the soft onset so a rising syllable is not cut short. */
        private const val PRE_ROLL_GUARD_FRAMES = 3 // 96 ms
        const val SPEECH_START_MIN_FRAMES = 2 // 64 ms
        const val PLAYBACK_SPEECH_START_FRAMES = 8 // 256 ms, well inside the playback pre-roll
        const val SMART_TURN_SILENCE_MS = 384L
        const val FALLBACK_SILENCE_MS = 1_600L
        // One utterance may run two minutes before the engine force-finalises it and sends what it
        // has. Two minutes matches the single-request limit of the DeepSeek speech protocol;
        // DashScope allows five, so this cap keeps both providers usable with one chunk.
        const val MAX_UTTERANCE_MS = 120_000L
        private const val INITIAL_SAMPLE_CAPACITY = SpeechAudioFormat.SAMPLE_RATE * 6
        /** 32 s of audio; beyond this the buffer is rebuilt instead of kept for the session. */
        private const val RETAINED_SAMPLE_CAPACITY = SpeechAudioFormat.SAMPLE_RATE * 32
    }
}
