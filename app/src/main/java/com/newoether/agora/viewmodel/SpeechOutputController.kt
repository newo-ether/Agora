package com.newoether.agora.viewmodel

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.compose.runtime.staticCompositionLocalOf
import com.newoether.agora.R
import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.TextToSpeechConfig
import com.newoether.agora.data.TextToSpeechSettings
import com.newoether.agora.data.TextToSpeechSettingsStore
import com.newoether.agora.data.TtsProtocols
import com.newoether.agora.speech.CloudTtsClient
import com.newoether.agora.speech.LatencyFillerAudio
import com.newoether.agora.speech.LocalTtsEngine
import com.newoether.agora.speech.LocalTtsModelStore
import com.newoether.agora.speech.PcmAudioPlayer
import com.newoether.agora.speech.SystemTtsEngine
import com.newoether.agora.speech.SystemTtsVoiceOption
import com.newoether.agora.speech.TtsTextPreprocessor
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** Assistant message TTS playback phase, bound to the active message id. */
sealed interface SpeechOutputState {
    data object Idle : SpeechOutputState
    data class Loading(val messageId: String) : SpeechOutputState
    data class Speaking(val messageId: String) : SpeechOutputState

    val activeMessageId: String?
        get() = when (this) {
            Idle -> null
            is Loading -> messageId
            is Speaking -> messageId
        }
}

/** Provides the process-scoped [SpeechOutputController] to assistant message action bars. */
val LocalSpeechOutput = staticCompositionLocalOf<SpeechOutputController?> { null }

/**
 * Text-to-speech settings plus the single active assistant playback session. Starting a new
 * message automatically stops any prior utterance so two messages never speak over each other.
 */
