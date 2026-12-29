package com.newoether.agora.data

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import com.newoether.agora.api.ModelServiceUrls
import com.newoether.agora.util.Constants
import com.newoether.agora.util.SecretCrypto
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal val USE_DEEPSEEK_SEARCH_KEY = booleanPreferencesKey("web_search_use_deepseek_provider_key")

internal class WebSearchKeyEditor(
    val separate: Map<String, String> = emptyMap(),
    val useDeepSeek: Boolean = false,
    val hasDeepSeek: Boolean = false,
    val readable: Boolean = false,
)

/** A missing table is empty. Damaged data must survive unrelated edits and cannot be backed up as empty. */
internal fun Preferences.dedicatedSearchKeys(json: Json): Map<String, String>? {
    val stored = this[WEB_SEARCH_API_KEYS_JSON] ?: return emptyMap()
    return try {
        json.decodeFromString<Map<String, String>>(SecretCrypto.decrypt(stored))
    } catch (_: IllegalArgumentException) {
        // A serialization exception can include an excerpt of the decrypted record.
        null
    }
}

private val standaloneBases by lazy {
    setOf(ModelServiceUrls.DEEPSEEK.toHttpUrl(), "${ModelServiceUrls.DEEPSEEK}/v1".toHttpUrl())
}

/** The standalone Search API must never receive a model key configured for a relay. */
internal fun Preferences.deepSeekSearchKey(json: Json): String? {
    val provider = Constants.PROVIDER_DEEPSEEK
    return try {
        val address = json.decodeFromString<Map<String, String>>(this[PROVIDER_BASE_URLS] ?: "{}")[provider]
        if (!address.isNullOrBlank() && address.trim().trimEnd('/').toHttpUrlOrNull() !in standaloneBases) return null
        val ids = json.decodeFromString<Map<String, String>>(this[ACTIVE_API_KEY_IDS_JSON] ?: "{}")
        val keys = json.decodeFromString<List<ApiKeyEntry>>(SecretCrypto.decrypt(this[API_KEYS_JSON] ?: return null))
        val selected = if (provider in ids) ProviderCredentials(keys, ids).activeKey(provider)
            else keys.singleOrNull { it.provider == provider }?.key
        selected?.trim()?.takeIf(String::isNotEmpty)
    } catch (_: IllegalArgumentException) {
        // Missing and unreadable selection data have different authority.
        null
    }
}
