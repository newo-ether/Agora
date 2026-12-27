package com.newoether.agora.data

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.util.Constants
import com.newoether.agora.util.SecretCrypto
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

internal val USE_DEEPSEEK_SEARCH_KEY = booleanPreferencesKey("web_search_use_deepseek_provider_key")
private val json = Json { ignoreUnknownKeys = true }

internal fun Preferences.modelApiKeys(json: Json): List<ApiKeyEntry> {
    val raw = SecretCrypto.decrypt(this[API_KEYS_JSON] ?: "[]")
    return try { json.decodeFromString<List<ApiKeyEntry>>(raw) } catch (_: Exception) { emptyList() }
}

internal fun Preferences.modelActiveKeyIds(json: Json): Map<String, String> =
    try { json.decodeFromString<Map<String, String>>(this[ACTIVE_API_KEY_IDS_JSON] ?: "{}") }
    catch (_: Exception) { emptyMap() }

private fun Preferences.deepSeekProviderKey(): String? {
    val provider = Constants.PROVIDER_DEEPSEEK
    val active = modelActiveKeyIds(json)[provider]
    val keys = modelApiKeys(json).filter { it.provider == provider }
    val entry = if (active == null) keys.singleOrNull() else keys.singleOrNull { it.id == active }
    return entry?.key?.trim()?.takeIf { it.isNotEmpty() }
}

/** Resolve in one DataStore snapshot. The dedicated search key remains encrypted and untouched. */
internal val SettingsManager.resolvedWebSearchKeys
    get() = context.dataStore.data.map { preferences ->
        val separate = decodeWebSearchApiKeys(preferences, json)
        if (preferences[USE_DEEPSEEK_SEARCH_KEY] != true) separate
        else preferences.deepSeekProviderKey()?.let { separate + ("deepseek" to it) } ?: (separate - "deepseek")
    }.distinctUntilChanged()

internal class WebSearchKeyEditor(
    val separate: Map<String, String> = emptyMap(),
    val useDeepSeek: Boolean = false,
    val hasDeepSeek: Boolean = false,
)

internal val SettingsRepository.webSearchKeyEditor
    get() = settingsManager.context.dataStore.data.map { preferences ->
        WebSearchKeyEditor(decodeWebSearchApiKeys(preferences, json),
            preferences[USE_DEEPSEEK_SEARCH_KEY] == true, preferences.deepSeekProviderKey() != null)
    }

internal suspend fun SettingsManager.saveUseDeepSeekSearchKey(use: Boolean) {
    context.dataStore.edit { it[USE_DEEPSEEK_SEARCH_KEY] = use }
}

internal fun SettingsRepository.setUseDeepSeekSearchKey(use: Boolean) =
    scope.launch { settingsManager.saveUseDeepSeekSearchKey(use) }
