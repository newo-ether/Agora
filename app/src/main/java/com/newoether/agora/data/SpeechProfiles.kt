package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.newoether.agora.api.ProviderDefaults
import com.newoether.agora.speech.SpeechCloudPresets
import com.newoether.agora.speech.TtsCloudPresets
import com.newoether.agora.util.SecretCrypto
import kotlinx.coroutines.flow.first
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Shared identity fields of a recognizer or synthesizer. The two catalogs never share keys. */
sealed interface SpeechProfile {
    val id: String
    val type: SpeechEngineType
    val baseUrl: String
    val protocol: String
    val presetId: String
    val apiKey: String
}

internal fun SpeechProfile.sameTarget(other: SpeechProfile): Boolean =
    type == other.type && protocol == other.protocol && baseUrl == other.baseUrl &&
        (type != SpeechEngineType.LOCAL || presetId == other.presetId)

internal fun String.speechBase() = trim().trimEnd('/')

/** Built-in vendors may use different official paths for chat, recognition and synthesis. */
internal fun ProviderConnections.speechKey(
    provider: String?,
    presetUrl: String,
    requestedUrl: String,
): ProviderEndpoint? {
    if (!readable || provider == null || requestedUrl.isBlank()) return null
    val name = listed.singleOrNull { it.equals(provider, ignoreCase = true) } ?: return null
    val source = endpoint(name)
    if (source.key.isBlank()) return null
    val configured = source.baseUrl?.speechBase()
    val default = ProviderDefaults.modelBaseUrl(name)?.speechBase()
    val allowed = if (source.custom == null && default != null && (configured == null || configured == default)) {
        presetUrl.speechBase()
    } else configured
    return source.takeIf { allowed == requestedUrl.speechBase() }
}

private fun ProviderConnections.speechKey(config: SpeechProfile): ProviderEndpoint? {
    if (config.type != SpeechEngineType.CLOUD) return null
    return when (config) {
        is SpeechRecognitionConfig -> SpeechCloudPresets.byId(config.presetId).let {
            if (it.protocol == config.protocol) speechKey(it.savedKeyProvider, it.baseUrl, config.baseUrl) else null
        }
        is TextToSpeechConfig -> TtsCloudPresets.byId(config.presetId).let {
            if (it.protocol == config.protocol) speechKey(it.savedKeyProvider, it.baseUrl, config.baseUrl) else null
        }
    }
}

internal class SpeechKeys(val values: Map<String, String>, val replace: Boolean)

internal class SpeechBackupKeys(secrets: NativeBackupSecrets, replace: Boolean) {
    val input = SpeechKeys(secrets.speechRecognitionApiKeys, replace)
    val output = SpeechKeys(secrets.textToSpeechApiKeys, replace)
}

internal class SpeechBackup(val input: SpeechRecognitionSettings, val output: TextToSpeechSettings) {
    companion object {
        suspend fun capture(sm: SettingsManager): SpeechBackup {
            val snapshot = sm.context.dataStore.data.first()
            return SpeechBackup(sm.speechRecognition.read(snapshot), sm.textToSpeech.read(snapshot))
        }
    }
}

internal fun List<SpeechProfile>.cloudKeys(): Map<String, String> =
    groupBy { it.id }.mapNotNull { (id, profiles) ->
        val profile = profiles.singleOrNull() ?: return@mapNotNull null
        if (id.isBlank() || profile.type != SpeechEngineType.CLOUD || profile.apiKey.isBlank()) return@mapNotNull null
        id to profile.apiKey
    }.toMap()

internal interface SpeechProfileEdits<T : SpeechProfile> {
    suspend fun select(expected: T): Boolean
    suspend fun save(expected: T?, config: T, source: ProviderEndpoint? = null): Boolean
    suspend fun remove(expected: T): Boolean
}

