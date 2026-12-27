package com.newoether.agora.data

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import com.newoether.agora.api.ProviderUserCa
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.util.Constants
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Use the same canonical host as the network client. Never display credentials or a URL path. */
internal fun providerHttpsHost(url: String): String? =
    url.trim().toHttpUrlOrNull()?.takeIf {
        it.isHttps && it.username.isEmpty() && it.password.isEmpty()
    }?.host

private val json = Json { ignoreUnknownKeys = true }

internal data class ProviderCertificateApproval(val owner: String, val host: String)

private fun Preferences.approvals(): Map<String, String> =
    this[PROVIDER_USER_CA_HOSTS]?.let { raw ->
        runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrNull()
    }.orEmpty()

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
    val saved = approvals()
    if (saved.isEmpty()) return emptyMap()
    val owners = owners()
    val urls = runCatching {
        json.decodeFromString<Map<String, String>>(this[PROVIDER_BASE_URLS] ?: "{}")
    }.getOrElse { return emptyMap() }
    return buildMap {
        urls.forEach { (name, url) ->
            val id = owners.owner(name) ?: return@forEach
            val host = saved[id] ?: return@forEach
            if (host == providerHttpsHost(url)) put(name, ProviderCertificateApproval(id, host))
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

private fun MutablePreferences.writeApprovals(values: Map<String, String>) {
    if (values.isEmpty()) remove(PROVIDER_USER_CA_HOSTS)
    else this[PROVIDER_USER_CA_HOSTS] = json.encodeToString(values)
}

/** Called inside the same transaction as the editor or Provider removal. */
internal fun MutablePreferences.setProviderCertificate(name: String, approvedHost: String?) {
    val owner = owners().owner(name) ?: return
    val updated = approvals().toMutableMap()
    if (approvedHost == null) updated.remove(owner) else updated[owner] = approvedHost
    writeApprovals(updated)
}

/** Non-editor URL changes and portable imports can revoke grants, never create them. */
internal fun MutablePreferences.retainCurrentCertificates() {
    if (this[PROVIDER_USER_CA_HOSTS] == null) return
    writeApprovals(effectiveApprovals().values.associate { it.owner to it.host })
}
