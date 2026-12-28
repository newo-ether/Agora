package com.newoether.agora.data

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Null edit preserves a concurrent value. An edit with null tokens explicitly restores Automatic. */
data class ModelContextEdit(val tokens: Int?) {
    init {
        require(tokens == null || tokens in ModelContextDefaults.validTokens)
    }
}

internal fun Preferences.readModelContexts(): Map<String, Int> = runCatching {
    Json.decodeFromString<Map<String, Int>>(this[MODEL_CONTEXT_WINDOWS_JSON] ?: "{}")
        .filter { (id, tokens) -> id.isNotBlank() && tokens in ModelContextDefaults.validTokens }
}.getOrDefault(emptyMap())

/** Update from the active DataStore transaction, as for aliases and provider visibility. */
internal fun MutablePreferences.writeModelContexts(values: Map<String, Int>, replace: Boolean) {
    val valid = values.filter { (id, tokens) -> id.isNotBlank() && tokens in ModelContextDefaults.validTokens }
    val updated = if (replace) valid else readModelContexts() + valid
    if (updated.isEmpty()) remove(MODEL_CONTEXT_WINDOWS_JSON)
    else this[MODEL_CONTEXT_WINDOWS_JSON] = Json.encodeToString(updated)
}

internal fun MutablePreferences.editModelContext(
    oldId: String,
    nextId: String?,
    edit: ModelContextEdit?,
) {
    if (oldId == nextId && edit == null) return
    val values = readModelContexts().toMutableMap()
    val previous = values.remove(oldId)
    if (nextId != null) {
        val value = if (edit != null) edit.tokens else previous
        if (value != null) values[nextId] = value
        else if (edit != null) values.remove(nextId)
    }
    writeModelContexts(values, replace = true)
}

internal fun MutablePreferences.remapModelContexts(
    migrations: Map<String, String>,
    knownModelReferences: Collection<String>? = null,
    activeProviderIds: Set<String> = emptySet(),
) {
    val stored = readModelContexts()
    if (stored.isEmpty()) return
    val remapped = remapModelPreferenceKeys(stored, migrations)
    val updated = if (knownModelReferences == null) remapped else {
        repairOrphanedCustomProviderPreferenceKeys(remapped, knownModelReferences, activeProviderIds)
    }
    if (updated != stored) writeModelContexts(updated, replace = true)
}