/** All comparisons use normalized records from the actual preferences transaction. */
internal class SpeechProfiles<T : SpeechProfile>(
    private val store: DataStore<Preferences>,
    private val configsKey: Preferences.Key<String>,
    private val activeKey: Preferences.Key<String>,
    private val serializer: KSerializer<T>,
    private val normalize: (T) -> T,
    private val withKey: (T, String) -> T,
) : SpeechProfileEdits<T> {
    private val json = Json { ignoreUnknownKeys = true }
    private val list = ListSerializer(serializer)

    private class Existing<T>(val records: List<T>, val raw: JsonArray)

    private fun read(prefs: Preferences): Existing<T> {
        val stored = prefs[configsKey]?.takeIf(String::isNotBlank) ?: return Existing(emptyList(), JsonArray(emptyList()))
        return try {
            val raw = json.parseToJsonElement(SecretCrypto.decrypt(stored)).jsonArray
            val records = json.decodeFromJsonElement(list, raw).map(normalize)
            require(records.all { it.id.isNotBlank() } && records.distinctBy { it.id }.size == records.size)
            Existing(records, raw)
        } catch (_: IllegalArgumentException) {
            error("Unreadable speech configuration")
        }
    }

    private fun write(prefs: MutablePreferences, old: Existing<T>, next: List<T>) {
        if (old.records == next) return
        if (next.isEmpty()) {
            prefs.remove(configsKey)
            return
        }
        val indices = old.records.indices.associateBy { old.records[it].id }
        val encoded = JsonArray(next.map { record ->
            val index = indices[record.id]
            val current = json.encodeToJsonElement(serializer, record).jsonObject
            if (index == null || !record.sameTarget(old.records[index])) return@map current
            if (record == old.records[index]) return@map old.raw[index]
            val previous = json.encodeToJsonElement(serializer, old.records[index]).jsonObject
            JsonObject((old.raw[index].jsonObject - previous.keys) + current)
        })
        prefs[configsKey] = SecretCrypto.encrypt(encoded.toString())
    }

    override suspend fun select(expected: T): Boolean {
        var accepted = false
        store.edit { prefs ->
            if (expected !in read(prefs).records) return@edit
            prefs[activeKey] = expected.id
            accepted = true
        }
        return accepted
    }

    override suspend fun save(expected: T?, config: T, source: ProviderEndpoint?): Boolean {
        val proposed = normalize(config)
        if (proposed.id.isBlank() || expected != null && expected.id != proposed.id) return false
        var accepted = false
        store.edit { prefs ->
            val old = read(prefs)
            val current = old.records.singleOrNull { it.id == proposed.id }
            if (current != expected) return@edit
            if (source != null) {
                val latest = prefs.providerConnections(json, strict = true).speechKey(proposed)
                if (latest != source || source.key != proposed.apiKey || !source.listed) return@edit
            }
            val next = if (current == null) old.records + proposed
                else old.records.map { if (it.id == proposed.id) proposed else it }
            write(prefs, old, next)
            if (old.records.none { it.id == prefs[activeKey] }) prefs[activeKey] = proposed.id
            accepted = true
        }
        return accepted
    }

    override suspend fun remove(expected: T): Boolean {
        var removed = false
        store.edit { prefs ->
            val old = read(prefs)
            if (expected !in old.records) return@edit
            val next = old.records - expected
            write(prefs, old, next)
            if (prefs[activeKey] == expected.id) prefs[activeKey] = next.firstOrNull()?.id.orEmpty()
            removed = true
        }
        return removed
    }

    /** A null settings decision leaves structure unchanged but still constrains secret imports. */
    suspend fun restore(
        settings: JsonObject?,
        replace: Boolean?,
        keys: SpeechKeys?,
        configsField: String,
        activeField: String,
        warnings: MutableList<String>,
        restoreOptions: (MutablePreferences) -> Unit,
    ) {
        val secrets = keys != null && (keys.replace || keys.values.isNotEmpty())
        if (replace == null && !secrets) return
        val raw = settings?.get(configsField)
        val imported = raw?.let { decodeArchive(it) }
        val requested = (settings?.get(activeField) as? JsonPrimitive)?.takeIf { it.isString }?.content
        val structure = replace == true || replace == false && raw != null
        store.edit { prefs ->
            if (replace != null) restoreOptions(prefs)
            if (!structure && !secrets) return@edit
            val old = read(prefs)
            val existing = old.records.associateBy { it.id }
            val result = old.records.filter { replace != true || it.type == SpeechEngineType.LOCAL }
                .associateByTo(linkedMapOf()) { it.id }
            var conflicts = 0
            if (structure) for ((id, incoming) in imported.orEmpty()) {
                if (incoming.type == SpeechEngineType.LOCAL) continue
                val previous = existing[id]
                val same = previous?.takeIf { it.sameTarget(incoming) }
                val importedKey = keys?.values?.get(id)
                if (previous?.type == SpeechEngineType.LOCAL ||
                    previous != null && previous.apiKey.isNotBlank() && same == null && keys?.replace != true &&
                    (incoming.type != SpeechEngineType.CLOUD || importedKey.isNullOrBlank())
                ) {
                    result[id] = checkNotNull(previous)
                    conflicts++
                } else {
                    result[id] = withKey(incoming, same?.apiKey.orEmpty())
                }
            }
            if (conflicts > 0) warnings += "kept $conflicts local binding(s) for $configsField"
            val unused = keys?.values?.keys?.toMutableSet()
            val next = result.values.map { record ->
                if (keys == null || record.type == SpeechEngineType.LOCAL) return@map record
                val value = keys.values[record.id]
                when {
                    value == null -> if (keys.replace) withKey(record, "") else record
                    record.type != SpeechEngineType.CLOUD -> record
                    imported != null && imported[record.id]?.sameTarget(record) != true -> record
                    else -> {
                        unused?.remove(record.id)
                        withKey(record, value)
                    }
                }
            }
            if (!unused.isNullOrEmpty()) {
                warnings += "ignored ${unused.size} credential(s) without a matching cloud endpoint for $configsField"
            }
            write(prefs, old, next)
            if (structure) {
                val previous = prefs[activeKey]
                val active = requested?.takeIf { result[it]?.type != SpeechEngineType.LOCAL && it in result }
                    ?: previous?.takeIf { it in result } ?: next.firstOrNull()?.id
                if (active == null) prefs.remove(activeKey) else prefs[activeKey] = active
            }
        }
    }

    private fun decodeArchive(element: JsonElement): Map<String, T> {
        val records = try {
            json.decodeFromJsonElement(list, element).map(normalize)
        } catch (_: IllegalArgumentException) {
            error("Invalid speech configuration in backup")
        }
        require(records.none { it.id.isBlank() } && records.distinctBy { it.id }.size == records.size) {
            "Ambiguous speech configuration in backup"
        }
        return records.associateBy { it.id }
    }
}
