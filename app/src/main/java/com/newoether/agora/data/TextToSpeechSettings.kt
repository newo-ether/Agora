package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.newoether.agora.util.SecretCrypto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.util.UUID

/** Wire protocol of a cloud TTS synthesizer; presets map onto exactly one of these. */
object TtsProtocols {
    const val OPENAI = "openai"
    const val GEMINI = "gemini"
    const val DEEPSEEK = "deepseek"
    const val DASHSCOPE = "dashscope"
    const val ELEVENLABS = "elevenlabs"

    val all = setOf(OPENAI, GEMINI, DEEPSEEK, DASHSCOPE, ELEVENLABS)
}

/**
 * One synthesizer the user can select. [apiKey] is a secret and never leaves the device through
 * portable settings; native backups carry it separately in [NativeBackupSecrets].
 */
@Serializable
data class TextToSpeechConfig(
    override val id: String = UUID.randomUUID().toString(),
    val name: String,
    override val type: SpeechEngineType,
    override val protocol: String = TtsProtocols.OPENAI,
    /** Cloud vendor preset id, or on-device model id when [type] is [SpeechEngineType.LOCAL]. */
    override val presetId: String = "",
    override val baseUrl: String = "",
    val model: String = "",
    override val apiKey: String = "",
    /** Cloud voice name/id, system Android voice name, or local numeric speaker id. */
    val voice: String = "",
    /** Optional BCP-47 / ISO-639 hint; blank means auto/default. */
    val language: String = "",
    /** Playback speech rate clamped to [0.5, 2.0]. */
    val speed: Float = 1.0f,
    /** LOCAL only: download host id (see ModelDownloadSource). */
    val downloadSource: String = "",
) : SpeechProfile {
    override fun toString() = "TextToSpeechConfig(type=$type)"
}

data class TextToSpeechSettings(
    val enabled: Boolean = false,
    val configs: List<TextToSpeechConfig> = emptyList(),
    val activeId: String = "",
) {
    /** The selected synthesizer, falling back to the first one so a stale id never disables playback. */
    val active: TextToSpeechConfig?
        get() = configs.firstOrNull { it.id == activeId } ?: configs.firstOrNull()

    /** Assistant messages show the speaker button only when TTS is on and something can run. */
    val usable: Boolean get() = enabled && active != null
}

internal val TTS_ENABLED = booleanPreferencesKey("text_to_speech_enabled")
internal val TTS_CONFIGS_JSON = stringPreferencesKey("text_to_speech_configs_json")
internal val TTS_ACTIVE_ID = stringPreferencesKey("text_to_speech_active_id")

private val ttsJson = Json { ignoreUnknownKeys = true }

internal fun decodeTtsConfigs(stored: String?): List<TextToSpeechConfig> {
    if (stored.isNullOrBlank()) return emptyList()
    return runCatching {
        ttsJson.decodeFromString<List<TextToSpeechConfig>>(SecretCrypto.decrypt(stored))
    }.getOrDefault(emptyList()).map(::normalizeTtsConfig)
}

internal fun normalizeTtsConfig(config: TextToSpeechConfig): TextToSpeechConfig {
    val cleanSpeed = config.speed.takeIf { it.isFinite() }?.coerceIn(0.5f, 2.0f) ?: 1.0f
    return config.copy(
        protocol = config.protocol.takeIf { it in TtsProtocols.all } ?: TtsProtocols.OPENAI,
        baseUrl = config.baseUrl.trim().trimEnd('/'),
        model = config.model.trim(),
        voice = config.voice.trim(),
        language = config.language.trim(),
        speed = cleanSpeed,
    )
}

/** Cross-device copy: no secrets, and no LOCAL entries because their model files stay on this device. */
internal fun TextToSpeechConfig.asPortableConfig(): TextToSpeechConfig? =
    takeIf { it.type != SpeechEngineType.LOCAL }?.copy(apiKey = "")

/** Publishes one preferences snapshot; every mutation is a single DataStore transaction. */
class TextToSpeechSettingsStore(private val dataStore: DataStore<Preferences>) {
    val settings: Flow<TextToSpeechSettings> = dataStore.data.map(::read)

    internal fun read(prefs: Preferences) = TextToSpeechSettings(
        enabled = prefs[TTS_ENABLED] ?: false,
        configs = decodeTtsConfigs(prefs[TTS_CONFIGS_JSON]),
        activeId = prefs[TTS_ACTIVE_ID].orEmpty(),
    )

    suspend fun setEnabled(enabled: Boolean) {
        dataStore.edit { it[TTS_ENABLED] = enabled }
    }

    private val records = SpeechProfiles(
        dataStore, TTS_CONFIGS_JSON, TTS_ACTIVE_ID, TextToSpeechConfig.serializer(),
        ::normalizeTtsConfig,
    ) { config, key -> config.copy(apiKey = key) }

    internal val profiles: SpeechProfileEdits<TextToSpeechConfig> = records

    suspend fun snapshot(): TextToSpeechSettings = settings.first()

    internal suspend fun restore(
        obj: JsonObject?,
        replace: Boolean?,
        keys: SpeechKeys? = null,
        warnings: MutableList<String> = mutableListOf(),
    ) {
        records.restore(
            obj, replace, keys, TextToSpeechPortableSettings.CONFIGS_KEY,
            TextToSpeechPortableSettings.ACTIVE_KEY, warnings,
        ) { prefs ->
            val enabled = (obj?.get(TextToSpeechPortableSettings.ENABLED_KEY) as? JsonPrimitive)
                ?.takeIf { !it.isString }?.booleanOrNull
            if (enabled != null) prefs[TTS_ENABLED] = enabled
            else if (replace == true) prefs.remove(TTS_ENABLED)
        }
    }
}

/** Portable-settings bridge kept out of the archive file so that file stays inside its size budget. */
internal object TextToSpeechPortableSettings {
    const val ENABLED_KEY = "textToSpeechEnabled"
    const val CONFIGS_KEY = "textToSpeechConfigs"
    const val ACTIVE_KEY = "textToSpeechActiveId"

    private val listSerializer = ListSerializer(TextToSpeechConfig.serializer())

    fun export(current: TextToSpeechSettings): Map<String, JsonElement> {
        val portable = current.configs.mapNotNull { it.asPortableConfig() }
        val active = current.activeId.takeIf { id -> portable.any { it.id == id } }
        return mapOf(
            ENABLED_KEY to JsonPrimitive(current.enabled),
            CONFIGS_KEY to ttsJson.encodeToJsonElement(listSerializer, portable),
            ACTIVE_KEY to (active?.let(::JsonPrimitive) ?: JsonNull),
        )
    }
}
