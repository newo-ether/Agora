package com.newoether.agora.speech

import android.os.SystemClock
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * One 32 ms capture frame judged against a moving baseline instead of a fixed energy level.
 *
 * [voiced] is the onset decision with confirmation and hysteresis already applied: the frame level
 * has to clear the enter margin for [AdaptiveVoiceActivityDetector.ENTER_CONFIRM_FRAMES] frames, and
 * once it is voiced it only drops out after the level stays below the lower exit margin for
 * [AdaptiveVoiceActivityDetector.EXIT_CONFIRM_FRAMES] frames. A single echo spike therefore cannot
 * start an utterance, and a single dip inside one cannot end it.
 *
 * [soft] clears a lower margin without any confirmation. It starts no utterance; it only marks how
 * far back the interruption began, which is what the playback pre-roll is trimmed to.
 */
internal data class FrameVoiceActivity(
    val voiced: Boolean,
    val soft: Boolean,
    /** Frame energy in dBFS, floored at [AdaptiveVoiceActivityDetector.SILENCE_FLOOR_DB]. */
    val levelDb: Float,
    /** Baseline the frame was measured against: the noise floor, or the echo estimate above it. */
    val baselineDb: Float,
) {
    /** How far the frame sits above the baseline. This, not the absolute level, is the trigger. */
    val excessDb: Float get() = levelDb - baselineDb
}

/**
 * Combines Silero confidence with room noise and an optional playback reference.
 *
 * A fixed threshold cannot serve both a quiet room and a room with a fan, and a Silero probability
 * threshold near 0.7 mangles the quiet opening of a word spoken over the assistant's own voice. This
 * detector tracks a dBFS floor. Strong idle speech can start even at low SNR. Playback
 * additionally needs acoustic separation. Missing scores fall back to the energy gate.
 *
 * - The floor uses a fast-rise, slow-fall EMA. Upward tracking is quick ([FLOOR_RISE_ALPHA]) so a
 *   fan or an air conditioner that slowly gets louder is absorbed within a second or two and can
 *   never ladder into an onset; downward tracking is quicker still ([FLOOR_FALL_ALPHA]) because
 *   after a loud passage the floor must come back down before the next quiet syllable.
 * - Frames already above the soft margin are suspected speech and barely move the floor at all
 *   ([FLOOR_SPEECH_ALPHA]), so a long utterance cannot lift the floor over itself and mask its own
 *   tail. The exception is playback with no usable reference (system TTS, filler): residual echo is
 *   exactly a loud non-stationary signal, so there the floor follows upward fast
 *   ([FLOOR_ECHO_ALPHA], capped at [FLOOR_ECHO_STEP_DB] per frame).
 * - During playback the baseline is the louder of the floor and the assistant's own echo estimate
 *   ([PlaybackEchoReference] level plus a learned echo path loss). The user has to be audibly louder
 *   than the assistant rather than merely audible. That estimate, not a raised floor, is what
 *   suppresses echo when a reference exists, so a user talking over the reply never drags the
 *   baseline up over their own voice.
 *
 * A log domain (dBFS) is used throughout because speech and echo both scale multiplicatively through
 * the microphone gain and the AEC; a linear difference would need a different threshold at every
 * volume level.
 */
