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

/** How a configured recognizer produces text. LOCAL is reserved for on-device ONNX models. */
@Serializable
enum class SpeechEngineType { CLOUD, SYSTEM, LOCAL }

/** Preferred microphone source for PCM speech capture (local and cloud recognizers). */
object SpeechInputDevices {
    const val AUTO = "auto"
    const val BUILTIN = "builtin"
    const val HEADSET = "headset"

    val all = listOf(AUTO, BUILTIN, HEADSET)

    fun normalize(raw: String?): String = when (raw?.trim()?.lowercase()) {
        BUILTIN -> BUILTIN
        HEADSET -> HEADSET
        else -> AUTO
    }
}

/** Wire protocol of a cloud recognizer; presets map onto exactly one of these. */
object SpeechProtocols {
    const val OPENAI = "openai"
    const val GEMINI = "gemini"
    const val DASHSCOPE = "dashscope"
    const val ELEVENLABS = "elevenlabs"
    const val DEEPGRAM = "deepgram"
    const val DEEPSEEK = "deepseek"
    const val VERCEL = "vercel"

    val all = setOf(OPENAI, GEMINI, DASHSCOPE, ELEVENLABS, DEEPGRAM, DEEPSEEK, VERCEL)
}

/**
 * One recognizer the user can select. [apiKey] is a secret and never leaves the device through
 * portable settings; native backups carry it separately in [NativeBackupSecrets].
 */
@Serializable
data class SpeechRecognitionConfig(
    override val id: String = UUID.randomUUID().toString(),
    val name: String,
    override val type: SpeechEngineType,
    override val protocol: String = SpeechProtocols.OPENAI,
    override val presetId: String = "",
    override val baseUrl: String = "",
    val model: String = "",
    override val apiKey: String = "",
    /** BCP-47 / ISO-639 hint; blank means automatic detection. */
    val language: String = "",
    /** Optional comma or newline separated terms that bias recognition. */
    val vocabulary: String = "",
    /** System engine only: ask Android for its on-device recognizer when available. */
    val preferOffline: Boolean = false,
    /** LOCAL only: download host id (see ModelDownloadSource); [presetId] holds the model id. */
    val downloadSource: String = "",
) : SpeechProfile {
    override fun toString() = "SpeechRecognitionConfig(type=$type)"
}

data class SpeechRecognitionSettings(
    val enabled: Boolean = false,
    val configs: List<SpeechRecognitionConfig> = emptyList(),
    val activeId: String = "",
    val inputDevice: String = SpeechInputDevices.AUTO,
) {
    /** The selected recognizer, falling back to the first one so a stale id never disables input. */
    val active: SpeechRecognitionConfig?
        get() = configs.firstOrNull { it.id == activeId } ?: configs.firstOrNull()

    /** The composer shows its microphone only when recognition is on and something can run. */
    val usable: Boolean get() = enabled && active != null
}

internal val SPEECH_RECOGNITION_ENABLED = booleanPreferencesKey("speech_recognition_enabled")
internal val SPEECH_RECOGNITION_CONFIGS_JSON = stringPreferencesKey("speech_recognition_configs_json")
internal val SPEECH_RECOGNITION_ACTIVE_ID = stringPreferencesKey("speech_recognition_active_id")
internal val SPEECH_RECOGNITION_INPUT_DEVICE = stringPreferencesKey("speech_recognition_input_device")

private val speechJson = Json { ignoreUnknownKeys = true }
private const val QWEN_LEGACY_BASE_URL = "https://dashscope.aliyuncs.com/compatible-mode/v1"
private const val QWEN_INTERNATIONAL_BASE_URL = "https://dashscope-intl.aliyuncs.com/compatible-mode/v1"

internal fun decodeSpeechConfigs(stored: String?): List<SpeechRecognitionConfig> {
    if (stored.isNullOrBlank()) return emptyList()
    return runCatching {
        speechJson.decodeFromString<List<SpeechRecognitionConfig>>(SecretCrypto.decrypt(stored))
    }.getOrDefault(emptyList()).map(::normalizeSpeechConfig)
}

internal fun normalizeSpeechConfig(config: SpeechRecognitionConfig): SpeechRecognitionConfig {
    val storedUrl = config.baseUrl.trim().trimEnd('/')
    return config.copy(
        protocol = config.protocol.takeIf { it in SpeechProtocols.all } ?: SpeechProtocols.OPENAI,
        baseUrl = if (config.presetId == "qwen" && storedUrl == QWEN_LEGACY_BASE_URL)
            QWEN_INTERNATIONAL_BASE_URL else storedUrl,
        model = config.model.trim(),
        language = config.language.trim(),
    )
}

