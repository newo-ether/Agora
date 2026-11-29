package com.newoether.agora.speech

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.newoether.agora.data.TextToSpeechConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Summary of an Android system TTS voice for display in the settings editor. */
internal data class SystemTtsVoiceOption(
    val id: String,
    val label: String,
)

/**
 * Wraps Android's built-in [TextToSpeech] service for chunked assistant playback and voice listing.
 */
internal class SystemTtsEngine(context: Context) {
    private val appContext = context.applicationContext
    private val initLock = Any()
    @Volatile
    private var engine: TextToSpeech? = null
    private var ready: CompletableDeferred<TextToSpeech>? = null

    private suspend fun obtain(): TextToSpeech {
        val deferred = synchronized(initLock) {
            ready ?: CompletableDeferred<TextToSpeech>().also { d ->
                ready = d
                var instance: TextToSpeech? = null
                instance = TextToSpeech(appContext) { status ->
                    if (status == TextToSpeech.SUCCESS && instance != null) {
                        engine = instance
                        d.complete(instance!!)
                    } else {
                        synchronized(initLock) { ready = null }
                        runCatching { instance?.shutdown() }
                        d.completeExceptionally(TtsException("System TTS engine failed to initialize"))
                    }
                }
            }
        }
        return withTimeout(10_000L) { deferred.await() }
    }

    /** Returns installed offline/online system voices sorted by locale and name. */
    suspend fun listVoices(): List<SystemTtsVoiceOption> = withContext(Dispatchers.Default) {
        runCatching {
            val tts = obtain()
            tts.voices.orEmpty()
                .filter { !it.isNetworkConnectionRequired || it.quality >= Voice.QUALITY_NORMAL }
                .sortedWith(compareBy<Voice>({ it.locale.toLanguageTag() }, { it.name }))
                .map { voice ->
                    val localeLabel = voice.locale.getDisplayName(Locale.getDefault())
                    val suffix = if (voice.isNetworkConnectionRequired) " · Online" else ""
                    SystemTtsVoiceOption(
                        id = voice.name,
                        label = "$localeLabel (${voice.name})$suffix",
                    )
                }
        }.getOrDefault(emptyList())
    }

    suspend fun speak(
        config: TextToSpeechConfig,
        chunks: List<String>,
        aborted: AtomicBoolean,
        onFirstAudio: () -> Unit,
        communicationMode: Boolean = false,
        volume: Float = 1.0f,
    ) {
        if (chunks.isEmpty() || aborted.get()) return
        val tts = obtain()
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(
                    if (communicationMode) AudioAttributes.USAGE_VOICE_COMMUNICATION
                    else AudioAttributes.USAGE_MEDIA
                )
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        tts.setSpeechRate(config.speed.coerceIn(0.5f, 2.0f))
        applyVoiceOrLanguage(tts, config)
        val started = AtomicBoolean(false)
        val ids = chunks.map { UUID.randomUUID().toString() }
        val idSet = ids.toHashSet()
        val lastId = ids.last()
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume.coerceIn(0f, 1f))
        }

        // Queue every chunk upfront (FLUSH then ADD) so Android's TTS engine can pre-synthesize
        // the next chunk while the current one is still playing instead of pausing between chunks.
        suspendCancellableCoroutine<Unit> { cont ->
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {
                    if (id in idSet && started.compareAndSet(false, true)) onFirstAudio()
                }

                override fun onDone(id: String?) {
                    if (id == lastId && cont.isActive) cont.resume(Unit)
                }

                @Deprecated("Deprecated in Android API")
                override fun onError(id: String?) {
                    if (id in idSet && cont.isActive) {
                        runCatching { tts.stop() }
                        if (aborted.get()) cont.resume(Unit)
                        else cont.resumeWithException(TtsException("System TTS synthesis error"))
                    }
                }

                override fun onError(id: String?, errorCode: Int) {
                    if (id in idSet && cont.isActive) {
                        runCatching { tts.stop() }
                        if (aborted.get()) cont.resume(Unit)
                        else cont.resumeWithException(TtsException("System TTS error ($errorCode)"))
                    }
                }

                override fun onStop(id: String?, interrupted: Boolean) {
                    if (id in idSet && cont.isActive) cont.resume(Unit)
                }
            })
            cont.invokeOnCancellation {
                runCatching { tts.stop() }
            }
            for (i in chunks.indices) {
                if (aborted.get()) {
                    runCatching { tts.stop() }
                    if (cont.isActive) cont.resume(Unit)
                    return@suspendCancellableCoroutine
                }
                val queueMode = if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                val queued = tts.speak(chunks[i], queueMode, params, ids[i])
                if (queued != TextToSpeech.SUCCESS) {
                    runCatching { tts.stop() }
                    if (cont.isActive) {
                        cont.resumeWithException(TtsException("System TTS rejected speech request"))
                    }
                    return@suspendCancellableCoroutine
                }
            }
        }
    }

    private fun applyVoiceOrLanguage(tts: TextToSpeech, config: TextToSpeechConfig) {
        if (config.voice.isNotBlank()) {
            val matched = tts.voices.orEmpty().firstOrNull { it.name == config.voice }
            if (matched != null) {
                tts.voice = matched
                return
            }
        }
        if (config.language.isNotBlank()) {
            val tag = SpeechLanguages.androidTag(config.language)
            if (tag.isNotBlank()) {
                tts.language = Locale.forLanguageTag(tag)
            }
        }
    }

    fun stop() {
        runCatching { engine?.stop() }
    }

    fun shutdown() {
        synchronized(initLock) {
            runCatching { engine?.stop() }
            runCatching { engine?.shutdown() }
            engine = null
            ready = null
        }
    }
}
