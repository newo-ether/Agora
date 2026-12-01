package com.newoether.agora.speech

import android.content.Context
import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.TextToSpeechConfig
import com.newoether.agora.data.ThinkingSoundLanguage
import com.newoether.agora.util.DebugLog
import com.newoether.agora.util.appLocaleFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
 * Audio cache for the latency filler, shared by the live call and the Voice Call settings page.
 *
 * One directory per language under a root keyed by the synthesizer configuration, and one wav per
 * fixed line, so the settings page can pre-generate the whole set while the call keeps looking
 * lines up inside a 300 ms budget. Both sides go through [obtainAudio], so a pre-generated file is
 * exactly the file the call reads.
 */
internal class LatencyFillerAudio(
    context: Context,
    private val localEngine: LocalTtsEngine,
    private val scope: CoroutineScope,
) {
    /** What the settings page shows for the active synthesizer and language. */
    sealed interface State {
        /** [cached] of [total] lines are on disk; tapping starts or resumes generation. */
        data class NotGenerated(val cached: Int, val total: Int) : State

        data class Generating(val completed: Int, val total: Int) : State

        data class Ready(val total: Int) : State
    }

    private val appContext = context.applicationContext
    private val previewPlayer = PcmAudioPlayer(appContext)
    private val cacheLock = Any()
    private val stateLock = Any()
    private var activeKey: String? = null
    private var batchKey: String? = null
    private var batchJob: Job? = null
    private var previewJob: Job? = null

    private val _state = MutableStateFlow<State>(State.NotGenerated(0, DEFAULT_LINE_COUNT))
    val state: StateFlow<State> = _state.asStateFlow()

    /**
     * Re-reads the disk for [config] and [languageTag]. A batch already running for the same
     * signature keeps its progress; one running for an older signature is dropped.
     */
    fun refresh(config: TextToSpeechConfig, languageTag: String) {
        val key = cacheKey(config, languageTag)
        val total = linesFor(languageTag).size
        synchronized(stateLock) {
            if (batchKey != null && (batchKey != key || batchJob?.isActive != true)) {
                batchJob?.cancel()
                batchJob = null
                batchKey = null
            }
            activeKey = key
            if (batchJob?.isActive == true) return
        }
        scope.launch {
            val cached = withContext(Dispatchers.IO) { countCached(config, languageTag) }
            publishIdle(key, cached, total)
        }
    }

    /**
     * Synthesizes every missing line with a generous per-line budget. A second tap while the same
     * batch runs is ignored; a tap for a different signature replaces the running batch.
     */
    fun generate(config: TextToSpeechConfig, languageTag: String) {
        val key = cacheKey(config, languageTag)
        val total = linesFor(languageTag).size
        // Launched lazy so the job cannot finish before [batchJob] points at it.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            runBatch(config, languageTag, key)
        }
        synchronized(stateLock) {
            if (batchKey == key && batchJob?.isActive == true) {
                job.cancel()
                return
            }
            batchJob?.cancel()
            batchJob = job
            batchKey = key
            activeKey = key
            _state.value = State.Generating(0, total)
            job.start()
        }
    }

    /**
     * Drops every cached line for [languageTag] and generates the set again. Other languages keep
     * their files; changing the voice still invalidates all of them on the next read.
     */
    fun regenerate(config: TextToSpeechConfig, languageTag: String) {
        val key = cacheKey(config, languageTag)
        val total = linesFor(languageTag).size
        stopPreview()
        synchronized(stateLock) {
            if (batchKey == key) {
                batchJob?.cancel()
                batchJob = null
                batchKey = null
            }
        }
        scope.launch {
            withContext(Dispatchers.IO) {
                val dir = ensureCacheDir(config, languageTag)
                synchronized(cacheLock) {
                    runCatching { dir.listFiles()?.forEach { it.deleteRecursively() } }
                }
            }
            synchronized(stateLock) {
                if (activeKey == key) _state.value = State.NotGenerated(0, total)
            }
            generate(config, languageTag)
        }
    }

    /** Plays one random cached line. Only meaningful once [State.Ready] is reported. */
    fun preview(config: TextToSpeechConfig, languageTag: String) {
        val job = scope.launch {
            try {
                val wav = withContext(Dispatchers.IO) { randomCachedWav(config, languageTag) } ?: return@launch
                val (offset, sampleRate) = PcmAudioPlayer.parseWavHeader(wav)
                    ?: (WAV_HEADER_BYTES to TONE_SAMPLE_RATE)
                if (offset >= wav.size) return@launch
                withContext(Dispatchers.IO) {
                    previewPlayer.reset()
                    previewPlayer.writePcm16(wav, offset, wav.size - offset, sampleRate)
                    previewPlayer.finishAndRelease()
                }
            } catch (e: CancellationException) {
                previewPlayer.stopNow()
                throw e
            }
        }
        synchronized(stateLock) {
            previewJob?.cancel()
            previewJob = job
        }
    }

    fun stopPreview() {
        synchronized(stateLock) {
            previewJob?.cancel()
            previewJob = null
        }
        previewPlayer.stopNow()
    }

    /**
     * Returns the wav for [text], reading the cache first and otherwise running one synthesis
     * inside [budgetMs]. The call passes the 300 ms budget; pre-generation passes a much larger one.
     */
    suspend fun obtainAudio(
        config: TextToSpeechConfig,
        languageTag: String,
        text: String,
        budgetMs: Long = SYNTH_BUDGET_MS,
    ): ByteArray? {
        val signature = configSignature(config)
        val (file, cached) = withContext(Dispatchers.IO) {
            val target = File(ensureCacheDir(config, languageTag), fileName(signature, text))
            val bytes = runCatching {
                target.takeIf { it.isFile && it.length() > WAV_HEADER_BYTES }?.readBytes()
            }.getOrNull()
            target to bytes
        }
        if (cached != null && cached.size > WAV_HEADER_BYTES) return cached
        val synthesized = synthesize(config, text, budgetMs) ?: return null
        withContext(Dispatchers.IO) {
            runCatching {
                file.parentFile?.mkdirs()
                file.writeBytes(synthesized)
            }
        }
        return synthesized
    }

    private suspend fun runBatch(config: TextToSpeechConfig, languageTag: String, key: String) {
        val lines = linesFor(languageTag)
        val total = lines.size
        try {
            var completed = withContext(Dispatchers.IO) { countCached(config, languageTag) }
            publishProgress(key, completed, total)
            for (line in lines) {
                if (withContext(Dispatchers.IO) { isCached(config, languageTag, line) }) continue
                val wav = obtainAudio(config, languageTag, line, GENERATION_BUDGET_MS)
                if (wav == null) {
                    DebugLog.w(TAG, "Filler pre-generation missed one line")
                    continue
                }
                completed += 1
                publishProgress(key, completed, total)
            }
            finishBatch(config, languageTag, key)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            DebugLog.w(TAG, "Filler pre-generation failed", t)
            finishBatch(config, languageTag, key)
        }
    }

    /** Runs one synthesis into a capture sink; the job is cancelled when [budgetMs] expires. */
    private suspend fun synthesize(config: TextToSpeechConfig, text: String, budgetMs: Long): ByteArray? {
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
        val wav = withTimeoutOrNull(budgetMs) { result.await() }
        if (wav == null) {
            aborted.set(true)
            job.cancel()
        }
        return wav
    }

    private fun publishIdle(key: String, cached: Int, total: Int) {
        synchronized(stateLock) {
            if (activeKey != key || batchKey == key) return
            _state.value = if (cached >= total) State.Ready(total) else State.NotGenerated(cached, total)
        }
    }

    private fun publishProgress(key: String, completed: Int, total: Int) {
        synchronized(stateLock) {
            if (activeKey != key || batchKey != key) return
            _state.value = State.Generating(completed, total)
        }
    }

    /** Publishes the post-batch truth from disk and releases the batch slot. */
    private suspend fun finishBatch(config: TextToSpeechConfig, languageTag: String, key: String) {
        val total = linesFor(languageTag).size
        val cached = withContext(Dispatchers.IO) { countCached(config, languageTag) }
        synchronized(stateLock) {
            if (batchKey == key) {
                batchJob = null
                batchKey = null
            }
            if (activeKey == key) {
                _state.value = if (cached >= total) State.Ready(total) else State.NotGenerated(cached, total)
            }
        }
    }

    private fun countCached(config: TextToSpeechConfig, languageTag: String): Int {
        val signature = configSignature(config)
        val dir = ensureCacheDir(config, languageTag)
        return countCached(dir, signature, linesFor(languageTag))
    }

    private fun isCached(config: TextToSpeechConfig, languageTag: String, text: String): Boolean {
        val signature = configSignature(config)
        return isCached(ensureCacheDir(config, languageTag), signature, text)
    }

    /**
     * Every read and write funnels through here. A configuration change wipes all language
     * directories once; a language change only picks another subdirectory.
     */
    private fun ensureCacheDir(config: TextToSpeechConfig, languageTag: String): File {
        val root = File(appContext.cacheDir, CACHE_DIR_NAME)
        return synchronized(cacheLock) {
            prepareLanguageDir(root, languageTag, configSignature(config))
        }
    }

    private fun randomCachedWav(config: TextToSpeechConfig, languageTag: String): ByteArray? {
        val signature = configSignature(config)
        val dir = ensureCacheDir(config, languageTag)
        val files = linesFor(languageTag)
            .map { File(dir, fileName(signature, it)) }
            .filter { it.isFile && it.length() > WAV_HEADER_BYTES }
        if (files.isEmpty()) return null
        return runCatching { files[Random.nextInt(files.size)].readBytes() }.getOrNull()
    }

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
        private const val TAG = "LatencyFillerAudio"
        private const val CACHE_DIR_NAME = "latency_filler"
        private const val CONFIG_SIGNATURE_FILE = "config_signature"
        private const val CACHE_VERSION = 1
        internal const val WAV_HEADER_BYTES = 44
        private const val FILE_HASH_CHARS = 24
        private const val DIR_NAME_CHARS = 20
        private const val DIR_HASH_CHARS = 8
        private const val DEFAULT_LINE_COUNT = 8
        internal const val TONE_SAMPLE_RATE = 24_000
        private const val SYNTH_BUDGET_MS = 300L
        private const val GENERATION_BUDGET_MS = 10_000L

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
         * An explicit setting wins outright. [ThinkingSoundLanguage.AUTO] keeps the recognizer, app
         * language, device default order, so an install that never touched the setting sounds
         * exactly as it did before it existed.
         */
        internal fun resolveLanguageTag(
            language: ThinkingSoundLanguage,
            recognitionLanguage: String?,
            appLanguage: String?,
            systemLocale: Locale = Locale.getDefault(),
        ): String = language.languageTag
            ?: resolveLanguageTag(recognitionLanguage, appLanguage, systemLocale)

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

        /**
         * Identifies everything that changes the synthesized words or voice. The language is not
         * part of it: each language lives in its own directory under this signature.
         */
        internal fun configSignature(config: TextToSpeechConfig): String = listOf(
            "v$CACHE_VERSION",
            config.type.name,
            config.protocol,
            config.presetId,
            config.model,
            config.voice,
            config.speed.toString(),
        ).joinToString("|")

        /**
         * Directory name for [languageTag]: readable where possible, hashed at the end so `zh-CN`,
         * `zh_cn` and anything else that sanitizes alike stays distinct, and never collides with
         * the signature marker sitting beside it.
         */
        internal fun languageDirName(languageTag: String): String {
            val tag = languageTag.ifBlank { "und" }
            val readable = tag.map { if (it.isLetterOrDigit()) it else '_' }
                .joinToString("")
                .take(DIR_NAME_CHARS)
            return "$readable-${sha256(tag).take(DIR_HASH_CHARS)}"
        }

        /** Batch and state key: one language of one voice configuration. */
        internal fun cacheKey(config: TextToSpeechConfig, languageTag: String): String =
            "${configSignature(config)}|${languageDirName(languageTag)}"

        internal fun sha256(value: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        internal fun fileName(signature: String, text: String): String =
            "${sha256("$signature|$text").take(FILE_HASH_CHARS)}.wav"

        /** A different provider, voice or parameter set wipes every language directory at once. */
        internal fun prepareCacheDir(root: File, signature: String) {
            val marker = File(root, CONFIG_SIGNATURE_FILE)
            val current = runCatching { marker.takeIf { it.isFile }?.readText() }.getOrNull()
            if (current == signature) return
            runCatching {
                root.listFiles()?.forEach { it.deleteRecursively() }
                root.mkdirs()
                marker.writeText(signature)
            }
        }

        /**
         * Returns the directory for one language. Switching languages only changes the returned
         * path, so the files another language already generated stay on disk.
         */
        internal fun prepareLanguageDir(root: File, languageTag: String, signature: String): File {
            prepareCacheDir(root, signature)
            val dir = File(root, languageDirName(languageTag))
            if (!dir.isDirectory) dir.mkdirs()
            return dir
        }

        internal fun isCached(dir: File, signature: String, text: String): Boolean {
            val file = File(dir, fileName(signature, text))
            return file.isFile && file.length() > WAV_HEADER_BYTES
        }

        internal fun countCached(dir: File, signature: String, lines: List<String>): Int =
            lines.count { isCached(dir, signature, it) }
    }
}
