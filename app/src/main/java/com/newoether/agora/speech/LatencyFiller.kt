package com.newoether.agora.speech

import android.content.Context
import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.TextToSpeechConfig
import com.newoether.agora.util.DebugLog
import com.newoether.agora.util.appLocaleFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/**
 * Fills the silence between "request sent" and "first spoken word" with one short spoken
 * acknowledgement, synthesized in the voice the user already configured.
 *
 * Four responsibilities only: pick a line, obtain its audio (cache, then a 300 ms one-shot
 * synthesis, then a short tone), play it, and cancel it. It owns a private [PcmAudioPlayer] so the
 * filler never enters the reply's playback queue and never counts toward what has been read aloud.
 */
internal class LatencyFiller(
    context: Context,
    private val localEngine: LocalTtsEngine,
    private val scope: CoroutineScope,
    /** Mirrors the reply's playback flag so the VAD never mistakes filler echo for the user. */
    private val onPlaybackActive: (Boolean) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val player = PcmAudioPlayer(appContext, communicationMode = true)
    private val lock = Any()
    private var delayJob: Job? = null
    private var fillJob: Job? = null

    /** Waits 800 ms, then fills once if [gate] still says the user is really waiting. */
    fun startAfter(config: TextToSpeechConfig, languageTag: String, gate: () -> Boolean) {
        synchronized(lock) {
            delayJob?.cancel()
            delayJob = scope.launch {
                delay(FILL_DELAY_MS)
                if (gate()) start(config, languageTag)
            }
        }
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
        // Reading the cache and writing a fresh take both touch the disk.
        val wav = withContext(Dispatchers.IO) { obtainAudio(config, languageTag, text) }
        if (wav == null) {
            DebugLog.voiceStage("filler tone only lang=$languageTag")
            playPcm(
                VoiceSpectrumAnalyzer.generateThinkingChimePcm16(TONE_SAMPLE_RATE),
                TONE_SAMPLE_RATE,
            )
            return
        }
        DebugLog.voiceStage("filler speak lang=$languageTag text=${text.length}chars")
        playWav(wav)
    }

    private fun selectText(languageTag: String): String {
        val lines = linesFor(languageTag)
        return lines[Random.nextInt(lines.size)]
    }

    /** Cache hit returns at once; otherwise one synthesis attempt inside a hard 300 ms budget. */
    private suspend fun obtainAudio(
        config: TextToSpeechConfig,
        languageTag: String,
        text: String,
    ): ByteArray? {
        val file = cacheFile(config, languageTag, text)
        val cached = runCatching { file.takeIf { it.isFile && it.length() > WAV_HEADER_BYTES }?.readBytes() }
            .getOrNull()
        if (cached != null && cached.size > WAV_HEADER_BYTES) return cached
        val synthesized = synthesize(config, text) ?: return null
        runCatching {
            file.parentFile?.mkdirs()
            file.writeBytes(synthesized)
        }
        return synthesized
    }

    /**
     * Runs one synthesis into a capture sink. Confined to this cache key's directory, so the
     * directory is wiped whenever language, provider, voice or parameters change.
     */
    private suspend fun synthesize(config: TextToSpeechConfig, text: String): ByteArray? {
        if (config.type == SpeechEngineType.SYSTEM) return null
        val sink = CaptureSink()
        val aborted = AtomicBoolean(false)
        val result = CompletableDeferred<ByteArray?>()
        val job = scope.launch(Dispatchers.IO) {
            try {
                when (config.type) {
                    SpeechEngineType.CLOUD -> CloudTtsClient.speak(config, listOf(text), sink, aborted) {}
                    SpeechEngineType.LOCAL -> localEngine.speak(config, listOf(text), sink, aborted) {}
                    SpeechEngineType.SYSTEM -> Unit
                }
                result.complete(sink.toWav())
            } catch (e: CancellationException) {
                result.complete(null)
            } catch (t: Throwable) {
                DebugLog.w(TAG, "Filler synthesis failed", t)
                result.complete(null)
            }
        }
        val wav = withTimeoutOrNull(SYNTH_BUDGET_MS) { result.await() }
        if (wav == null) {
            aborted.set(true)
            job.cancel()
        }
        return wav
    }

    private suspend fun playWav(wav: ByteArray) {
        val (offset, sampleRate) = PcmAudioPlayer.parseWavHeader(wav) ?: (WAV_HEADER_BYTES to TONE_SAMPLE_RATE)
        if (offset >= wav.size) return
        playPcm(wav, sampleRate, offset, wav.size - offset)
    }

    private suspend fun playPcm(
        bytes: ByteArray,
        sampleRate: Int,
        offset: Int = 0,
        length: Int = bytes.size - offset,
    ) {
        // Assistant audio is playing: the VAD has to widen its barge-in gate for it, exactly as it
        // does for the reply.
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
            onPlaybackActive(false)
        }
    }

    private fun cacheFile(config: TextToSpeechConfig, languageTag: String, text: String): File {
        val signature = cacheSignature(config, languageTag)
        val dir = cacheDir()
        synchronized(lock) {
            prepareCacheDir(dir, signature)
        }
        return File(dir, "${sha256("$signature|$text").take(FILE_HASH_CHARS)}.wav")
    }

    /** A different language, provider, voice or parameter set invalidates the whole directory. */
    private fun prepareCacheDir(dir: File, signature: String) {
        val marker = File(dir, SIGNATURE_FILE)
        val current = runCatching { marker.takeIf { it.isFile }?.readText() }.getOrNull()
        if (current == signature) return
        runCatching {
            dir.listFiles()?.forEach { it.deleteRecursively() }
            dir.mkdirs()
            marker.writeText(signature)
        }
    }

    private fun cacheDir(): File = File(appContext.cacheDir, CACHE_DIR_NAME)

    private class CaptureSink : TtsAudioSink {
        private val pcm = ByteArrayOutputStream()
        private var rate = TONE_SAMPLE_RATE
        private var sawEncoded = false

        override fun writePcm16(bytes: ByteArray, offset: Int, length: Int, sampleRate: Int) {
            val usable = length and 1.inv()
            if (usable <= 0 || offset < 0 || offset + usable > bytes.size) return
            if (pcm.size() == 0) rate = sampleRate
            pcm.write(bytes, offset, usable)
        }

        override fun writeFloatPcm(samples: FloatArray, sampleRate: Int) {
            if (samples.isEmpty()) return
            if (pcm.size() == 0) rate = sampleRate
            pcm.write(floatSamplesToPcm16(samples))
        }

        /** Encoded containers cannot be assembled from bytes into PCM here; treat as a miss. */
        override suspend fun playEncodedAudio(bytes: ByteArray, extension: String) {
            sawEncoded = true
        }

        fun toWav(): ByteArray? {
            val data = pcm.toByteArray()
            if (data.isEmpty() || sawEncoded) return null
            return encodeWav(data, sampleRate = rate)
        }
    }

    internal companion object {
        private const val TAG = "LatencyFiller"
        private const val CACHE_DIR_NAME = "latency_filler"
        private const val SIGNATURE_FILE = "signature"
        private const val CACHE_VERSION = 1
        private const val WAV_HEADER_BYTES = 44
        private const val FILE_HASH_CHARS = 24
        private const val TONE_SAMPLE_RATE = 24_000
        private const val SYNTH_BUDGET_MS = 300L
        private const val FILL_DELAY_MS = 800L

        private val CHINESE_LINES = listOf(
            "嗯，我看看",
            "好的，稍等",
            "这个我理一理",
            "让我想一下，马上说",
            "我查一下，稍等片刻",
            "我先确认一下，很快就好",
            "稍等，我把这个捋一捋",
            "让我整理一下思路，再跟你说",
        )

        private val ENGLISH_LINES = listOf(
            "Let me see",
            "One moment",
            "Let me think",
            "I will take a look",
            "Hold on, let me check",
            "Let me put this together",
            "Give me a second to think it through",
            "Let me work through that and get back to you",
        )

        /** Fixed lines for [languageTag]. Only Chinese and English ship; everything else uses English. */
        internal fun linesFor(languageTag: String): List<String> =
            if (languageTag.startsWith("zh", ignoreCase = true)) CHINESE_LINES else ENGLISH_LINES

        /**
         * The recognizer's language wins, then the app-language setting, then the device default.
         * An unrecognised or "system" app language falls through instead of producing an empty tag.
         */
        internal fun resolveLanguageTag(
            recognitionLanguage: String?,
            appLanguage: String?,
            systemLocale: Locale = Locale.getDefault(),
        ): String {
            recognitionLanguage?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
            val appTag = appLanguage?.trim()?.takeIf { it.isNotEmpty() && it != "system" }
                ?.let { appLocaleFor(it)?.toLanguageTag() }
            if (appTag != null) return appTag
            return systemLocale.toLanguageTag().ifEmpty { "und" }
        }

        /** Identifies everything that changes the synthesized words or voice. */
        internal fun cacheSignature(config: TextToSpeechConfig, languageTag: String): String = listOf(
            "v$CACHE_VERSION",
            languageTag.ifBlank { "und" },
            config.type.name,
            config.protocol,
            config.presetId,
            config.model,
            config.voice,
            config.speed.toString(),
        ).joinToString("|")

        internal fun sha256(value: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

    }
}
