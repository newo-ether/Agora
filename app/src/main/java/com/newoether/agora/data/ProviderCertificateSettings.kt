package com.newoether.agora.data

import androidx.datastore.preferences.core.Preferences
import com.newoether.agora.api.ProviderDefaults
import com.newoether.agora.util.Constants
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Use the same canonical host as the network client. Never display credentials or a URL path. */
internal fun providerHttpsHost(url: String): String? =
    url.trim().toHttpUrlOrNull()?.takeIf {
        it.isHttps && it.username.isEmpty() && it.password.isEmpty()
    }?.host

private val json = Json { ignoreUnknownKeys = true }

internal data class ProviderCertificateApproval(val owner: String, val host: String)

private fun Preferences.owners(): Map<String, String> = runCatching {
    val custom = json.decodeFromString<List<CustomProviderConfig>>(this[CUSTOM_PROVIDERS_JSON] ?: "[]")
    val names = custom.groupingBy { it.name }.eachCount()
    val ids = custom.groupingBy { it.id }.eachCount()
    custom.filter {
        CustomProviderIdentityPolicy.isStableId(it.id) && names[it.name] == 1 && ids[it.id] == 1
    }.associate { it.name to it.id }
}.getOrDefault(emptyMap())

private fun Map<String, String>.owner(name: String): String? = when (name) {
    Constants.PROVIDER_CHATGPT, Constants.PROVIDER_DEEPSEEK_ACCOUNT, Constants.PROVIDER_OPENCODE_ACCOUNT -> null
    in BUILT_IN_REMOTE_PROVIDERS -> "builtin:$name"
    else -> get(name)?.let { "custom:$it" }
}

internal fun Preferences.effectiveApprovals(): Map<String, ProviderCertificateApproval> {
    if (this[TRUST_USER_CERTIFICATES] != true) return emptyMap()
    val owners = owners()
    val urls = runCatching {
        json.decodeFromString<Map<String, String>>(this[PROVIDER_BASE_URLS] ?: "{}")
    }.getOrElse { return emptyMap() }
    return buildMap {
        for (name in BUILT_IN_REMOTE_PROVIDERS + owners.keys) {
            val id = owners.owner(name) ?: continue
            val url = urls[name]?.takeIf { it.isNotBlank() } ?: ProviderDefaults.modelBaseUrl(name) ?: continue
            val host = providerHttpsHost(url) ?: continue
            put(name, ProviderCertificateApproval(id, host))
        }
    }
}
