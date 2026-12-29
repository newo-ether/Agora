package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.newoether.agora.util.Constants
import com.newoether.agora.util.SecretCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal fun MutablePreferences.markProviderCredentialChange() {
    this[PROVIDER_CREDENTIAL_REVISION] = java.util.UUID.randomUUID().toString()
}

internal data class ModelDiscoveryPlan(val names: List<String>, val fingerprint: String, val changed: Boolean)

/** Everything needed to decide if a discovery result is still for the same endpoint. */
internal data class ProviderEndpoint(
    val name: String,
    val custom: CustomProviderConfig?,
    val baseUrl: String?,
    val activeId: String?,
    val key: String,
    val approval: ProviderCertificateApproval?,
    val listed: Boolean,
) {
    override fun toString() = "ProviderEndpoint(redacted)"
}

internal data class ProviderRequestDefaults(
    val responsesApi: Boolean = false,
    val promptCache: Boolean = true,
    val cacheTtl: String = "1h",
)

/** A single persisted revision. The registry never pairs a new URL with an older active key. */
internal data class ProviderConnections(
    val custom: List<CustomProviderConfig>,
    val urls: Map<String, String>,
    val credentials: ProviderCredentials,
    val approvals: Map<String, ProviderCertificateApproval>,
    val resolutions: Map<String, CustomEndpointResolution>,
    val listed: List<String>,
    val available: Map<String, List<String>> = emptyMap(),
    val defaults: ProviderRequestDefaults = ProviderRequestDefaults(),
    val readable: Boolean = true,
) {
    companion object {
        val Unavailable = ProviderConnections(
            emptyList(), emptyMap(), ProviderCredentials(), emptyMap(), emptyMap(), emptyList(), readable = false,
        )
    }

    fun endpoint(name: String) = ProviderEndpoint(
        name, custom.singleOrNull { it.name == name }, urls[name]?.takeIf(String::isNotBlank),
        credentials.activeIds[name], credentials.activeKey(name).orEmpty(), approvals[name], name in listed,
    )

    override fun toString() = "ProviderConnections(redacted)"
}

internal fun Preferences.providerConnections(
    json: Json,
    strict: Boolean,
    includeCredentials: Boolean = true,
): ProviderConnections {
    // An unreadable credential file cannot be treated as an intentional sign-out.
    // A damaged URL table must never redirect an existing key to a default endpoint.
    fun <T> decode(fallback: T, read: () -> T): T = try {
        read()
    } catch (error: IllegalArgumentException) {
        if (strict) throw error
        fallback
    }
    val custom = CustomProviderNamePolicy.sanitize(
        decode(emptyList<CustomProviderConfig>()) { json.decodeFromString(this[CUSTOM_PROVIDERS_JSON] ?: "[]") },
    ).accepted
    val urls = json.decodeFromString<Map<String, String>>(this[PROVIDER_BASE_URLS] ?: "{}")
    val order = storedProviderList(json)
    // A settings-only export needs key owners solely to derive pre-list installations.
    val credentials = if (!includeCredentials && order != null) ProviderCredentials() else decode(ProviderCredentials()) {
        ProviderCredentials(
            json.decodeFromString(SecretCrypto.decrypt(this[API_KEYS_JSON] ?: "[]")),
            if (includeCredentials) json.decodeFromString(this[ACTIVE_API_KEY_IDS_JSON] ?: "{}") else emptyMap(),
        )
    }
    val legacy = if (order == null) legacyConfiguredBuiltIns(credentials.keys.mapTo(hashSetOf()) { it.provider }, urls)
        else emptySet()
    return ProviderConnections(
        custom, urls, if (includeCredentials) credentials else ProviderCredentials(), effectiveApprovals(),
        decode(emptyMap<String, CustomEndpointResolution>()) {
            json.decodeFromString(this[CUSTOM_ENDPOINT_RESOLUTIONS_JSON] ?: "{}")
        },
        resolveProviderList(order, custom.map { it.name }, legacy),
        defaults = ProviderRequestDefaults(
            responsesApi = this[OPENAI_RESPONSES_API_ENABLED] ?: false,
            promptCache = this[ANTHROPIC_CACHE_ENABLED] ?: true,
            cacheTtl = if (this[ANTHROPIC_CACHE_TTL] == "5m") "5m" else "1h",
        ),
    )
}

/**
 * Discovery crosses a network suspension. Only the persisted endpoint that was probed may
 * publish its models and effective URL. A user edit always wins over a late network response.
 */
internal class ProviderCatalogStore(private val data: DataStore<Preferences>, private val json: Json) {
    val archive by lazy { ProviderArchiveStore(data, json) }
    val trustUserCertificates = data.data.map { it[TRUST_USER_CERTIFICATES] == true }.distinctUntilChanged()

