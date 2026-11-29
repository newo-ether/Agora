package com.newoether.agora.speech

import android.content.Context
import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.TextToSpeechConfig
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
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
) {
    private val player = PcmAudioPlayer(
        context = context.applicationContext,
        communicationMode = true,
        onPlaybackPcm = { bytes, offset, length, sampleRate ->
            onSpectrum(spectrumAnalyzer.processPcm16Bytes(bytes, offset, length, sampleRate))
        },
    )

    private val lock = Any()
    private var chunkChannel: Channel<String>? = null
    private var workerJob: Job? = null
    private var activeAbort: AtomicBoolean? = null
    @Volatile
    private var speakingNow = false
    @Volatile
    private var ducked = false

    val isSpeaking: Boolean get() = speakingNow

    /** Starts a fresh streaming turn bound to [config]. */
    fun startTurn(config: TextToSpeechConfig) {
        stopNow()
        val abort = AtomicBoolean(false)
        val channel = Channel<String>(capacity = Channel.UNLIMITED)
        ducked = false
        player.setVolume(1.0f)
        player.reset()
        synchronized(lock) {
            activeAbort = abort
            chunkChannel = channel
            workerJob = scope.launch {
                runTurnLoop(config, channel, abort)
            }
        }
    }

    /** Enqueues one freshly chunked sentence for immediate synthesis and playback. */
    fun enqueueChunk(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        synchronized(lock) { chunkChannel }?.trySend(clean)
    }

    /** Signals that no more text will arrive for the current assistant turn. */
    fun finishInput() {
        synchronized(lock) { chunkChannel }?.close()
    }

    /** Plays a short, soft thinking chime through the communication track while waiting for LLM. */
    fun playThinkingChime() {
        if (speakingNow) return
        val chime = VoiceSpectrumAnalyzer.generateThinkingChimePcm16(24_000)
        player.setVolume(if (ducked) DUCK_GAIN else 1.0f)
        player.writePcm16(chime, sampleRate = 24_000)
    }

    /** Immediately lowers playback volume when user speech starts (stage 1 barge-in). */
    fun duck() {
        ducked = true
        player.setVolume(DUCK_GAIN)
    }

    /** Restores full playback volume after a false alarm or backchannel acknowledgement. */
    fun unduck() {
        ducked = false
        player.setVolume(1.0f)
    }

    /** Immediately halts synthesis and flushes audio playback (stage 2 barge-in or hangup). */
    fun stopNow() {
        val (abort, channel, job) = synchronized(lock) {
            val triple = Triple(activeAbort, chunkChannel, workerJob)
            activeAbort = null
            chunkChannel = null
            workerJob = null
            triple
        }
        abort?.set(true)
        channel?.close()
        job?.cancel()
        player.stopNow()
        systemEngine.stop()
        ducked = false
        setSpeaking(false)
    }

    private suspend fun runTurnLoop(
        config: TextToSpeechConfig,
        channel: Channel<String>,
        aborted: AtomicBoolean,
    ) {
        var anyAudioQueued = false
        try {
            val onFirstAudio = {
                if (!aborted.get()) {
                    anyAudioQueued = true
                    setSpeaking(true)
                }
            }
            for (chunk in channel) {
                if (aborted.get()) break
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
    }
}
