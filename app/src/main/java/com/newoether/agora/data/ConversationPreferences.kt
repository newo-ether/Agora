package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Per-conversation overrides share a record. A merge must read the durable base inside edit. */
internal class ConversationPreferences(
    private val store: DataStore<Preferences>,
    private val json: Json,
) {
    val values = store.data.map { prefs ->
        try {
            decode(prefs)
        } catch (_: IllegalArgumentException) {
            // Keep the legacy display fallback. A merge may never write this fallback to disk.
            emptyMap()
        }
    }

    private fun decode(prefs: Preferences) = json.decodeFromString<Map<String, ConversationSettings>>(
        prefs[CONVERSATION_SETTINGS_JSON] ?: "{}",
    ).mapValues { (_, settings) -> settings.normalizedServiceTier() }

    suspend fun save(id: String, settings: ConversationSettings?): Map<String, ConversationSettings> {
        var updated: Map<String, ConversationSettings> = emptyMap()
        store.edit { prefs ->
            val current = decode(prefs).toMutableMap()
            if (settings == null || settings.isAllNull()) current.remove(id)
            else current[id] = settings.normalizedServiceTier()
            updated = current
            prefs[CONVERSATION_SETTINGS_JSON] = json.encodeToString(current)
        }
        return updated
    }

    suspend fun applyImport(
        imported: Map<String, ConversationSettings>,
        replace: Boolean,
    ): Map<String, ConversationSettings> {
        var updated: Map<String, ConversationSettings> = emptyMap()
        store.edit { prefs ->
            updated = mergedOverrides(if (replace) emptyMap() else decode(prefs), imported)
            if (updated.isEmpty()) prefs.remove(CONVERSATION_SETTINGS_JSON)
            else prefs[CONVERSATION_SETTINGS_JSON] = json.encodeToString(updated)
        }
        return updated
    }
}

internal fun mergedOverrides(
    current: Map<String, ConversationSettings>,
    imported: Map<String, ConversationSettings>,
): Map<String, ConversationSettings> = (current - imported.keys + imported)
    .filterValues { !it.isAllNull() }
    .mapValues { (_, value) -> value.normalizedServiceTier() }
