package com.newoether.agora.data

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Preserve the old presentation once, before any settings read or edit is admitted. */
internal val modelProviderNamesMigration = object : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        currentData[MODEL_PROVIDER_NAMES_JSON] == null

    override suspend fun migrate(currentData: Preferences): Preferences {
        if (!shouldMigrate(currentData)) return currentData
        val aliases = runCatching {
            Json.decodeFromString<Map<String, String>>(currentData[MODEL_ALIASES_JSON] ?: "{}")
        }.getOrDefault(emptyMap())
        return currentData.toMutablePreferences().apply {
            this[MODEL_PROVIDER_NAMES_JSON] = Json.encodeToString(
                aliases.filterValues(String::isNotBlank).mapValues { false },
            )
        }
    }

    override suspend fun cleanUp() = Unit
}