/** Cross-device copy: no secrets, and no LOCAL entries because their model files stay on this device. */
internal fun SpeechRecognitionConfig.asPortableConfig(): SpeechRecognitionConfig? =
    takeIf { it.type != SpeechEngineType.LOCAL }?.copy(apiKey = "")

/** Publishes one preferences snapshot; every mutation is a single DataStore transaction. */
class SpeechRecognitionSettingsStore(private val dataStore: DataStore<Preferences>) {
    val settings: Flow<SpeechRecognitionSettings> = dataStore.data.map(::read)

    internal fun read(prefs: Preferences) = SpeechRecognitionSettings(
        enabled = prefs[SPEECH_RECOGNITION_ENABLED] ?: false,
        configs = decodeSpeechConfigs(prefs[SPEECH_RECOGNITION_CONFIGS_JSON]),
        activeId = prefs[SPEECH_RECOGNITION_ACTIVE_ID].orEmpty(),
        inputDevice = SpeechInputDevices.normalize(prefs[SPEECH_RECOGNITION_INPUT_DEVICE]),
    )

    suspend fun setEnabled(enabled: Boolean) {
        dataStore.edit { it[SPEECH_RECOGNITION_ENABLED] = enabled }
    }

    private val records = SpeechProfiles(
        dataStore, SPEECH_RECOGNITION_CONFIGS_JSON, SPEECH_RECOGNITION_ACTIVE_ID, SpeechRecognitionConfig.serializer(),
        ::normalizeSpeechConfig,
    ) { config, key -> config.copy(apiKey = key) }

    suspend fun setInputDevice(device: String) {
        dataStore.edit { it[SPEECH_RECOGNITION_INPUT_DEVICE] = SpeechInputDevices.normalize(device) }
    }

    internal val profiles: SpeechProfileEdits<SpeechRecognitionConfig> = records

    suspend fun snapshot(): SpeechRecognitionSettings = settings.first()

    internal suspend fun restore(
        obj: JsonObject?,
        replace: Boolean?,
        keys: SpeechKeys? = null,
        warnings: MutableList<String> = mutableListOf(),
    ) {
        records.restore(
            obj, replace, keys, SpeechRecognitionPortableSettings.CONFIGS_KEY,
            SpeechRecognitionPortableSettings.ACTIVE_KEY, warnings,
        ) { prefs ->
            val enabled = (obj?.get(SpeechRecognitionPortableSettings.ENABLED_KEY) as? JsonPrimitive)
                ?.takeIf { !it.isString }?.booleanOrNull
            if (enabled != null) prefs[SPEECH_RECOGNITION_ENABLED] = enabled
            else if (replace == true) prefs.remove(SPEECH_RECOGNITION_ENABLED)
            val device = (obj?.get(SpeechRecognitionPortableSettings.INPUT_DEVICE_KEY) as? JsonPrimitive)
                ?.takeIf { it.isString }?.content
            if (device != null) prefs[SPEECH_RECOGNITION_INPUT_DEVICE] = SpeechInputDevices.normalize(device)
            else if (replace == true) prefs.remove(SPEECH_RECOGNITION_INPUT_DEVICE)
        }
    }
}

/** Portable-settings bridge kept out of the archive file so that file stays inside its size budget. */
internal object SpeechRecognitionPortableSettings {
    const val ENABLED_KEY = "speechRecognitionEnabled"
    const val CONFIGS_KEY = "speechRecognitionConfigs"
    const val ACTIVE_KEY = "speechRecognitionActiveId"
    const val INPUT_DEVICE_KEY = "speechRecognitionInputDevice"

    private val listSerializer = ListSerializer(SpeechRecognitionConfig.serializer())

    fun export(current: SpeechRecognitionSettings): Map<String, JsonElement> {
        val portable = current.configs.mapNotNull { it.asPortableConfig() }
        val active = current.activeId.takeIf { id -> portable.any { it.id == id } }
        return mapOf(
            ENABLED_KEY to JsonPrimitive(current.enabled),
            CONFIGS_KEY to speechJson.encodeToJsonElement(listSerializer, portable),
            ACTIVE_KEY to (active?.let(::JsonPrimitive) ?: JsonNull),
            INPUT_DEVICE_KEY to JsonPrimitive(current.inputDevice),
        )
    }
}