    suspend fun saveTrustUserCertificates(enabled: Boolean) {
        data.edit {
            it.remove(PROVIDER_USER_CA_HOSTS)
            it[TRUST_USER_CERTIFICATES] = enabled
        }
    }

    suspend fun read(): ProviderConnections = withContext(Dispatchers.Default) {
        val prefs = data.data.first()
        val available = try { prefs.catalog() } catch (_: IllegalArgumentException) { emptyMap() }
        prefs.providerConnections(json, strict = false).copy(available = available)
    }

    // A damaged endpoint record must not deconfigure a healthy catalog or permanently end
    // observation. Skip decryption for unrelated preference updates.
    private val connectionKeys = listOf(
        CUSTOM_PROVIDERS_JSON, PROVIDER_BASE_URLS, API_KEYS_JSON, ACTIVE_API_KEY_IDS_JSON,
        PROVIDER_LIST_JSON, TRUST_USER_CERTIFICATES, CUSTOM_ENDPOINT_RESOLUTIONS_JSON,
        OPENAI_RESPONSES_API_ENABLED, ANTHROPIC_CACHE_ENABLED, ANTHROPIC_CACHE_TTL,
    )
    val changes = data.data.distinctUntilChanged { old, new ->
        connectionKeys.all { old[it] == new[it] }
    }.map { prefs ->
        try { prefs.providerConnections(json, strict = true) } catch (_: IllegalArgumentException) { null }
    }

    suspend fun publish(
        expected: ProviderEndpoint,
        models: List<String>,
        resolution: CustomEndpointResolution? = null,
        stillCurrent: () -> Boolean,
    ): Boolean {
        var applied = false
        data.edit { prefs ->
            val connections = prefs.providerConnections(json, strict = true)
            if (connections.endpoint(expected.name) != expected || !stillCurrent()) return@edit
            if (!expected.listed || (expected.custom == null && expected.name !in BUILT_IN_REMOTE_PROVIDERS)) return@edit
            if (resolution != null) {
                check(resolution.protocol == expected.custom?.protocol && resolution.configuredBaseUrl == expected.baseUrl)
                prefs[CUSTOM_ENDPOINT_RESOLUTIONS_JSON] = json.encodeToString(
                    connections.resolutions + (expected.name to resolution),
                )
            }
            val catalog = prefs.catalog()
            if (models.isNotEmpty() || !catalog[expected.name].isNullOrEmpty()) {
                val updated = catalog + (expected.name to models)
                prefs[AVAILABLE_MODELS_JSON] = json.encodeToString(updated)
                if (models.isEmpty()) prefs.keepAvailable(updated)
            }
            applied = true
        }
        return applied
    }

    /** Persist only a digest of public metadata and an opaque local revision, never a key digest. */
    suspend fun plan(): ModelDiscoveryPlan = withContext(Dispatchers.Default) {
        val prefs = data.data.first()
        val current = prefs.providerConnections(json, strict = false)
        val metadata = current.listed.sorted().map { name ->
            val target = current.endpoint(name)
            listOf(name, target.custom?.id, target.custom?.protocol?.wireValue, target.baseUrl,
                target.activeId, target.approval?.host)
        }
        val value = json.encodeToString(metadata) + prefs[PROVIDER_CREDENTIAL_REVISION].orEmpty()
        val fingerprint = java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).toHexString()
        ModelDiscoveryPlan(current.listed, fingerprint, fingerprint != prefs[LAST_MODELS_FETCH_FINGERPRINT])
    }

    suspend fun recordAttempt(plan: ModelDiscoveryPlan) {
        data.edit { it[LAST_MODELS_FETCH_FINGERPRINT] = plan.fingerprint }
    }

    suspend fun reconcileEnabled() {
        data.edit { it.keepAvailable(it.catalog()) }
    }

    private fun Preferences.catalog(): Map<String, List<String>> =
        json.decodeFromString(this[AVAILABLE_MODELS_JSON] ?: "{}")

    private fun MutablePreferences.keepAvailable(catalog: Map<String, List<String>>) {
        val known = catalog.values.flatten().toSet() + this[CUSTOM_MODELS].orEmpty()
        val enabled = this[ENABLED_MODELS].orEmpty().intersect(known)
        replaceEnabledModels(enabled, selectFallback = true)
    }
}

internal fun MutablePreferences.replaceEnabledModels(models: Set<String>, selectFallback: Boolean) {
    this[ENABLED_MODELS] = models
    if (this[SUBAGENT_RECOMMENDED_MODEL] !in models.intersect(this[SUBAGENT_ENABLED_MODELS].orEmpty())) {
        remove(SUBAGENT_RECOMMENDED_MODEL)
    }
    if (selectFallback && (this[SELECTED_MODEL] ?: Constants.EXAMPLE_MODEL_ID) !in models) {
        this[SELECTED_MODEL] = models.firstOrNull().orEmpty()
    }
}