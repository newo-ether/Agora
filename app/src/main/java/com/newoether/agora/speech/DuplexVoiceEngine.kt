package com.newoether.agora.speech

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.newoether.agora.data.VoiceBargeInSensitivity
import com.newoether.agora.data.VoiceEndOfTurnDelay
import com.newoether.agora.util.DebugLog
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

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
 * - Owns duplex audio focus and binds its recorder to the shared call route.
 * - Opens `AudioRecord(VOICE_COMMUNICATION)` with hardware `AcousticEchoCanceler` and `NoiseSuppressor`.
 * - Runs frame-level adaptive voice activity detection (energy above a tracked noise floor and
 *   above the modelled residual echo) + 320 ms/1.5 s pre-roll + Smart Turn v3.2 endpointing.
 * - Combines Silero speech probability with room and playback levels before endpointing.
 */
internal class DuplexVoiceEngine(
    context: Context,
    private val audioRouter: VoiceCallAudioRouter,
    private val spectrumAnalyzer: VoiceSpectrumAnalyzer,
    private val listener: DuplexVoiceListener,
    endOfTurnDelay: VoiceEndOfTurnDelay = VoiceEndOfTurnDelay.BALANCED,
    /** Envelope of the audio the assistant writes to the speaker, used to model residual echo. */
    private val echoReference: PlaybackEchoReference? = null,
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val stateMachineLock = Any()
    private val pendingTurn = AtomicReference<Pair<Int, SmartTurnResult>?>(null)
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

    fun setMuted(isMuted: Boolean) {
        val changed = muted.getAndSet(isMuted) != isMuted
        if (changed && isMuted) {
            synchronized(stateMachineLock) {
                resetDetector.set(true)
                stateMachine.reset()
                pendingTurn.set(null)
            }
            listener.onSpectrum(spectrumAnalyzer.reset())
        }
    }

    /**
     * Enables stricter VAD threshold while AI audio is actively playing through the speaker so
     * residual acoustic bleed never triggers false barge-in on phones with weak hardware AEC.
     */
    fun setAiPlaybackActive(active: Boolean) {
        if (!active && speechGateActive.get()) echoTailUntilMs = SystemClock.elapsedRealtime() + 224L
        speechGateActive.set(active)
    }

    @Volatile private var echoTailUntilMs = 0L
    private val resetDetector = AtomicBoolean(false)
    @Volatile private var bargeInHoldUntilMs = 0L

    /** Ignores new speech onsets over playback for [durationMs], e.g. right after volume is restored. */
    fun holdOffBargeIn(durationMs: Long) {
        bargeInHoldUntilMs = SystemClock.elapsedRealtime() + durationMs
    }

    /**
     * Initializes audio focus, hardware AEC/NS, Silero VAD, and Smart Turn v3.2 off the main thread.
     * Throws [SpeechRecognitionException] if the microphone cannot be acquired.
     */
    @SuppressLint("MissingPermission")
    fun start() {
        if (stopped.get() || !running.compareAndSet(false, true)) return
        val myGen = sessionGen.incrementAndGet()
        try {
            requestDuplexFocus()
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
            // Register ownership before startRecording so a rejected or failed start is
            // unwound by the same stop path as a live engine.
            record = audio
            if (!audioRouter.attach(audio)) {
                stop()
                return
            }
            attachHardwareEffects(audio.audioSessionId)
            audio.startRecording()
            if (audio.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw SpeechRecognitionException("Microphone is busy")
            }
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

    /** Releases the microphone, effects, VAD, and audio focus. Safe to call repeatedly. */
    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        running.set(false)
        sessionGen.incrementAndGet()
        val r = record
        record = null
        if (r != null) {
            audioRouter.detach(r)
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
        releaseDuplexFocus()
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
                val wasMuted = muted.get()
                var readTotal = 0
                while (readTotal < frameSize && running.get()) {
                    val n = audio.read(frame, readTotal, frameSize - readTotal)
                    if (n < 0) throw SpeechRecognitionException("Microphone read failed ($n)")
                    if (n == 0) continue
                    readTotal += n
                }
                if (!running.get() || readTotal < frameSize) break

                if (wasMuted || muted.get()) {
                    if (!speechGateActive.get()) {
                        listener.onSpectrum(spectrumAnalyzer.decay())
                    }
                    continue
                }

                for (i in 0 until frameSize) {
                    floatFrame[i] = frame[i] / 32768f
                }

                if (resetDetector.getAndSet(false)) {
                    vadDetector.reset()
                    activeVad.reset()
                }
                val prob = runCatching { activeVad.compute(floatFrame) }.getOrNull()
                val playback = speechGateActive.get() || SystemClock.elapsedRealtime() < echoTailUntilMs
                val userSpeaking = synchronized(stateMachineLock) { stateMachine.isSpeaking }
                val referenceLevelDb = if (playback) echoReference?.recentLevelDb() else null
                val activity = vadDetector.process(frame, playback, referenceLevelDb, prob, userSpeaking)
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
                    if (muted.get()) return@synchronized emptyList()
                    pendingTurn.getAndSet(null)?.let { (generation, result) ->
                        stateMachine.onSmartTurnResult(generation, result)
                    }
                    stateMachine.onFrame(
                        frame,
                        isSpeech,
                        duringPlayback = playback,
                        softSpeechFrame = softSpeech,
                        speechProbability = prob ?: 0f,
                    )
                }
                windowMaxProb = maxOf(windowMaxProb, prob ?: 0f)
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
        if (!running.get() || muted.get() || sessionGen.get() != myGen) return
        when (event) {
            VadStepEvent.SpeechStarted -> listener.onSpeechStart()
            VadStepEvent.HardBargeIn -> listener.onHardBargeIn()
            is VadStepEvent.EvaluateSmartTurn -> {
                smartTurnExecutor.execute {
                    if (!running.get() || sessionGen.get() != myGen) return@execute
                    val result = smartTurn.predictEndOfTurn(event.samples)
                    DebugLog.voiceStage("smart turn p=${"%.2f".format(result.probability)} completed=${result.completed}")
                    if (!running.get() || sessionGen.get() != myGen) return@execute
                    // The microphone thread alone closes a turn, after judging the next frame.
                    // A simultaneous resumption always wins over this asynchronous prediction.
                    pendingTurn.set(event.generation to result)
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

    private fun requestDuplexFocus() {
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
        if (am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            focusRequest = req
        }
    }

    private fun releaseDuplexFocus() {
        focusRequest?.let { runCatching { audioManager?.abandonAudioFocusRequest(it) } }
        focusRequest = null
    }

    companion object {
        private const val TAG = "DuplexVoiceEngine"
        private const val VAD_ASSET = "speech/silero_vad.onnx"
        /** Silero's own model threshold; the frame detector uses probability plus acoustic evidence. */
        private const val SILERO_MODEL_THRESHOLD = 0.60f
        private const val SMART_TURN_DRAIN_MS = 400L
        private const val DIAGNOSTIC_WINDOW_FRAMES = 94 // about 3 s
    }
}