internal class AdaptiveVoiceActivityDetector(
    /**
     * Margin above baseline that starts an utterance while the assistant is silent. Lower than the
     * playback margins on purpose: nothing else is competing with the user's voice there.
     */
    private val idleEnterMarginDb: Float = IDLE_ENTER_MARGIN_DB,
    /** Margin that keeps an utterance alive. The gap to [idleEnterMarginDb] is the hysteresis. */
    private val idleExitMarginDb: Float = IDLE_EXIT_MARGIN_DB,
    /** Margin that marks the interruption's first frame, below any enter margin. */
    private val softMarginDb: Float = SOFT_MARGIN_DB,
    /**
     * Margin above baseline that starts an utterance over playback. Set from the user's barge-in
     * sensitivity; the no-reference case adds [NO_REFERENCE_EXTRA_MARGIN_DB] on top.
     */
    @Volatile var playbackEnterMarginDb: Float = PLAYBACK_ENTER_MARGIN_DB,
) {
    private var initialized = false
    private var floorDb = SILENCE_FLOOR_DB
    private var enterRunFrames = 0
    private var exitRunFrames = 0
    private var voicedNow = false
    private var framesWithoutVoice = 0
    private var lastPlayback = false
    private var recentRise = 0
    private var lastLevel = SILENCE_FLOOR_DB
    /** Slow average of `microphone dB - reference dB`, i.e. how much of the reply comes back. */
    private var echoPathDb = ECHO_PATH_INITIAL_DB

    /** Latest floor estimate, exposed for staged voice diagnostics. */
    var noiseFloorDb: Float = SILENCE_FLOOR_DB
        private set

    fun reset() {
        initialized = false
        framesWithoutVoice = 0
        lastPlayback = false
        recentRise = 0
        lastLevel = SILENCE_FLOOR_DB
        floorDb = SILENCE_FLOOR_DB
        noiseFloorDb = SILENCE_FLOOR_DB
        echoPathDb = ECHO_PATH_INITIAL_DB
        enterRunFrames = 0
        exitRunFrames = 0
        voicedNow = false
    }

    /**
     * Judges one frame.
     * [referenceLevelDb] is the loudest recent level of the audio the assistant is currently writing
     * to the speaker, or null when there is no reference (system TTS, filler, nothing playing).
     */
    fun process(
        frame: ShortArray,
        duringPlayback: Boolean,
        referenceLevelDb: Float? = null,
        speechProbability: Float? = null,
        utteranceActive: Boolean = false,
    ): FrameVoiceActivity {
        val levelDb = frameLevelDb(frame)
        if (!initialized) {
            initialized = true
            floorDb = levelDb
        }
        val echoFloorDb = if (duringPlayback) echoFloorOf(referenceLevelDb) else null
        val baselineDb = if (echoFloorDb != null) max(floorDb, echoFloorDb) else floorDb
        val excessDb = levelDb - baselineDb
        val enterMargin = if (duringPlayback) {
            playbackEnterMarginDb + if (echoFloorDb == null) NO_REFERENCE_EXTRA_MARGIN_DB else 0f
        } else {
            idleEnterMarginDb
        }
        val exitMargin = if (duringPlayback) {
            enterMargin - ENTER_EXIT_GAP_DB
        } else {
            idleExitMarginDb
        }

        // Never inherit a permissive idle onset when the loudspeaker comes on.
        if (lastPlayback != duringPlayback && !utteranceActive) {
            enterRunFrames = 0
            voicedNow = false
        }
        lastPlayback = duringPlayback
        val probability = speechProbability?.takeIf { it in 0f..1f }
        if (levelDb - lastLevel > 2f) recentRise = 5 else if (recentRise > 0) recentRise--
        lastLevel = levelDb
        framesWithoutVoice = if (probability != null && probability < TAIL_PROBABILITY) {
            (framesWithoutVoice + 1).coerceAtMost(8)
        } else 0
        val aboveNoise = excessDb > enterMargin
        val audible = levelDb > -72f
        // A speaker's own echo is also speech to Silero. During playback insist on acoustic
        // separation. At idle a confident voice can be clear even with a very small SNR.
        // A sudden high-energy step (e.g. fan switching on) can produce a weak probability
        // spike. Reserve rise-assisted onset for low-SNR speech, never for a large step.
        val enter = when {
            probability == null -> aboveNoise
            !audible -> false
            duringPlayback -> aboveNoise && probability >= PLAYBACK_PROBABILITY
            else -> probability >= ONSET_PROBABILITY ||
                (probability >= WEAK_ONSET_PROBABILITY && recentRise > 0 && excessDb in 1f..16f)
        }
        // A weak syllable can sustain the current word. Never let a fan with a high absolute
        // level keep it alive. Require fresh evidence after a gap, even inside a longer turn.
        val sustain = when {
            probability == null -> excessDb > exitMargin
            !audible -> false
            duringPlayback -> probability >= TAIL_PROBABILITY && excessDb > exitMargin
            else -> probability >= TAIL_PROBABILITY && (probability >= 0.36f || excessDb > 0.8f)
        }
        if (enter) enterRunFrames++ else enterRunFrames = 0
        if (voicedNow) {
            if (sustain) {
                exitRunFrames = 0
            } else if (++exitRunFrames >= EXIT_CONFIRM_FRAMES) {
                voicedNow = false
            }
        } else if (enterRunFrames >= ENTER_CONFIRM_FRAMES) {
            voicedNow = true
            exitRunFrames = 0
        }

        updateEchoPath(levelDb, excessDb, echoFloorDb, referenceLevelDb)
        updateNoiseFloor(levelDb, excessDb, duringPlayback, hasEchoReference = echoFloorDb != null)

        return FrameVoiceActivity(
            voiced = voicedNow,
            soft = excessDb > softMarginDb || (probability ?: 0f) >= TAIL_PROBABILITY,
            levelDb = levelDb,
            baselineDb = baselineDb,
        )
    }

    /** Echo estimate for this frame, or null when the reference is too quiet to model a path from. */
    private fun echoFloorOf(referenceLevelDb: Float?): Float? {
        if (referenceLevelDb == null || !referenceLevelDb.isFinite()) return null
        if (referenceLevelDb <= REFERENCE_MIN_DB) return null
        return referenceLevelDb + echoPathDb
    }

    /**
     * Learns how loud the reply comes back relative to what was written. Only frames that do not
     * look like the user are used, otherwise a single loud interruption would teach the detector
     * that the echo path is loud and deafen it for the next few seconds. The estimate is biased
     * upward quickly and downward slowly: overestimating the echo costs a little sensitivity,
     * underestimating it costs a phantom barge-in.
     */
    private fun updateEchoPath(
        levelDb: Float,
        excessDb: Float,
        echoFloorDb: Float?,
        referenceLevelDb: Float?,
    ) {
        if (echoFloorDb == null || referenceLevelDb == null) return
        if (excessDb > softMarginDb) return
        val measuredDb = (levelDb - referenceLevelDb).coerceIn(ECHO_PATH_MIN_DB, ECHO_PATH_MAX_DB)
        val alpha = if (measuredDb > echoPathDb) ECHO_PATH_RISE_ALPHA else ECHO_PATH_FALL_ALPHA
        echoPathDb += alpha * (measuredDb - echoPathDb)
        echoPathDb = echoPathDb.coerceIn(ECHO_PATH_MIN_DB, ECHO_PATH_MAX_DB)
    }

    /**
     * Moves the floor. Above the soft margin the frame is treated as possible speech and the floor
     * barely moves. The one exception is playback without a reference: there the microphone cannot
     * be related to anything the assistant wrote, so a loud frame is more likely to be echo than a
     * user who is genuinely louder than the assistant, and the floor has to get out of its way
     * ([FLOOR_ECHO_STEP_DB] per frame absorbs a phrase onset within a handful of frames). With a
     * reference the echo estimate already provides that baseline, and racing the floor up would only
     * mask a user who is speaking over the assistant.
     */
    private fun updateNoiseFloor(
        levelDb: Float,
        excessDb: Float,
        duringPlayback: Boolean,
        hasEchoReference: Boolean,
    ) {
        val suspectedVoice = excessDb > softMarginDb
        floorDb = when {
            // A sudden noise step must not take minutes to become the new room floor.
            !duringPlayback && framesWithoutVoice >= 6 && levelDb > floorDb ->
                floorDb + FLOOR_RISE_ALPHA * (levelDb - floorDb)
            suspectedVoice && duringPlayback && !hasEchoReference ->
                floorDb + (FLOOR_ECHO_ALPHA * (levelDb - floorDb)).coerceIn(0f, FLOOR_ECHO_STEP_DB)
            suspectedVoice -> floorDb + FLOOR_SPEECH_ALPHA * (levelDb - floorDb)
            // With a reference the echo is modelled separately. Leaving the room floor alone keeps
            // it honest, so it is already right the moment the assistant stops talking.
            duringPlayback && hasEchoReference && levelDb > floorDb -> floorDb
            levelDb > floorDb -> floorDb + FLOOR_RISE_ALPHA * (levelDb - floorDb)
            else -> floorDb + FLOOR_FALL_ALPHA * (levelDb - floorDb)
        }.coerceIn(SILENCE_FLOOR_DB, 0f)
        noiseFloorDb = floorDb
    }

    companion object {
        /** dBFS used for digital silence so log math stays finite. */
        const val SILENCE_FLOOR_DB = -90f
        /** Frames above [idleEnterMarginDb] needed before an idle frame counts as speech. */
        const val ENTER_CONFIRM_FRAMES = 2
        /** Frames below the exit margin needed before a voiced frame counts as silence again. */
        const val EXIT_CONFIRM_FRAMES = 2
        /** Hysteresis applied during playback; idle hysteresis is [IDLE_EXIT_MARGIN_DB]. */
        private const val ENTER_EXIT_GAP_DB = 4f

        private const val ONSET_PROBABILITY = 0.52f
        private const val WEAK_ONSET_PROBABILITY = 0.34f
        private const val PLAYBACK_PROBABILITY = 0.48f
        private const val TAIL_PROBABILITY = 0.18f
        const val IDLE_ENTER_MARGIN_DB = 8f
        const val IDLE_EXIT_MARGIN_DB = 4.5f
        const val PLAYBACK_ENTER_MARGIN_DB = 10f
        const val SOFT_MARGIN_DB = 5f
        /** Added to the playback margin when no playback reference exists (system TTS, filler). */
        const val NO_REFERENCE_EXTRA_MARGIN_DB = 4f

        /** Slow upward tracking of a noise floor that is not (yet) suspected speech. */
        private const val FLOOR_RISE_ALPHA = 0.08f
        /** Faster downward tracking so a loud passage does not keep the floor high for long. */
        private const val FLOOR_FALL_ALPHA = 0.30f
        /** Almost frozen while a suspected utterance runs, so speech cannot mask itself. */
        private const val FLOOR_SPEECH_ALPHA = 0.004f
        /** Echo tracking during playback: fast enough to absorb a phrase onset within a few frames. */
        private const val FLOOR_ECHO_ALPHA = 0.35f
        private const val FLOOR_ECHO_STEP_DB = 3f

        /** Initial guess for the AEC residual path, refined at run time by [updateEchoPath]. */
        private const val ECHO_PATH_INITIAL_DB = -20f
        private const val ECHO_PATH_MIN_DB = -45f
        private const val ECHO_PATH_MAX_DB = -6f
        private const val ECHO_PATH_RISE_ALPHA = 0.25f
        private const val ECHO_PATH_FALL_ALPHA = 0.05f
        /** A reference quieter than this is not a usable echo source. */
        private const val REFERENCE_MIN_DB = -60f

        /** RMS of a 16-bit mono frame in dBFS. */
        fun frameLevelDb(samples: ShortArray): Float {
            if (samples.isEmpty()) return SILENCE_FLOOR_DB
            var sum = 0.0
            for (sample in samples) {
                val v = sample / 32768.0
                sum += v * v
            }
            return rmsToDb(sqrt(sum / samples.size))
        }

        /** RMS of a little-endian 16-bit slice in dBFS, used for the playback reference. */
        fun frameLevelDb(bytes: ByteArray, offset: Int, length: Int): Float {
            val end = (offset + (length and 1.inv())).coerceAtMost(bytes.size)
            if (end - offset < 2) return SILENCE_FLOOR_DB
            var sum = 0.0
            var count = 0
            var i = offset
            while (i + 1 < end) {
                val s = ((bytes[i].toInt() and 0xFF) or (bytes[i + 1].toInt() shl 8)).toShort()
                val v = s / 32768.0
                sum += v * v
                count++
                i += 2
            }
            if (count == 0) return SILENCE_FLOOR_DB
            return rmsToDb(sqrt(sum / count))
        }

        private fun rmsToDb(rms: Double): Float {
            if (rms <= 1e-6) return SILENCE_FLOOR_DB
            return (20.0 * log10(rms)).toFloat().coerceAtLeast(SILENCE_FLOOR_DB)
        }
    }
}

