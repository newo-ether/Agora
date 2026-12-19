package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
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
import kotlinx.serialization.encodeToString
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
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val type: SpeechEngineType,
    val protocol: String = TtsProtocols.OPENAI,
    /** Cloud vendor preset id, or on-device model id when [type] is [SpeechEngineType.LOCAL]. */
    val presetId: String = "",
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String = "",
    /** Cloud voice name/id, system Android voice name, or local numeric speaker id. */
    val voice: String = "",
    /** Optional BCP-47 / ISO-639 hint; blank means auto/default. */
    val language: String = "",
    /** Playback speech rate clamped to [0.5, 2.0]. */
    val speed: Float = 1.0f,
    /** LOCAL only: download host id (see ModelDownloadSource). */
    val downloadSource: String = "",
)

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
    val settings: Flow<TextToSpeechSettings> = dataStore.data.map { prefs ->
        TextToSpeechSettings(
            enabled = prefs[TTS_ENABLED] ?: false,
            configs = decodeTtsConfigs(prefs[TTS_CONFIGS_JSON]),
            activeId = prefs[TTS_ACTIVE_ID].orEmpty(),
        )
    }

    suspend fun setEnabled(enabled: Boolean) {
        dataStore.edit { it[TTS_ENABLED] = enabled }
    }

    suspend fun setActive(id: String) {
        dataStore.edit { it[TTS_ACTIVE_ID] = id }
    }

    /** Inserts or replaces [config] by id. The first configured synthesizer becomes active. */
    suspend fun upsert(config: TextToSpeechConfig) {
        dataStore.edit { prefs ->
            val current = decodeTtsConfigs(prefs[TTS_CONFIGS_JSON])
            val normalized = normalizeTtsConfig(config)
            val index = current.indexOfFirst { it.id == normalized.id }
            val next = if (index >= 0) {
                current.toMutableList().apply { set(index, normalized) }
            } else {
                current + normalized
            }
            prefs.writeConfigs(next)
            val active = prefs[TTS_ACTIVE_ID].orEmpty()
            if (active.isEmpty() || next.none { it.id == active }) {
                prefs[TTS_ACTIVE_ID] = normalized.id
            }
        }
    }

    suspend fun delete(id: String) {
        dataStore.edit { prefs ->
            val next = decodeTtsConfigs(prefs[TTS_CONFIGS_JSON]).filterNot { it.id == id }
            prefs.writeConfigs(next)
            if (prefs[TTS_ACTIVE_ID] == id) {
                prefs[TTS_ACTIVE_ID] = next.firstOrNull()?.id.orEmpty()
            }
        }
    }

    suspend fun replaceAll(configs: List<TextToSpeechConfig>, activeId: String) {
        dataStore.edit { prefs ->
            val normalized = configs.map(::normalizeTtsConfig)
            prefs.writeConfigs(normalized)
            prefs[TTS_ACTIVE_ID] = activeId.takeIf { id -> normalized.any { it.id == id } }
                ?: normalized.firstOrNull()?.id.orEmpty()
        }
    }

    suspend fun snapshot(): TextToSpeechSettings = settings.first()

    private fun MutablePreferences.writeConfigs(configs: List<TextToSpeechConfig>) {
        this[TTS_CONFIGS_JSON] = SecretCrypto.encrypt(ttsJson.encodeToString(configs))
    }
}

/** Portable-settings bridge kept out of the archive file so that file stays inside its size budget. */
internal object TextToSpeechPortableSettings {
    const val ENABLED_KEY = "textToSpeechEnabled"
    const val CONFIGS_KEY = "textToSpeechConfigs"
    const val ACTIVE_KEY = "textToSpeechActiveId"

    private val listSerializer = ListSerializer(TextToSpeechConfig.serializer())

    suspend fun export(store: TextToSpeechSettingsStore): Map<String, JsonElement> {
        val current = store.snapshot()
        val portable = current.configs.mapNotNull { it.asPortableConfig() }
        val active = current.activeId.takeIf { id -> portable.any { it.id == id } }
        return mapOf(
            ENABLED_KEY to JsonPrimitive(current.enabled),
            CONFIGS_KEY to ttsJson.encodeToJsonElement(listSerializer, portable),
            ACTIVE_KEY to (active?.let(::JsonPrimitive) ?: JsonNull),
        )
    }

    /**
     * Restores only keys present in [obj]. [previous] is captured before a REPLACE reset so imported
     * configs keep the key of a same-id config; LOCAL configs survive because they are never exported.
     */
    suspend fun restore(
        obj: JsonObject,
        store: TextToSpeechSettingsStore,
        previous: TextToSpeechSettings,
        replace: Boolean,
    ) {
        (obj[ENABLED_KEY] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
            ?.let { store.setEnabled(it) }
        val element = obj[CONFIGS_KEY] ?: return
        val imported = runCatching { ttsJson.decodeFromJsonElement(listSerializer, element) }
            .getOrNull()
            ?.mapNotNull { it.asPortableConfig() }
            ?: return
        val previousById = previous.configs.associateBy { it.id }
        val restored = imported.map { it.copy(apiKey = previousById[it.id]?.apiKey.orEmpty()) }
        val local = previous.configs.filter { it.type == SpeechEngineType.LOCAL }
        val merged = if (replace) {
            local + restored
        } else {
            val byId = LinkedHashMap<String, TextToSpeechConfig>()
            previous.configs.forEach { byId[it.id] = it }
            restored.forEach { byId[it.id] = it }
            byId.values.toList()
        }
        val requested = (obj[ACTIVE_KEY] as? JsonPrimitive)
            ?.takeIf { it.isString }?.content
        val active = requested?.takeIf { id -> merged.any { it.id == id } }
            ?: previous.activeId.takeIf { id -> merged.any { it.id == id } }
            ?: merged.firstOrNull()?.id.orEmpty()
        store.replaceAll(merged, active)
    }

    fun clear(prefs: MutablePreferences) {
        prefs.remove(TTS_ENABLED)
        // LOCAL configs are device state; keep them while dropping portable entries.
        val local = decodeTtsConfigs(prefs[TTS_CONFIGS_JSON])
            .filter { it.type == SpeechEngineType.LOCAL }
        if (local.isEmpty()) {
            prefs.remove(TTS_CONFIGS_JSON)
            prefs.remove(TTS_ACTIVE_ID)
        } else {
            prefs[TTS_CONFIGS_JSON] = SecretCrypto.encrypt(ttsJson.encodeToString(local))
            if (local.none { it.id == prefs[TTS_ACTIVE_ID] }) {
                prefs[TTS_ACTIVE_ID] = local.first().id
            }
        }
    }

    /** Secrets for native backups, keyed by config id. */
    suspend fun captureSecrets(store: TextToSpeechSettingsStore): Map<String, String> =
        store.snapshot().configs.filter { it.apiKey.isNotBlank() }.associate { it.id to it.apiKey }

    suspend fun restoreSecrets(
        secrets: Map<String, String>,
        store: TextToSpeechSettingsStore,
        replace: Boolean,
    ): Int {
        val current = store.snapshot()
        val ids = current.configs.mapTo(mutableSetOf()) { it.id }
        val next = current.configs.map { config ->
            val imported = secrets[config.id]
            when {
                imported != null -> config.copy(apiKey = imported)
                replace -> config.copy(apiKey = "")
                else -> config
            }
        }
        if (next != current.configs) store.replaceAll(next, current.activeId)
        return secrets.keys.count { it !in ids }
    }
}
