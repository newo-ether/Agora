package com.newoether.agora.data

import androidx.datastore.preferences.core.edit
import com.newoether.agora.api.ProviderDefaults
import androidx.datastore.preferences.core.Preferences
import com.newoether.agora.api.ProviderUserCa
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.util.Constants
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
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

private fun Preferences.effectiveApprovals(): Map<String, ProviderCertificateApproval> {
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

internal val SettingsManager.providerCertificates
    get() = context.dataStore.data.map { it.effectiveApprovals() }.distinctUntilChanged()

internal fun SettingsRepository.userCaFor(name: String): ProviderUserCa? {
    val certificates = providerCertificates
    val grant = certificates.value[name] ?: return null
    return ProviderUserCa(grant.host) { certificates.value[name] == grant }
}

internal val SettingsManager.trustUserCertificates
    get() = context.dataStore.data.map { it[TRUST_USER_CERTIFICATES] == true }.distinctUntilChanged()

internal suspend fun SettingsManager.saveTrustUserCertificates(enabled: Boolean) {
    context.dataStore.edit {
        it.remove(PROVIDER_USER_CA_HOSTS)
        it[TRUST_USER_CERTIFICATES] = enabled
    }
}

internal val SettingsRepository.trustUserCertificates get() = settingsManager.trustUserCertificates

internal fun SettingsRepository.setTrustUserCertificates(enabled: Boolean) =
    scope.launch { settingsManager.saveTrustUserCertificates(enabled) }
