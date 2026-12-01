package com.newoether.agora.speech

import android.content.Context
import com.newoether.agora.data.TextToSpeechConfig
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Fills the silence between "request sent" and "first spoken word" with one short spoken
 * acknowledgement, synthesized in the voice the user already configured.
 *
 * Three responsibilities only: pick a line, obtain its audio from the shared [audio] cache (which
 * may already hold pre-generated lines), and play it. It owns a private [PcmAudioPlayer] so the
 * filler never enters the reply's playback queue and never counts toward what has been read aloud.
 */
internal class LatencyFiller(
    context: Context,
    private val audio: LatencyFillerAudio,
    private val scope: CoroutineScope,
    /** Mirrors the reply's playback flag so the VAD never mistakes filler echo for the user. */
    private val onPlaybackActive: (Boolean) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val player = PcmAudioPlayer(appContext, communicationMode = true)
    private val lock = Any()
    private var delayJob: Job? = null
    private var fillJob: Job? = null

    /**
     * Cursor into the current language's line list, so successive fills walk the list in order and
     * return to the first line after the last one. Only touched by the fill coroutine.
     */
    private var lineCursor = 0

    /** True from the first written frame until the speaker is released, so the reply can wait. */
    @Volatile
    private var playing = false

    /** Waits [delayMs], then fills once if [gate] still says the user is really waiting. */
    fun startAfter(
        config: TextToSpeechConfig,
        languageTag: String,
        delayMs: Long,
        gate: () -> Boolean,
    ) {
        synchronized(lock) {
            delayJob?.cancel()
            delayJob = scope.launch {
                delay(delayMs)
                if (gate()) start(config, languageTag)
            }
        }
    }

    /**
     * Returns once the current fill has left the speaker, so the reply does not start on top of it.
     * A fill that never got past the configured wait is dropped first, so early reply text costs nothing.
     * Bounded so a fill that never ends costs a short silence, never a reply that cannot start.
     */
    suspend fun awaitFinished() {
        dropPending()
        val committed = synchronized(lock) { fillJob }
        withTimeoutOrNull(MAX_AWAIT_MS) {
            // A committed fill may still be fetching its audio, so wait for it, then for the speaker.
            committed?.join()
            while (playing) delay(AWAIT_POLL_MS)
        }
    }
    /**
     * Drops the configured wait when it has not started yet; a fill already beginning its line is left to finish.
     */
    fun dropPending() {
        val pending = synchronized(lock) {
            // An active fill is a child of the wait below it, so cancelling that would kill the fill.
            if (fillJob?.isActive == true) return
            val job = delayJob
            delayJob = null
            job
        }
        pending?.cancel()
    }

    /** Starts one fill. A second call while one is running is ignored (at most one at a time). */
    private fun start(config: TextToSpeechConfig, languageTag: String) {
        // Launched lazy so the job cannot run before [fillJob] points at it.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            runCatching { runFill(config, languageTag) }
                .onFailure { if (it !is CancellationException) DebugLog.w(TAG, "Filler failed", it) }
        }
        synchronized(lock) {
            if (fillJob?.isActive == true) {
                job.cancel()
                return
            }
            fillJob = job
            job.start()
        }
    }

    /** Stops the pending delay and any playback, dropping the rest of the line immediately. */
    fun cancel() {
        val (pending, playing) = synchronized(lock) {
            val pair = delayJob to fillJob
            delayJob = null
            fillJob = null
            pair
        }
        pending?.cancel()
        playing?.cancel()
        player.stopNow()
    }

    private suspend fun runFill(config: TextToSpeechConfig, languageTag: String) {
        val text = selectText(languageTag)
        // The 300 ms lookup reads the cache and otherwise writes a fresh take.
        val wav = withContext(Dispatchers.IO) { audio.obtainAudio(config, languageTag, text) }
        if (wav == null) {
            DebugLog.voiceStage("filler tone only lang=$languageTag")
            playPcm(
                VoiceSpectrumAnalyzer.generateThinkingChimePcm16(LatencyFillerAudio.TONE_SAMPLE_RATE),
                LatencyFillerAudio.TONE_SAMPLE_RATE,
            )
            return
        }
        DebugLog.voiceStage("filler speak lang=$languageTag text=${text.length}chars")
        playWav(wav)
    }

    private fun selectText(languageTag: String): String {
        val lines = LatencyFillerAudio.linesFor(languageTag)
        // Lines are served in list order, never at random. The cursor is taken modulo the current
        // list, so a language switch (the lists differ in length and text) cannot push it out of
        // range: it keeps counting from wherever it was. Serving in order also satisfies the older
        // rule that two fills in a row never repeat a line, since the previous one came a step back.
        val index = lineCursor % lines.size
        lineCursor = if (index + 1 == lines.size) 0 else index + 1
        return lines[index]
    }

    private suspend fun playWav(wav: ByteArray) {
        val (offset, sampleRate) = PcmAudioPlayer.parseWavHeader(wav)
            ?: (LatencyFillerAudio.WAV_HEADER_BYTES to LatencyFillerAudio.TONE_SAMPLE_RATE)
        if (offset >= wav.size) return
        playPcm(wav, sampleRate, offset, wav.size - offset)
    }

    private suspend fun playPcm(
        bytes: ByteArray,
        sampleRate: Int,
        offset: Int = 0,
        length: Int = bytes.size - offset,
    ) {
        DebugLog.voiceStage("filler start ms=${System.currentTimeMillis() % 100000}")
        // Assistant audio is playing: the VAD has to widen its barge-in gate for it, exactly as it
        // does for the reply.
        playing = true
        onPlaybackActive(true)
        try {
            withContext(Dispatchers.IO) {
                player.reset()
                player.writePcm16(bytes, offset, length, sampleRate)
                player.finishAndRelease()
            }
        } catch (e: CancellationException) {
            player.stopNow()
            throw e
        } finally {
            playing = false
            onPlaybackActive(false)
            DebugLog.voiceStage("filler end ms=${System.currentTimeMillis() % 100000}")
        }
    }

    private companion object {
        private const val TAG = "LatencyFiller"
        private const val AWAIT_POLL_MS = 20L

        /** Longest the reply ever yields to a filler; no real filler line comes close. */
        private const val MAX_AWAIT_MS = 4_000L
    }
}
