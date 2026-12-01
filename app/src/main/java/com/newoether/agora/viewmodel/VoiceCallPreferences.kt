package com.newoether.agora.viewmodel

import com.newoether.agora.data.ThinkingSoundLanguage
import com.newoether.agora.data.ThinkingSoundMode
import com.newoether.agora.data.VoiceBargeInSensitivity
import com.newoether.agora.data.VoiceCallSettings
import com.newoether.agora.data.VoiceCallSettingsStore
import com.newoether.agora.data.VoiceEndOfTurnDelay
import com.newoether.agora.speech.LatencyFillerAudio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Voice Call tuning shared by the settings page and the live [VoiceChatController]. */
class VoiceCallPreferences internal constructor(
    private val store: VoiceCallSettingsStore,
    private val scope: CoroutineScope,
) {
    val settings: StateFlow<VoiceCallSettings> =
        store.settings.stateIn(scope, SharingStarted.Eagerly, VoiceCallSettings())

    fun setBargeInEnabled(enabled: Boolean) {
        scope.launch { store.setBargeInEnabled(enabled) }
    }

    fun setBargeInSensitivity(value: VoiceBargeInSensitivity) {
        scope.launch { store.setBargeInSensitivity(value) }
    }

    fun setEndOfTurnDelay(value: VoiceEndOfTurnDelay) {
        scope.launch { store.setEndOfTurnDelay(value) }
    }

    fun setThinkingSound(value: ThinkingSoundMode) {
        scope.launch { store.setThinkingSound(value) }
    }

    fun setThinkingSoundDelayMs(value: Int) {
        scope.launch { store.setThinkingSoundDelayMs(value) }
    }

    fun setThinkingSoundLanguage(value: ThinkingSoundLanguage) {
        scope.launch { store.setThinkingSoundLanguage(value) }
    }

    /**
     * Language tag the spoken waiting line plays in: the setting when it names a language, otherwise
     * the recognizer, app language and device order. The settings page and the live call must agree,
     * because the page pre-generates exactly the files the call looks up.
     */
    fun waitingLineLanguageTag(recognitionLanguage: String?, appLanguage: String?): String =
        LatencyFillerAudio.resolveLanguageTag(
            settings.value.thinkingSoundLanguage,
            recognitionLanguage,
            appLanguage,
        )
}