/**
 * Envelope of what the assistant is currently writing to the speaker, shared between the TTS
 * pipeline (producer) and the duplex engine (consumer).
 *
 * The writes lead the speaker by the AudioTrack buffer, so exact frame alignment is not available.
 * Taking the loudest write of the last [WINDOW_MS] instead covers that lead without ever
 * underestimating the echo that is audible right now, which is the only direction that matters: an
 * underestimated echo means a phantom barge-in.
 */
internal class PlaybackEchoReference(
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private val lock = Any()
    private val timesMs = LongArray(CAPACITY)
    private val levelsDb = FloatArray(CAPACITY)
    private var cursor = 0
    private var filled = 0

    /** Records one block of PCM as written to the speaker. */
    fun pushPcm16Le(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
        if (length <= 0) return
        val levelDb = AdaptiveVoiceActivityDetector.frameLevelDb(bytes, offset, length)
        val now = clock()
        synchronized(lock) {
            timesMs[cursor] = now
            levelsDb[cursor] = levelDb
            cursor = (cursor + 1) % CAPACITY
            if (filled < CAPACITY) filled++
        }
    }

    /** Loudest level written within the last [windowMs], or null when nothing was written. */
    fun recentLevelDb(windowMs: Long = WINDOW_MS): Float? {
        val now = clock()
        var best = Float.NEGATIVE_INFINITY
        synchronized(lock) {
            for (i in 0 until filled) {
                if (now - timesMs[i] > windowMs) continue
                if (levelsDb[i] > best) best = levelsDb[i]
            }
        }
        return if (best == Float.NEGATIVE_INFINITY) null else best
    }

    fun clear() {
        synchronized(lock) {
            filled = 0
        }
    }

    companion object {
        const val WINDOW_MS = 350L
        /** 32 blocks of ~40 ms of audio: more than a second of write history. */
        private const val CAPACITY = 32
    }
}
