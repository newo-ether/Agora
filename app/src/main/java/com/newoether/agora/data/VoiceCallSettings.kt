package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** How readily the user's voice cuts off the assistant while it is speaking. */
enum class VoiceBargeInSensitivity(
    /** Silero VAD probability required to count a frame as speech during AI playback. */
    val playbackVadThreshold: Float,
) {
    LOW(0.88f),
    MEDIUM(0.78f),
    HIGH(0.66f),
}

/** How long Voice Chat waits after the user pauses before treating the turn as finished. */
enum class VoiceEndOfTurnDelay(
    /** Silence before Smart Turn is asked whether the utterance is complete. */
    val smartTurnSilenceMs: Long,
    /** Silence after which the turn ends even if Smart Turn says the user is mid-sentence. */
    val fallbackSilenceMs: Long,
) {
    FAST(350L, 1_100L),
    BALANCED(500L, 1_600L),
    PATIENT(800L, 2_400L),
}

data class VoiceCallSettings(
    val bargeInEnabled: Boolean = true,
    val bargeInSensitivity: VoiceBargeInSensitivity = VoiceBargeInSensitivity.MEDIUM,
    val endOfTurnDelay: VoiceEndOfTurnDelay = VoiceEndOfTurnDelay.BALANCED,
    val thinkingChime: Boolean = true,
    /** Speak one short line when the reply takes longer than 800 ms to start. */
    val thinkingFiller: Boolean = true,
)

internal val VOICE_CALL_BARGE_IN_ENABLED = booleanPreferencesKey("voice_call_barge_in_enabled")
internal val VOICE_CALL_BARGE_IN_SENSITIVITY = stringPreferencesKey("voice_call_barge_in_sensitivity")
internal val VOICE_CALL_END_OF_TURN_DELAY = stringPreferencesKey("voice_call_end_of_turn_delay")
internal val VOICE_CALL_THINKING_CHIME = booleanPreferencesKey("voice_call_thinking_chime")
internal val VOICE_CALL_THINKING_FILLER = booleanPreferencesKey("voice_call_thinking_filler")

class VoiceCallSettingsStore(private val dataStore: DataStore<Preferences>) {
    val settings: Flow<VoiceCallSettings> = dataStore.data.map { prefs ->
        val defaults = VoiceCallSettings()
        VoiceCallSettings(
            bargeInEnabled = prefs[VOICE_CALL_BARGE_IN_ENABLED] ?: defaults.bargeInEnabled,
            bargeInSensitivity = VoiceBargeInSensitivity.entries
                .firstOrNull { it.name == prefs[VOICE_CALL_BARGE_IN_SENSITIVITY] }
                ?: defaults.bargeInSensitivity,
            endOfTurnDelay = VoiceEndOfTurnDelay.entries
                .firstOrNull { it.name == prefs[VOICE_CALL_END_OF_TURN_DELAY] }
                ?: defaults.endOfTurnDelay,
            thinkingChime = prefs[VOICE_CALL_THINKING_CHIME] ?: defaults.thinkingChime,
            thinkingFiller = prefs[VOICE_CALL_THINKING_FILLER] ?: defaults.thinkingFiller,
        )
    }

    suspend fun setBargeInEnabled(enabled: Boolean) {
        dataStore.edit { it[VOICE_CALL_BARGE_IN_ENABLED] = enabled }
    }

    suspend fun setBargeInSensitivity(value: VoiceBargeInSensitivity) {
        dataStore.edit { it[VOICE_CALL_BARGE_IN_SENSITIVITY] = value.name }
    }

    suspend fun setEndOfTurnDelay(value: VoiceEndOfTurnDelay) {
        dataStore.edit { it[VOICE_CALL_END_OF_TURN_DELAY] = value.name }
    }

    suspend fun setThinkingChime(enabled: Boolean) {
        dataStore.edit { it[VOICE_CALL_THINKING_CHIME] = enabled }
    }

    suspend fun setThinkingFiller(enabled: Boolean) {
        dataStore.edit { it[VOICE_CALL_THINKING_FILLER] = enabled }
    }
}
