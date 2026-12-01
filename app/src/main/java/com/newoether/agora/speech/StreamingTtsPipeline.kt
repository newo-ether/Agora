package com.newoether.agora.speech

import android.content.Context
import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.TextToSpeechConfig
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Low-latency streaming TTS pipeline for Voice Chat.
 *
 * Accepts incrementally chunked sentences from [StreamingTtsChunker] while the LLM is still
 * generating, synthesizes each chunk via the user's configured TTS engine (Cloud / Local / System),
 * and feeds continuous 16-bit PCM into a single communication-mode [PcmAudioPlayer] so hardware
 * AEC can cancel the assistant's voice cleanly. Supports instant volume ducking and cutoff for
 * two-stage barge-in.
 */
internal class StreamingTtsPipeline(
    context: Context,
    private val localEngine: LocalTtsEngine,
    private val systemEngine: SystemTtsEngine,
    private val scope: CoroutineScope,
    private val spectrumAnalyzer: VoiceSpectrumAnalyzer,
    private val onSpectrum: (List<Float>) -> Unit,
    private val onSpeakingChanged: (Boolean) -> Unit,
    private val onError: (String) -> Unit,
    /** Awaited once per turn before the first audio frame, so a spoken filler can finish first. */
    private val suspendBeforeFirstAudio: suspend () -> Unit = {},
) {
    /**
     * Envelope of what this pipeline writes to the speaker. The duplex engine reads it to tell the
     * user's voice from residual echo; declaring it before the player keeps the write callback valid.
     */
    internal val playbackReference = PlaybackEchoReference()

    private val player = PcmAudioPlayer(
        context = context.applicationContext,
        communicationMode = true,
        onPlaybackPcm = { bytes, offset, length, sampleRate ->
            onSpectrum(spectrumAnalyzer.processPcm16Bytes(bytes, offset, length, sampleRate))
            playbackReference.pushPcm16Le(bytes, offset, length)
        },
    )

    private val lock = Any()
    private var chunkChannel: Channel<String>? = null
    private var workerJob: Job? = null
    private var activeAbort: AtomicBoolean? = null
    private var activeConfig: TextToSpeechConfig? = null
    @Volatile
    private var inputFinished = false
    @Volatile
    private var suspended = false
    private val pendingChunks = ArrayDeque<String>()
    @Volatile
    private var speakingNow = false
    @Volatile
    private var ducked = false
    @Volatile
    private var gain = 1.0f
    private var rampJob: Job? = null

    val isSpeaking: Boolean get() = speakingNow

    /** Starts a fresh streaming turn bound to [config]. */
    fun startTurn(config: TextToSpeechConfig) {
        stopNow()
        val abort = AtomicBoolean(false)
        val channel = Channel<String>(capacity = Channel.UNLIMITED)
        setGainNow(1.0f)
        player.reset()
        synchronized(lock) {
            activeConfig = config
            activeAbort = abort
            chunkChannel = channel
            suspended = false
            inputFinished = false
            pendingChunks.clear()
            workerJob = scope.launch {
                runTurnLoop(config, channel, abort)
            }
        }
    }

    /**
     * Enqueues one freshly chunked sentence for immediate synthesis and playback. While playback is
     * suspended the text waits here instead of being synthesized, so a hold stays cheap and the
     * reply still reaches the user once playback resumes.
     */
    fun enqueueChunk(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        synchronized(lock) {
            if (suspended) {
                pendingChunks.addLast(clean)
                return
            }
            chunkChannel?.trySend(clean)
        }
    }

    /** Signals that no more text will arrive for the current assistant turn. */
    fun finishInput() {
        synchronized(lock) {
            inputFinished = true
            if (!suspended) chunkChannel?.close()
        }
    }

    /**
     * Reversible stage of barge-in: the track pauses on the sample it is playing, already written
     * frames stay buffered, and new reply text queues without being synthesized.
     */
    fun suspendPlayback() {
        synchronized(lock) {
            if (suspended) return
            suspended = true
        }
        player.pause()
        DebugLog.voiceStage("tts suspend speaking=$speakingNow")
    }

    /**
     * Restores a suspended turn: queued text goes back into synthesis, the track continues from the
     * buffered sample, and volume ramps back up. Safe to call when nothing is suspended.
     */
    fun resumePlayback() {
        synchronized(lock) {
            if (!suspended) return
            suspended = false
            val config = activeConfig
            if (chunkChannel == null && config != null && (pendingChunks.isNotEmpty() || inputFinished)) {
                val abort = AtomicBoolean(false)
                val channel = Channel<String>(capacity = Channel.UNLIMITED)
                activeAbort = abort
                chunkChannel = channel
                workerJob = scope.launch {
                    runTurnLoop(config, channel, abort)
                }
            }
            val channel = chunkChannel
            if (channel == null) {
                pendingChunks.clear()
            } else {
                while (pendingChunks.isNotEmpty()) {
                    channel.trySend(pendingChunks.removeFirst())
                }
                if (inputFinished) channel.close()
            }
        }
        player.resume()
        ducked = false
        rampTo(1.0f, UNDUCK_RAMP_MS)
        DebugLog.voiceStage("tts resume speaking=$speakingNow")
    }

    /** Plays a short, soft thinking chime through the communication track while waiting for LLM. */
    fun playThinkingChime() {
        if (speakingNow) return
        val chime = VoiceSpectrumAnalyzer.generateThinkingChimePcm16(24_000)
        player.writePcm16(chime, sampleRate = 24_000)
    }

    /** Fades playback down when user speech starts (stage 1 barge-in). */
    fun duck() {
        ducked = true
        rampTo(DUCK_GAIN, DUCK_RAMP_MS)
    }

    /** Fades full playback volume back in after a false alarm or backchannel acknowledgement. */
    fun unduck() {
        ducked = false
        rampTo(1.0f, UNDUCK_RAMP_MS)
    }

    /**
     * Steps the gain toward [target] so the voice never jumps between levels. A newer ramp replaces
     * the running one and starts from wherever that one reached.
     */
    private fun rampTo(target: Float, durationMs: Long) {
        synchronized(lock) {
            rampJob?.cancel()
            val start = gain
            rampJob = scope.launch {
                for (step in 1..RAMP_STEPS) {
                    delay(durationMs / RAMP_STEPS)
                    gain = start + (target - start) * step / RAMP_STEPS
                    player.setVolume(gain)
                }
            }
        }
    }

    private fun setGainNow(value: Float) {
        synchronized(lock) {
            rampJob?.cancel()
            rampJob = null
        }
        ducked = false
        gain = value
        player.setVolume(value)
    }

    /** Immediately halts synthesis and flushes audio playback (stage 2 barge-in or hangup). */
    fun stopNow() {
        val (abort, channel, job) = synchronized(lock) {
            val triple = Triple(activeAbort, chunkChannel, workerJob)
            activeAbort = null
            chunkChannel = null
            workerJob = null
            activeConfig = null
            suspended = false
            inputFinished = false
            pendingChunks.clear()
            triple
        }
        abort?.set(true)
        channel?.close()
        job?.cancel()
        player.stopNow()
        playbackReference.clear()
        systemEngine.stop()
        setGainNow(1.0f)
        setSpeaking(false)
    }

    private suspend fun runTurnLoop(
        config: TextToSpeechConfig,
        channel: Channel<String>,
        aborted: AtomicBoolean,
    ) {
        var anyAudioQueued = false
        var awaitedFiller = false
        try {
            val onFirstAudio = {
                if (!aborted.get()) {
                    anyAudioQueued = true
                    setSpeaking(true)
                }
            }
            for (chunk in channel) {
                if (aborted.get()) break
                if (!awaitedFiller) {
                    awaitedFiller = true
                    DebugLog.voiceStage("tts await filler begin")
                    suspendBeforeFirstAudio()
                    DebugLog.voiceStage("tts await filler end")
                    if (aborted.get()) break
                }
                when (config.type) {
                    SpeechEngineType.CLOUD -> {
                        CloudTtsClient.speak(config, listOf(chunk), player, aborted, onFirstAudio)
                    }
                    SpeechEngineType.LOCAL -> {
                        localEngine.speak(config, listOf(chunk), player, aborted, onFirstAudio)
                    }
                    SpeechEngineType.SYSTEM -> {
                        systemEngine.speak(
                            config = config,
                            chunks = listOf(chunk),
                            aborted = aborted,
                            onFirstAudio = onFirstAudio,
                            communicationMode = true,
                            volume = if (ducked) DUCK_GAIN else 1.0f,
                        )
                    }
                }
            }
            if (!aborted.get() && anyAudioQueued && config.type != SpeechEngineType.SYSTEM) {
                player.finishAndRelease()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            if (!aborted.get()) {
                DebugLog.w(TAG, "Streaming TTS chunk failed", t)
                onError(t.message ?: t.javaClass.simpleName)
            }
        } finally {
            synchronized(lock) {
                if (activeAbort === aborted) {
                    activeAbort = null
                    chunkChannel = null
                    workerJob = null
                }
            }
            setSpeaking(false)
        }
    }

    private fun setSpeaking(active: Boolean) {
        if (speakingNow != active) {
            speakingNow = active
            onSpeakingChanged(active)
        }
    }

    companion object {
        private const val TAG = "StreamingTtsPipeline"
        const val DUCK_GAIN = 0.14f
        private const val DUCK_RAMP_MS = 80L
        private const val UNDUCK_RAMP_MS = 160L
        private const val RAMP_STEPS = 8
    }
}
