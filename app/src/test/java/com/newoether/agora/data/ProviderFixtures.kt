package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Explicitly seed historical or inconsistent on-disk data, bypassing the interactive editor. */
internal suspend fun DataStore<Preferences>.seedCustomProviders(providers: List<CustomProviderConfig>) {
    val normalized = CustomProviderIdentityPolicy.normalize(
        providers,
        newId = { provider -> CustomProviderIdentityPolicy.legacyId(provider.name) },
    )
    edit { it[CUSTOM_PROVIDERS_JSON] = Json.encodeToString(normalized.providers) }
}

internal suspend fun DataStore<Preferences>.seedKeys(keys: List<ApiKeyEntry>) {
    edit { it.writeProviderKeys(keys, Json) }
}

internal suspend fun DataStore<Preferences>.seedSelection(provider: String, id: String) {
    edit { it[ACTIVE_API_KEY_IDS_JSON] = Json.encodeToString(mapOf(provider to id)) }
}

internal suspend fun DataStore<Preferences>.seedAddress(provider: String, url: String) {
    edit {
        val previous = Json.decodeFromString<Map<String, String>>(it[PROVIDER_BASE_URLS] ?: "{}")
        it[PROVIDER_BASE_URLS] = Json.encodeToString(previous + (provider to url))
    }
}

internal suspend fun DataStore<Preferences>.seedCatalog(provider: String, models: List<String>) {
    edit { it[AVAILABLE_MODELS_JSON] = Json.encodeToString(mapOf(provider to models)) }
}