class SpeechOutputController internal constructor(
    context: Context,
    private val store: TextToSpeechSettingsStore,
    private val scope: CoroutineScope,
    private val emitSnackbar: (String) -> Unit,
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)

    /** On-device TTS model files; downloads outlive the settings page because they run on [scope]. */
    internal val localModels = LocalTtsModelStore(appContext, scope)
    internal val localEngine = LocalTtsEngine(localModels, scope)
    /** Filler-audio cache shared by the live call and the Voice Call settings page. */
    internal val fillerAudio = LatencyFillerAudio(appContext, localEngine, scope)
    internal val systemEngine = SystemTtsEngine(appContext)
    private var activePlayer: PcmAudioPlayer? = null

    /** True when TTS is turned on and its active synthesizer is actually ready to run. */
    fun isReady(
        currentSettings: TextToSpeechSettings = settings.value,
    ): Boolean {
        val active = currentSettings.takeIf { it.usable }?.active ?: return false
        return when (active.type) {
            SpeechEngineType.SYSTEM -> true
            SpeechEngineType.CLOUD -> active.baseUrl.isNotBlank()
            SpeechEngineType.LOCAL -> {
                val model = com.newoether.agora.speech.LocalTtsModels.byId(active.presetId)
                model != null && localModels.isInstalled(model)
            }
        }
    }

    val settings: StateFlow<TextToSpeechSettings> =
        store.settings.stateIn(scope, SharingStarted.Eagerly, TextToSpeechSettings())

    private val _state = MutableStateFlow<SpeechOutputState>(SpeechOutputState.Idle)
    val state: StateFlow<SpeechOutputState> = _state.asStateFlow()

    private var playJob: Job? = null
    private var activeAbort: AtomicBoolean? = null
    private var focusRequest: AudioFocusRequest? = null

    fun setEnabled(enabled: Boolean) {
        scope.launch {
            if (!enabled) stop()
            store.setEnabled(enabled)
        }
    }

    fun setActive(id: String) {
        scope.launch { store.setActive(id) }
    }

    fun upsert(config: TextToSpeechConfig) {
        scope.launch { store.upsert(config) }
    }

    fun delete(id: String) {
        scope.launch { store.delete(id) }
    }

    internal suspend fun listSystemVoices(): List<SystemTtsVoiceOption> = systemEngine.listVoices()

    /**
     * Toggles speech playback for [messageId]. Tapping the active message stops playback; tapping
     * a different message stops the current utterance and begins speaking the new one.
     */
    fun toggleSpeak(messageId: String, markdownText: String) {
        if (_state.value.activeMessageId == messageId) {
            stop()
            return
        }
        val currentSettings = settings.value
        val config = currentSettings.active
        if (!currentSettings.enabled || config == null) return
        speakWithConfig(messageId, config, markdownText)
    }

    /**
     * Toggles a settings preview utterance using an explicit [config], even when the global Read
     * Aloud switch is off or the user is testing an unsaved draft in the editor.
     */
    fun togglePreview(previewId: String, config: TextToSpeechConfig, text: String) {
        if (_state.value.activeMessageId == previewId) {
            stop()
            return
        }
        speakWithConfig(previewId, config, text)
    }

    private fun speakWithConfig(messageId: String, config: TextToSpeechConfig, markdownText: String) {
        val cleaned = TtsTextPreprocessor.prepareForSpeech(markdownText)
        if (cleaned.isBlank()) {
            emitSnackbar(appContext.getString(R.string.tts_nothing_to_speak))
            return
        }

        stop()

        val maxChars = when {
            config.type == SpeechEngineType.CLOUD && config.protocol == TtsProtocols.DASHSCOPE -> 450
            config.type == SpeechEngineType.LOCAL -> 220
            else -> 380
        }
        val chunks = TtsTextPreprocessor.splitIntoChunks(
            text = cleaned,
            maxChars = maxChars,
            firstChunkMaxChars = if (config.type == SpeechEngineType.LOCAL) 100 else 150,
        )
        if (chunks.isEmpty()) {
            emitSnackbar(appContext.getString(R.string.tts_nothing_to_speak))
            return
        }

        val aborted = AtomicBoolean(false)
        activeAbort = aborted
        _state.value = SpeechOutputState.Loading(messageId)
        requestAudioFocus()
        val player = PcmAudioPlayer(appContext)
        activePlayer = player
        player.reset()

        val job = scope.launch {
            try {
                val onFirstAudio: () -> Unit = {
                    // Synthesis calls back from its native worker. Publish only on the owner scope.
                    scope.launch {
                        if (activeAbort === aborted) _state.value = SpeechOutputState.Speaking(messageId)
                    }
                }
                when (config.type) {
                    SpeechEngineType.CLOUD -> {
                        CloudTtsClient.speak(config, chunks, player, aborted, onFirstAudio)
                        if (!aborted.get()) player.finishAndRelease()
                    }
                    SpeechEngineType.LOCAL -> {
                        localEngine.speak(config, chunks, player, aborted, onFirstAudio)
                        if (!aborted.get()) player.finishAndRelease()
                    }
                    SpeechEngineType.SYSTEM -> {
                        systemEngine.speak(config, chunks, aborted, onFirstAudio)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.e("SpeechOutput", "TTS failed", e)
                if (!aborted.get()) {
                    val detail = e.message?.take(160).orEmpty().ifBlank { e.javaClass.simpleName }
                    emitSnackbar(appContext.getString(R.string.tts_failed, detail))
                }
            } finally {
                player.stopNow()
                if (activeAbort === aborted) {
                    activePlayer = null
                    activeAbort = null
                    abandonAudioFocus()
                    if (_state.value.activeMessageId == messageId) {
                        _state.value = SpeechOutputState.Idle
                    }
                }
            }
        }
        playJob = job
    }

    /** Stops any in-flight synthesis or audio playback immediately. */
    fun stop() {
        activeAbort?.set(true)
        activeAbort = null
        playJob?.cancel()
        playJob = null
        activePlayer?.stopNow()
        activePlayer = null
        systemEngine.stop()
        abandonAudioFocus()
        _state.value = SpeechOutputState.Idle
    }

    fun releaseAll() {
        stop()
        systemEngine.shutdown()
        localEngine.releaseNow()
    }

    private fun requestAudioFocus() {
        val am = audioManager ?: return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .build()
        focusRequest = req
        runCatching { am.requestAudioFocus(req) }
    }

    private fun abandonAudioFocus() {
        val req = focusRequest ?: return
        focusRequest = null
        runCatching { audioManager?.abandonAudioFocusRequest(req) }
    }
}
