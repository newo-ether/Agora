package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.newoether.agora.util.SecretCrypto
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class WebSearchConfiguration(prefs: Preferences) {
    val enabled = prefs[WEB_SEARCH_ENABLED] ?: true
    val provider = normalizeWebSearchProvider(prefs[WEB_SEARCH_PROVIDER])
    val numResults = prefs[WEB_SEARCH_NUM_RESULTS] ?: 5
    val baseUrl = prefs[WEB_SEARCH_BASE_URL].orEmpty()
}

internal class WebSearchPreferences(
    private val store: DataStore<Preferences>,
    private val json: Json,
) {
    val configuration = store.data.map(::WebSearchConfiguration)

    suspend fun saveSettings(
        enabled: Boolean? = null,
        provider: String? = null,
        numResults: Int? = null,
        baseUrl: String? = null,
    ) {
        if (enabled == null && provider == null && numResults == null && baseUrl == null) return
        store.edit { prefs ->
            enabled?.let { prefs[WEB_SEARCH_ENABLED] = it }
            provider?.let { prefs[WEB_SEARCH_PROVIDER] = normalizeWebSearchProvider(it) }
            numResults?.let { prefs[WEB_SEARCH_NUM_RESULTS] = it.coerceIn(1, 10) }
            baseUrl?.let { prefs[WEB_SEARCH_BASE_URL] = it }
        }
    }

    suspend fun saveAddress(expected: String, edited: String) {
        store.edit { prefs ->
            if (prefs[WEB_SEARCH_BASE_URL].orEmpty() == expected) prefs[WEB_SEARCH_BASE_URL] = edited
        }
    }

    // Recompute authorization only when a relevant input changes, always from one revision.
    private fun keyInputs(editor: Boolean) = store.data.distinctUntilChanged { old, new ->
        old[WEB_SEARCH_API_KEYS_JSON] == new[WEB_SEARCH_API_KEYS_JSON] &&
            old[USE_DEEPSEEK_SEARCH_KEY] == new[USE_DEEPSEEK_SEARCH_KEY] &&
            ((!editor && new[USE_DEEPSEEK_SEARCH_KEY] != true) ||
                (old[PROVIDER_BASE_URLS] == new[PROVIDER_BASE_URLS] &&
                    old[ACTIVE_API_KEY_IDS_JSON] == new[ACTIVE_API_KEY_IDS_JSON] &&
                    old[API_KEYS_JSON] == new[API_KEYS_JSON]))
    }

    val resolvedKeys = keyInputs(editor = false).map { prefs ->
        val separate = prefs.dedicatedSearchKeys(json).orEmpty()
        if (prefs[USE_DEEPSEEK_SEARCH_KEY] != true) separate
        else prefs.deepSeekSearchKey(json)?.let { separate + ("deepseek" to it) } ?: (separate - "deepseek")
    }.distinctUntilChanged()

    val keyEditor by lazy {
        keyInputs(editor = true).map { prefs ->
            val separate = prefs.dedicatedSearchKeys(json)
            WebSearchKeyEditor(
                separate.orEmpty(), prefs[USE_DEEPSEEK_SEARCH_KEY] == true,
                prefs.deepSeekSearchKey(json) != null, readable = separate != null,
            )
        }
    }

    suspend fun saveUseDeepSeekSearchKey(use: Boolean) {
        store.edit { it[USE_DEEPSEEK_SEARCH_KEY] = use }
    }

    suspend fun captureKeys(): Map<String, String> = checkNotNull(store.data.first().dedicatedSearchKeys(json)) {
        "Cannot read Web Search credentials"
    }

    suspend fun restoreKeys(keys: Map<String, String>, replace: Boolean): Boolean {
        if (!replace && keys.isEmpty()) return true
        var readable = true
        store.edit { prefs ->
            val previous = if (replace) emptyMap() else prefs.dedicatedSearchKeys(json)
            if (previous == null) {
                readable = false
                return@edit
            }
            val merged = (previous + keys).filterValues(String::isNotBlank)
            if (merged.isEmpty()) prefs.remove(WEB_SEARCH_API_KEYS_JSON)
            else prefs[WEB_SEARCH_API_KEYS_JSON] = SecretCrypto.encrypt(json.encodeToString(merged))
        }
        return readable
    }

    suspend fun saveWebSearchApiKey(provider: String, apiKey: String) {
        require(provider in WEB_SEARCH_PROVIDERS)
        restoreKeys(mapOf(provider to apiKey), replace = false)
    }
}
