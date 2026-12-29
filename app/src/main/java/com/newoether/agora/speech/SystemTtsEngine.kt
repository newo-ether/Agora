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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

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
    private val playback = Mutex()
    private val connection = SystemTtsConnection(
        create = { ready ->
            TextToSpeech(appContext) { status -> ready(status == TextToSpeech.SUCCESS) }
        },
        dispose = { tts ->
            runCatching { tts.stop() }
            runCatching { tts.shutdown() }
        },
    )

    /** Returns installed offline/online system voices sorted by locale and name. */
    suspend fun listVoices(): List<SystemTtsVoiceOption> = withContext(Dispatchers.Default) {
        runCatching {
            val tts = connection.obtain()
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
        }.getOrElse {
            if (it is CancellationException) throw it
            emptyList()
        }
    }

    suspend fun speak(
        config: TextToSpeechConfig,
        chunks: List<String>,
        aborted: AtomicBoolean,
        onFirstAudio: () -> Unit,
        communicationMode: Boolean = false,
        volume: Float = 1.0f,
    ) = playback.withLock {
        if (chunks.isEmpty() || aborted.get()) return@withLock
        val tts = connection.obtain()
        if (aborted.get()) return@withLock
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
        val finished = CompletableDeferred<Unit>()
        val listener = object : UtteranceProgressListener() {
            override fun onStart(id: String?) {
                if (id in idSet && finished.isActive && !aborted.get() && started.compareAndSet(false, true)) {
                    onFirstAudio()
                }
            }

            override fun onDone(id: String?) {
                if (id == lastId) finished.complete(Unit)
            }

            @Deprecated("Deprecated in Android API")
            override fun onError(id: String?) = fail(id, "System TTS synthesis error")

            override fun onError(id: String?, errorCode: Int) = fail(id, "System TTS error ($errorCode)")

            private fun fail(id: String?, message: String) {
                if (id !in idSet) return
                if (aborted.get()) finished.complete(Unit)
                else finished.completeExceptionally(TtsException(message))
            }

            override fun onStop(id: String?, interrupted: Boolean) {
                if (id in idSet) finished.complete(Unit)
            }
        }

        // A stop/error can synchronously cause another callback. Settle exactly once and
        // finish old cleanup before a new batch installs its listener on the same engine.
        var completed = false
        try {
            tts.setOnUtteranceProgressListener(listener)
            for (i in chunks.indices) {
                currentCoroutineContext().ensureActive()
                if (aborted.get()) return@withLock
                if (finished.isCompleted) break
                val queueMode = if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                if (tts.speak(chunks[i], queueMode, params, ids[i]) != TextToSpeech.SUCCESS) {
                    throw TtsException("System TTS rejected speech request")
                }
            }
            finished.await()
            completed = true
        } finally {
            finished.cancel()
            runCatching { tts.setOnUtteranceProgressListener(null) }
            if (!completed || aborted.get()) runCatching { tts.stop() }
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
        runCatching { connection.current()?.stop() }
    }

    fun shutdown() = connection.shutdown()
}

/** The platform may report status inline, from a binder thread, after shutdown, or never. */
internal class SystemTtsConnection<T : Any>(
    private val create: ((Boolean) -> Unit) -> T,
    private val dispose: (T) -> Unit,
) {
    private class Attempt<T>(val engine: T, val ready: CompletableDeferred<Boolean>) {
        var waiters = 0
        var connected = false
    }

    private val lock = Any()
    private var active: Attempt<T>? = null

    suspend fun obtain(): T {
        currentCoroutineContext().ensureActive()
        val attempt = synchronized(lock) {
            val current = active ?: run {
                val status = CompletableDeferred<Boolean>()
                val engine = create { success -> status.complete(success) }
                Attempt(engine, status).also { active = it }
            }
            current.waiters++
            current
        }
        try {
            val ready = withTimeoutOrNull(10_000L) { attempt.ready.await() }
            if (ready == null) attempt.ready.complete(false)
            return synchronized(lock) {
                if (active !== attempt || ready != true) {
                    throw TtsException("System TTS engine failed to initialize")
                }
                attempt.connected = true
                attempt.engine
            }
        } finally {
            val abandoned = synchronized(lock) {
                attempt.waiters--
                if (active === attempt && !attempt.connected && attempt.waiters == 0) {
                    active = null
                    attempt.engine
                } else null
            }
            if (abandoned != null) dispose(abandoned)
        }
    }

    fun current(): T? = synchronized(lock) { active?.takeIf { it.connected }?.engine }

    fun shutdown() {
        val previous = synchronized(lock) { active.also { active = null } } ?: return
        previous.ready.complete(false)
        dispose(previous.engine)
    }
}
