package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class WebSearchPreferences(
    private val store: DataStore<Preferences>,
    private val json: Json,
) {
    val webSearchEnabled: Flow<Boolean> = store.data.map { it[WEB_SEARCH_ENABLED] ?: true }

    suspend fun saveWebSearchEnabled(enabled: Boolean) {
        store.edit { it[WEB_SEARCH_ENABLED] = enabled }
    }

    val webSearchProvider: Flow<String> = store.data.map {
        normalizeWebSearchProvider(it[WEB_SEARCH_PROVIDER])
    }

    suspend fun saveWebSearchProvider(provider: String) {
        store.edit { it[WEB_SEARCH_PROVIDER] = normalizeWebSearchProvider(provider) }
    }

    val webSearchApiKeys: Flow<Map<String, String>> = store.data.map { preferences ->
        decodeWebSearchApiKeys(preferences, json)
    }

    suspend fun saveWebSearchApiKeys(keys: Map<String, String>) {
        val nonBlank = keys.filterValues { it.isNotBlank() }
        store.edit { prefs ->
            if (nonBlank.isEmpty()) {
                prefs.remove(WEB_SEARCH_API_KEYS_JSON)
            } else {
                prefs[WEB_SEARCH_API_KEYS_JSON] =
                    com.newoether.agora.util.SecretCrypto.encrypt(json.encodeToString(nonBlank))
            }
        }
    }

    val webSearchNumResults: Flow<Int> = store.data.map { it[WEB_SEARCH_NUM_RESULTS] ?: 5 }

    suspend fun saveWebSearchNumResults(n: Int) {
        store.edit { it[WEB_SEARCH_NUM_RESULTS] = n.coerceIn(1, 10) }
    }

    val webSearchBaseUrl: Flow<String> = store.data.map { it[WEB_SEARCH_BASE_URL] ?: "" }

    suspend fun saveWebSearchBaseUrl(url: String) {
        store.edit { it[WEB_SEARCH_BASE_URL] = url }
    }

    suspend fun saveWebSearchApiKey(provider: String, apiKey: String) {
        store.edit { prefs ->
            val current = com.newoether.agora.util.SecretCrypto.decrypt(prefs[WEB_SEARCH_API_KEYS_JSON] ?: "{}")
            val map = try { json.decodeFromString<MutableMap<String, String>>(current) } catch (e: Exception) { mutableMapOf() }
            if (apiKey.isBlank()) map.remove(provider) else map[provider] = apiKey
            prefs[WEB_SEARCH_API_KEYS_JSON] = com.newoether.agora.util.SecretCrypto.encrypt(json.encodeToString(map))
        }
    }
}
