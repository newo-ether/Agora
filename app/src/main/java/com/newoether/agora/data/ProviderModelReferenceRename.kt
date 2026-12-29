package com.newoether.agora.data

import androidx.datastore.preferences.core.MutablePreferences
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Renames a Provider's fetched catalog and every model reference that still spells the Provider by
 * name. A custom Provider's model IDs carry its stable ID, so those references stay untouched; only
 * "<providerName>:<model>" forms are remapped. Callers run this inside the same DataStore edit that
 * renames the Provider, so a rename can never strand the catalog or clear the model list.
 */
internal fun MutablePreferences.renameProviderModelReferences(
    json: Json,
    oldName: String,
    newName: String,
) {
    if (oldName == newName) return
    val migration = mapOf(oldName to newName)
    val remap: (String) -> String = { it.remapProviderReference(migration) }

    runCatching {
        json.decodeFromString<MutableMap<String, List<String>>>(this[AVAILABLE_MODELS_JSON] ?: "{}")
    }.getOrNull()?.let { catalogs ->
        catalogs.remove(oldName)?.let { catalogs[newName] = it }
        this[AVAILABLE_MODELS_JSON] = json.encodeToString(catalogs)
    }
    listOf(CUSTOM_MODELS, ENABLED_MODELS, IMAGE_TRANSCRIPTION_ENABLED_MODELS, SUBAGENT_ENABLED_MODELS)
        .forEach { key ->
            this[key]?.let { models -> this[key] = models.mapTo(linkedSetOf(), remap) }
        }
    listOf(
        SELECTED_MODEL,
        TITLE_GENERATION_MODEL,
        IMAGE_TRANSCRIPTION_MODEL,
        IMAGE_GEN_MODEL,
        CONTEXT_COMPACT_MODEL,
        SUBAGENT_RECOMMENDED_MODEL,
    ).forEach { key ->
        this[key]?.let { modelId -> this[key] = remap(modelId) }
    }
    runCatching { json.decodeFromString<Map<String, String>>(this[MODEL_ALIASES_JSON] ?: "{}") }
        .getOrNull()?.let { aliases ->
            this[MODEL_ALIASES_JSON] = json.encodeToString(remapModelPreferenceKeys(aliases, migration))
        }
    runCatching { json.decodeFromString<Map<String, Boolean>>(this[MODEL_PROVIDER_NAMES_JSON] ?: "{}") }
        .getOrNull()?.let { visibility ->
            this[MODEL_PROVIDER_NAMES_JSON] =
                json.encodeToString(remapModelPreferenceKeys(visibility, migration))
        }
    remapModelContexts(migration)
    // The catalog belongs to a different Provider key now, so the old fetch result is not evidence.
    remove(LAST_MODELS_FETCH_FINGERPRINT)
}

/** Remove only the display and context entries owned by this stable Provider namespace. */
internal fun MutablePreferences.removeProviderDisplayPreferences(json: Json, providerId: String) {
    val prefix = "$providerId:"
    val aliases = json.decodeFromString<MutableMap<String, String>>(this[MODEL_ALIASES_JSON] ?: "{}")
    if (aliases.keys.removeAll { it.startsWith(prefix) }) {
        this[MODEL_ALIASES_JSON] = json.encodeToString(aliases)
    }
    val visibility = json.decodeFromString<MutableMap<String, Boolean>>(this[MODEL_PROVIDER_NAMES_JSON] ?: "{}")
    writeModelContexts(readModelContexts().filterKeys { !it.startsWith(prefix) }, replace = true)
    visibility.keys.removeAll { it.startsWith(prefix) }
    this[MODEL_PROVIDER_NAMES_JSON] = json.encodeToString(visibility)
}
