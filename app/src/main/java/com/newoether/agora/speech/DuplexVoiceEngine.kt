package com.newoether.agora.speech

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Process
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.newoether.agora.data.SpeechInputDevices
import com.newoether.agora.data.VoiceBargeInSensitivity
import com.newoether.agora.data.VoiceEndOfTurnDelay
import com.newoether.agora.util.DebugLog
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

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
 * Pure frame-driven streaming VAD state machine with a pre-roll ring buffer (320 ms while idle,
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

    val isSpeaking: Boolean get() = inSpeech

    /**
     * Most recent [durationMs] of the utterance in progress, or null when nobody is speaking.
     * The buffer already carries the pre-roll, so the opening of the interruption is included.
     */
    fun recentUtteranceSamples(durationMs: Long): FloatArray? {
        if (!inSpeech || utteranceSampleCount == 0) return null
        val want = (SpeechAudioFormat.SAMPLE_RATE * durationMs / 1000L).toInt()
        if (want < 2) return null
        val from = (utteranceSampleCount - want).coerceAtLeast(0)
        return utteranceSamples.copyOfRange(from, utteranceSampleCount)
    }

    fun reset() {
        preRoll.clear()
        clearUtterance()
    }

    /**
     * Advances the state machine by one 32 ms frame.
     * [isSpeechFrame] comes from Silero VAD (`compute(frame) >= threshold`).
     * [softSpeechFrame] is the same frame measured against the idle threshold instead of the
     * stricter playback one. It never starts an utterance on its own; it only marks how far back
     * the interruption began.
     *
     * [duringPlayback] marks frames captured while the assistant's voice plays. Onset then needs a
     * longer run of speech, because residual echo arrives in short bursts. An utterance that starts
     * over playback cuts the assistant off sooner and skips Smart Turn until it does: the user's
     * voice is partly cancelled with the echo, and a pause there must not split the interruption
     * into fragments that each fall short of the cutoff.
     */
    fun onFrame(
        frame: ShortArray,
        isSpeechFrame: Boolean,
        duringPlayback: Boolean = false,
        softSpeechFrame: Boolean = isSpeechFrame,
    ): List<VadStepEvent> {
        val events = mutableListOf<VadStepEvent>()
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
                    utteranceTotalMs = 0L
                    hardBargeInFired = false
                    smartTurnRequestedForPause = false
                    // Flush pre-roll into the utterance so the opening syllable is never clipped.
                    // Over playback the window is the long one, trimmed to where the idle
                    // threshold first heard the user instead of the later confirmed onset.
                    flushPreRoll(
                        windowFrames = if (duringPlayback) playbackPreRollFrames else preRollFrames,
                        trimToSoftOnset = duringPlayback,
                    )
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
            val smartTurnAllowed = !startedDuringPlayback || hardBargeInFired ||
                speechMs >= VoiceBargeInClassifier.MIN_VALID_SPEECH_MS
            if (smartTurnAllowed && !smartTurnRequestedForPause && silenceMs >= smartTurnSilenceMs) {
                smartTurnRequestedForPause = true
                events += VadStepEvent.EvaluateSmartTurn(
                    generation = generation,
                    samples = utteranceSamples.copyOf(utteranceSampleCount),
                )
            }
        }

        if (silenceMs >= fallbackSilenceMs || utteranceTotalMs >= maxUtteranceMs) {
            events += finalizeUtterance()
        }
        return events
    }

    /** Applies an asynchronous Smart Turn v3.2 prediction if it still belongs to the active pause. */
    fun onSmartTurnResult(evalGeneration: Int, result: SmartTurnResult): VadStepEvent.UtteranceReady? {
        if (!inSpeech || evalGeneration != generation) return null
        if (!result.completed) return null
        return finalizeUtterance()
    }

    /**
     * Moves the retained pre-roll into the utterance, keeping at most [windowFrames] of it.
     * With [trimToSoftOnset] the window also stops at the first frame of the contiguous run that
     * already cleared the idle threshold, so the ASR request opens near the user's first word
     * rather than a second and a half of the assistant's own tail. It never keeps less than the
     * idle window, which is what a short, unambiguous onset produces anyway.
     */
    private fun flushPreRoll(windowFrames: Int, trimToSoftOnset: Boolean) {
        val keep = if (trimToSoftOnset) {
            (softRunFrames + PRE_ROLL_GUARD_FRAMES)
                .coerceAtLeast(preRollFrames)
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
        onsetCounter = 0
        softRunFrames = 0
        speechMs = 0L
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
        const val PRE_ROLL_FRAMES = 10 // 320 ms pre-roll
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

/** Callbacks delivered from [DuplexVoiceEngine] on its worker/Smart-Turn threads. */
internal interface DuplexVoiceListener {
    fun onSpectrum(bars: List<Float>)
    fun onSpeechStart()
    fun onHardBargeIn()
    fun onUtteranceReady(pcm16Le: ByteArray, floatSamples: FloatArray, speechDurationMs: Long)
    fun onFatalError(error: Throwable)
}

/**
 * Full-duplex voice communication capture engine:
 * - Configures `AudioManager.MODE_IN_COMMUNICATION`, speakerphone/headset routing, and audio focus.
 * - Opens `AudioRecord(VOICE_COMMUNICATION)` with hardware `AcousticEchoCanceler` and `NoiseSuppressor`.
 * - Runs frame-level adaptive voice activity detection (energy above a tracked noise floor and
 *   above the modelled residual echo) + 320 ms/1.5 s pre-roll + Smart Turn v3.2 endpointing.
 * - Keeps Silero VAD running as a diagnostic comparator only; see [captureLoop].
 */
internal class DuplexVoiceEngine(
    context: Context,
    private val inputDevice: String = SpeechInputDevices.AUTO,
    private val spectrumAnalyzer: VoiceSpectrumAnalyzer,
    private val listener: DuplexVoiceListener,
    endOfTurnDelay: VoiceEndOfTurnDelay = VoiceEndOfTurnDelay.BALANCED,
    /** Envelope of the audio the assistant writes to the speaker, used to model residual echo. */
    private val echoReference: PlaybackEchoReference? = null,
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    /** Per-call audio device routing for the in-call device switcher. */
    private val audioRouter = VoiceCallAudioRouter(audioManager)
    private val stateMachineLock = Any()
    private val stateMachine = StreamingVadStateMachine(
        smartTurnSilenceMs = endOfTurnDelay.smartTurnSilenceMs,
        fallbackSilenceMs = endOfTurnDelay.fallbackSilenceMs,
    )

    /** When false, microphone speech is ignored while AI audio plays, so the user cannot cut in. */
    @Volatile var bargeInEnabled: Boolean = true

    /** Judgment is relative to the noise floor, so the sensitivity now scales a dB margin. */
    @Volatile var bargeInSensitivity: VoiceBargeInSensitivity = VoiceBargeInSensitivity.MEDIUM
        set(value) {
            field = value
            vadDetector.playbackEnterMarginDb = value.playbackMarginDb
        }

    private val vadDetector = AdaptiveVoiceActivityDetector(
        playbackEnterMarginDb = bargeInSensitivity.playbackMarginDb,
    )
    private val smartTurn = SmartTurnDetector(appContext)
    private val smartTurnExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "agora-smart-turn").apply { isDaemon = true }
    }

    private val running = AtomicBoolean(false)
    /** Set by the first [stop]; an engine instance is single-use, so later calls only observe it. */
    private val stopped = AtomicBoolean(false)
    /** Set by the first [release]; the Smart Turn session and its executor are closed once. */
    private val released = AtomicBoolean(false)
    private val muted = AtomicBoolean(false)
    private val speechGateActive = AtomicBoolean(false)
    private val sessionGen = AtomicInteger(0)

    private var record: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var vad: Vad? = null
    private var worker: Thread? = null
    private var focusRequest: AudioFocusRequest? = null
    private var savedAudioMode: Int = AudioManager.MODE_NORMAL
    private var savedSpeakerphoneOn: Boolean = false
    private var audioConfigured = false
    private val routeCleanup = AtomicReference<(() -> Unit)?>(null)

    fun setMuted(isMuted: Boolean) {
        val changed = muted.getAndSet(isMuted) != isMuted
        if (changed && isMuted) {
            synchronized(stateMachineLock) { stateMachine.reset() }
            listener.onSpectrum(spectrumAnalyzer.reset())
        }
    }

    /** Switches where call audio plays for the rest of this call. */
    fun setOutputRoute(route: VoiceCallOutputRoute) {
        audioRouter.outputRoute = route
        if (audioConfigured) audioRouter.applyOutput()
    }

    /** Switches which microphone captures for the rest of this call. */
    fun setInputRoute(route: VoiceCallInputRoute) {
        audioRouter.inputRoute = route
        audioRouter.applyInput(record)
    }

    /**
     * Enables stricter VAD threshold while AI audio is actively playing through the speaker so
     * residual acoustic bleed never triggers false barge-in on phones with weak hardware AEC.
     */
    fun setAiPlaybackActive(active: Boolean) {
        speechGateActive.set(active)
    }

    @Volatile private var bargeInHoldUntilMs = 0L

    /** Ignores new speech onsets over playback for [durationMs], e.g. right after volume is restored. */
    fun holdOffBargeIn(durationMs: Long) {
        bargeInHoldUntilMs = SystemClock.elapsedRealtime() + durationMs
    }

    /** Snapshot of the utterance in progress for the one-shot barge-in probe, or null when idle. */
    fun recentUtteranceSamples(durationMs: Long): FloatArray? =
        synchronized(stateMachineLock) { stateMachine.recentUtteranceSamples(durationMs) }

    /**
     * Initializes audio mode, hardware AEC/NS, Silero VAD, and Smart Turn v3.2 off the main thread.
     * Throws [SpeechRecognitionException] if the microphone cannot be acquired.
     */
    @SuppressLint("MissingPermission")
    fun start() {
        if (stopped.get() || !running.compareAndSet(false, true)) return
        val myGen = sessionGen.incrementAndGet()
        try {
            configureCommunicationAudio()
            // Warm up Smart Turn v3.2 during the loading spinner so the first turn pause is snappy.
            smartTurn.warmUp()
            val createdVad = Vad(
                assetManager = appContext.assets,
                config = VadModelConfig(
                    sileroVadModelConfig = SileroVadModelConfig(
                        model = VAD_ASSET,
                        threshold = SILERO_MODEL_THRESHOLD,
                        minSilenceDuration = 0.35f,
                        minSpeechDuration = 0.15f,
                        windowSize = StreamingVadStateMachine.VAD_WINDOW_SAMPLES,
                        maxSpeechDuration = 30f,
                    ),
                    sampleRate = SpeechAudioFormat.SAMPLE_RATE,
                    numThreads = 1,
                ),
            )
            vad = createdVad

            val minBuf = AudioRecord.getMinBufferSize(
                SpeechAudioFormat.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuf <= 0) throw SpeechRecognitionException("Microphone is unavailable")
            val frameBytes = StreamingVadStateMachine.VAD_WINDOW_SAMPLES * 2
            val preferredInput = selectPreferredInputDevice()
            val audio = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SpeechAudioFormat.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, frameBytes * 8),
            )
            if (audio.state != AudioRecord.STATE_INITIALIZED) {
                audio.release()
                throw SpeechRecognitionException("Microphone is unavailable")
            }
            preferredInput?.let { device ->
                runCatching { audio.setPreferredDevice(device) }
            }
            attachHardwareEffects(audio.audioSessionId)
            audio.startRecording()
            if (audio.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                audio.release()
                throw SpeechRecognitionException("Microphone is busy")
            }
            record = audio
            audioRouter.applyInput(audio)
            synchronized(stateMachineLock) {
                stateMachine.reset()
                vadDetector.reset()
            }
            echoReference?.clear()

            worker = thread(name = "agora-voice-duplex", isDaemon = true) {
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
                captureLoop(audio, createdVad, myGen)
            }
        } catch (t: Throwable) {
            stop()
            throw if (t is SpeechRecognitionException) t
            else SpeechRecognitionException(t.message ?: "Voice call audio failed")
        }
    }

    /** Releases the microphone, effects, VAD, and audio routing. Safe to call repeatedly. */
    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        running.set(false)
        sessionGen.incrementAndGet()
        val r = record
        record = null
        if (r != null) {
            runCatching { r.stop() }
            runCatching { r.release() }
        }
        val w = worker
        worker = null
        if (w != null && w !== Thread.currentThread()) {
            runCatching { w.join(800L) }
        }
        runCatching { aec?.release() }; aec = null
        runCatching { ns?.release() }; ns = null
        runCatching { vad?.release() }; vad = null
        synchronized(stateMachineLock) { stateMachine.reset() }
        restoreCommunicationAudio()
    }

    /**
     * [stop] plus the endpointing resources. Call this on every exit path: [stop] alone leaves the
     * Smart Turn ONNX session and its thread alive, one more per call.
     */
    fun release() {
        stop()
        if (!released.compareAndSet(false, true)) return
        // Queued endpointing work is dropped; a prediction already inside ONNX still gets to finish
        // before the native session is closed, because closing it mid-inference can crash.
        smartTurnExecutor.shutdown()
        runCatching { smartTurnExecutor.awaitTermination(SMART_TURN_DRAIN_MS, TimeUnit.MILLISECONDS) }
        runCatching { smartTurn.close() }
        smartTurnExecutor.shutdownNow()
    }

    private fun captureLoop(audio: AudioRecord, activeVad: Vad, myGen: Int) {
        val frameSize = StreamingVadStateMachine.VAD_WINDOW_SAMPLES
        val frame = ShortArray(frameSize)
        val floatFrame = FloatArray(frameSize)
        var windowFrames = 0
        var windowMaxProb = 0f
        var windowMinExcessDb = Float.MAX_VALUE
        var windowMaxExcessDb = -Float.MAX_VALUE
        try {
            while (running.get() && sessionGen.get() == myGen) {
                var readTotal = 0
                while (readTotal < frameSize && running.get()) {
                    val n = audio.read(frame, readTotal, frameSize - readTotal)
                    if (n < 0) return
                    if (n == 0) continue
                    readTotal += n
                }
                if (!running.get() || readTotal < frameSize) break

                if (muted.get()) {
                    if (!speechGateActive.get()) {
                        listener.onSpectrum(spectrumAnalyzer.decay())
                    }
                    continue
                }

                for (i in 0 until frameSize) {
                    floatFrame[i] = frame[i] / 32768f
                }

                // Silero is kept only as a diagnostic signal: the gate itself is the energy
                // difference to the tracked floor, which does not collapse on the quiet opening of
                // a word spoken under the assistant's voice.
                val prob = runCatching { activeVad.compute(floatFrame) }.getOrDefault(0f)
                val playback = speechGateActive.get()
                val userSpeaking = synchronized(stateMachineLock) { stateMachine.isSpeaking }
                val referenceLevelDb = if (playback) echoReference?.recentLevelDb() else null
                val activity = vadDetector.process(frame, playback, referenceLevelDb)
                val heldOff = playback && !userSpeaking && SystemClock.elapsedRealtime() < bargeInHoldUntilMs
                // Playback keeps the stricter relative margin for the whole utterance, onset
                // included: the user's own voice still overlaps the assistant's buffered tail, and
                // echo frames judged by the idle margin would inflate the cutoff score.
                val isSpeech = activity.voiced && (!playback || bargeInEnabled) && !heldOff
                // A far lower margin than the trigger, without confirmation. It never starts an
                // utterance on its own; it only tells the state machine how far back the
                // interruption began, so the recording can include the first word.
                val softSpeech = activity.soft && (!playback || bargeInEnabled) && !heldOff

                // While AI is speaking and user is not interrupting, let playback audio drive the
                // spectrum instead of microphone background noise.
                if (!playback || isSpeech || userSpeaking) {
                    listener.onSpectrum(spectrumAnalyzer.processPcm16(frame, frameSize, SpeechAudioFormat.SAMPLE_RATE))
                }

                val events = synchronized(stateMachineLock) {
                    stateMachine.onFrame(
                        frame,
                        isSpeech,
                        duringPlayback = playback,
                        softSpeechFrame = softSpeech,
                    )
                }
                windowMaxProb = maxOf(windowMaxProb, prob)
                windowMinExcessDb = if (windowMinExcessDb == Float.MAX_VALUE) {
                    activity.excessDb
                } else {
                    minOf(windowMinExcessDb, activity.excessDb)
                }
                windowMaxExcessDb = maxOf(windowMaxExcessDb, activity.excessDb)
                if (++windowFrames >= DIAGNOSTIC_WINDOW_FRAMES) {
                    if (windowMaxProb >= 0.2f) {
                        DebugLog.voiceStage(
                            "vad window silero=${"%.2f".format(windowMaxProb)} " +
                                "excess=${"%.1f".format(windowMinExcessDb)}..${"%.1f".format(windowMaxExcessDb)}dB " +
                                "floor=${"%.1f".format(vadDetector.noiseFloorDb)} playback=$playback speaking=$userSpeaking",
                        )
                    }
                    windowFrames = 0
                    windowMaxProb = 0f
                    windowMinExcessDb = Float.MAX_VALUE
                    windowMaxExcessDb = -Float.MAX_VALUE
                }
                if (VadStepEvent.SpeechStarted in events) {
                    DebugLog.voiceStage(
                        "speech onset excess=${"%.1f".format(activity.excessDb)}dB " +
                            "floor=${"%.1f".format(vadDetector.noiseFloorDb)} playback=$playback",
                    )
                }
                if (VadStepEvent.HardBargeIn in events) {
                    DebugLog.voiceStage("hard barge-in excess=${"%.1f".format(activity.excessDb)}dB")
                }
                for (event in events) {
                    dispatchEvent(event, myGen)
                }
            }
        } catch (t: Throwable) {
            if (running.get() && sessionGen.get() == myGen) {
                DebugLog.e(TAG, "Duplex capture loop failed", t)
                listener.onFatalError(t)
            }
        }
    }

    private fun dispatchEvent(event: VadStepEvent, myGen: Int) {
        if (!running.get() || sessionGen.get() != myGen) return
        when (event) {
            VadStepEvent.SpeechStarted -> listener.onSpeechStart()
            VadStepEvent.HardBargeIn -> listener.onHardBargeIn()
            is VadStepEvent.EvaluateSmartTurn -> {
                smartTurnExecutor.execute {
                    if (!running.get() || sessionGen.get() != myGen) return@execute
                    val result = smartTurn.predictEndOfTurn(event.samples)
                    DebugLog.voiceStage("smart turn p=${"%.2f".format(result.probability)} completed=${result.completed}")
                    if (!running.get() || sessionGen.get() != myGen) return@execute
                    val ready = synchronized(stateMachineLock) {
                        stateMachine.onSmartTurnResult(event.generation, result)
                    }
                    if (ready != null && running.get() && sessionGen.get() == myGen) {
                        listener.onUtteranceReady(ready.pcm16Le, ready.floatSamples, ready.speechDurationMs)
                    }
                }
            }
            is VadStepEvent.UtteranceReady -> {
                DebugLog.voiceStage("utterance ready by silence speech=${event.speechDurationMs}ms")
                listener.onUtteranceReady(event.pcm16Le, event.floatSamples, event.speechDurationMs)
            }
        }
    }

    private fun attachHardwareEffects(sessionId: Int) {
        if (AcousticEchoCanceler.isAvailable()) {
            aec = runCatching {
                AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }.getOrNull()
        }
        if (NoiseSuppressor.isAvailable()) {
            ns = runCatching {
                NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }.getOrNull()
        }
    }

    @Suppress("DEPRECATION")
    private fun configureCommunicationAudio() {
        val am = audioManager ?: return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setWillPauseWhenDucked(false)
            .build()
        am.requestAudioFocus(req)
        focusRequest = req

        savedAudioMode = am.mode
        savedSpeakerphoneOn = am.isSpeakerphoneOn
        audioConfigured = true
        runCatching { am.mode = AudioManager.MODE_IN_COMMUNICATION }

        // Route to headset/BT when connected; otherwise enable speakerphone so voice calls are
        // comfortable hands-free rather than quiet earpiece audio.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val commDevices = am.availableCommunicationDevices
            val headset = commDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            val speaker = commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            val target = when (SpeechInputDevices.normalize(inputDevice)) {
                SpeechInputDevices.BUILTIN -> speaker
                SpeechInputDevices.HEADSET -> headset ?: speaker
                else -> headset ?: speaker
            }
            if (target != null) {
                runCatching { am.setCommunicationDevice(target) }
                routeCleanup.set { runCatching { am.clearCommunicationDevice() } }
            }
        } else {
            val hasHeadset = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            if (!hasHeadset || SpeechInputDevices.normalize(inputDevice) == SpeechInputDevices.BUILTIN) {
                runCatching { am.isSpeakerphoneOn = true }
            }
        }
        // A device switch made while the call was still connecting lands before the engine exists;
        // re-apply it now that communication mode is active.
        if (audioRouter.outputRoute != VoiceCallOutputRoute.AUTO) audioRouter.applyOutput()
    }

    @Suppress("DEPRECATION")
    private fun restoreCommunicationAudio() {
        val am = audioManager ?: return
        routeCleanup.getAndSet(null)?.invoke()
        if (audioConfigured) {
            audioConfigured = false
            runCatching { am.isSpeakerphoneOn = savedSpeakerphoneOn }
            runCatching { am.mode = savedAudioMode }
        }
        focusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
        focusRequest = null
    }

    private fun selectPreferredInputDevice(): AudioDeviceInfo? {
        val am = audioManager ?: return null
        val inputs = am.getDevices(AudioManager.GET_DEVICES_INPUTS)
        return when (SpeechInputDevices.normalize(inputDevice)) {
            SpeechInputDevices.BUILTIN -> inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
            SpeechInputDevices.HEADSET -> inputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            else -> null
        }
    }

    companion object {
        private const val TAG = "DuplexVoiceEngine"
        private const val VAD_ASSET = "speech/silero_vad.onnx"
        /** Silero's own model threshold; only diagnostics read the probability now. */
        private const val SILERO_MODEL_THRESHOLD = 0.60f
        private const val SMART_TURN_DRAIN_MS = 400L
        private const val DIAGNOSTIC_WINDOW_FRAMES = 94 // about 3 s
    }
}
