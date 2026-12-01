package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** How readily the user's voice cuts off the assistant while it is speaking. */
enum class VoiceBargeInSensitivity(
    /**
     * dB the microphone frame must rise above the tracked noise floor (and above the modelled
     * residual echo) to count as the user, instead of the old Silero probability threshold. Lower
     * is more sensitive.
     */
    val playbackMarginDb: Float,
) {
    LOW(13f),
    MEDIUM(10f),
    HIGH(7f),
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

/** What plays while the assistant is getting ready to speak. */
enum class ThinkingSoundMode {
    /** Stay silent. */
    OFF,
    /** One short tone after [VoiceCallSettings.thinkingSoundDelayMs] without reply text. */
    CHIME,
    /** One spoken line after [VoiceCallSettings.thinkingSoundDelayMs] without reply text. */
    SENTENCE,
}

/**
 * Language of the spoken waiting line ([ThinkingSoundMode.SENTENCE]). [AUTO] keeps the resolution
 * every earlier build used: the recognizer's language, then the app language, then the device's.
 */
enum class ThinkingSoundLanguage(
    /** Tag the line set and its audio cache are keyed by; null resolves it at call time. */
    val languageTag: String?,
) {
    AUTO(null),
    CHINESE("zh-CN"),
    ENGLISH("en-US"),
}

/** Range the settings slider offers for [VoiceCallSettings.thinkingSoundDelayMs]. */
internal val THINKING_SOUND_DELAY_MS_RANGE = 200..2_000

/** Slider granularity inside [THINKING_SOUND_DELAY_MS_RANGE]. */
internal const val THINKING_SOUND_DELAY_MS_STEP = 100

/** Fresh installs wait this long; earlier builds hard-coded 800 ms here. */
internal const val DEFAULT_THINKING_SOUND_DELAY_MS = 1_500

data class VoiceCallSettings(
    val bargeInEnabled: Boolean = true,
    val bargeInSensitivity: VoiceBargeInSensitivity = VoiceBargeInSensitivity.MEDIUM,
    val endOfTurnDelay: VoiceEndOfTurnDelay = VoiceEndOfTurnDelay.BALANCED,
    val thinkingSound: ThinkingSoundMode = ThinkingSoundMode.SENTENCE,
    /** Wait before the thinking sound, shared by [ThinkingSoundMode.CHIME] and [ThinkingSoundMode.SENTENCE]. */
    val thinkingSoundDelayMs: Int = DEFAULT_THINKING_SOUND_DELAY_MS,
    /** Language of the spoken line. The tone carries no words, so only SENTENCE reads this. */
    val thinkingSoundLanguage: ThinkingSoundLanguage = ThinkingSoundLanguage.AUTO,
)

internal val VOICE_CALL_BARGE_IN_ENABLED = booleanPreferencesKey("voice_call_barge_in_enabled")
internal val VOICE_CALL_BARGE_IN_SENSITIVITY = stringPreferencesKey("voice_call_barge_in_sensitivity")
internal val VOICE_CALL_END_OF_TURN_DELAY = stringPreferencesKey("voice_call_end_of_turn_delay")
internal val VOICE_CALL_THINKING_SOUND = stringPreferencesKey("voice_call_thinking_sound")
internal val VOICE_CALL_THINKING_SOUND_DELAY_MS = intPreferencesKey("voice_call_thinking_sound_delay_ms")
internal val VOICE_CALL_THINKING_SOUND_LANGUAGE = stringPreferencesKey("voice_call_thinking_sound_language")

/** Legacy switches replaced by [VOICE_CALL_THINKING_SOUND]. Read for migration, never written. */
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
            thinkingSound = prefs[VOICE_CALL_THINKING_SOUND]
                ?.let { name -> ThinkingSoundMode.entries.firstOrNull { it.name == name } }
                ?: migrateThinkingSound(prefs, defaults.thinkingSound),
            // Clamped on read so a value written by another build can never stall or rush the tone.
            thinkingSoundDelayMs = (prefs[VOICE_CALL_THINKING_SOUND_DELAY_MS] ?: defaults.thinkingSoundDelayMs)
                .coerceIn(THINKING_SOUND_DELAY_MS_RANGE),
            // An unknown name (another build, a hand-edited file) keeps the automatic resolution.
            thinkingSoundLanguage = prefs[VOICE_CALL_THINKING_SOUND_LANGUAGE]
                ?.let { name -> ThinkingSoundLanguage.entries.firstOrNull { it.name == name } }
                ?: defaults.thinkingSoundLanguage,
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

    suspend fun setThinkingSound(value: ThinkingSoundMode) {
        dataStore.edit { it[VOICE_CALL_THINKING_SOUND] = value.name }
    }

    suspend fun setThinkingSoundDelayMs(value: Int) {
        dataStore.edit { it[VOICE_CALL_THINKING_SOUND_DELAY_MS] = value.coerceIn(THINKING_SOUND_DELAY_MS_RANGE) }
    }

    suspend fun setThinkingSoundLanguage(value: ThinkingSoundLanguage) {
        dataStore.edit { it[VOICE_CALL_THINKING_SOUND_LANGUAGE] = value.name }
    }
}

/**
 * Old installs stored two switches that were effectively exclusive: the chime stayed quiet while
 * the spoken filler was on. Filler therefore wins, and a lone chime means the chime mode. Neither
 * key present is a fresh install, which keeps the default.
 */
private fun migrateThinkingSound(prefs: Preferences, default: ThinkingSoundMode): ThinkingSoundMode {
    val legacyChime = prefs[VOICE_CALL_THINKING_CHIME]
    val legacyFiller = prefs[VOICE_CALL_THINKING_FILLER]
    if (legacyChime == null && legacyFiller == null) return default
    return when {
        legacyFiller == true -> ThinkingSoundMode.SENTENCE
        legacyChime == true -> ThinkingSoundMode.CHIME
        else -> ThinkingSoundMode.OFF
    }
}
