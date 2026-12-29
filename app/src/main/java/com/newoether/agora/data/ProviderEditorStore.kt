package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import com.newoether.agora.util.Constants
import com.newoether.agora.util.SecretCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Only resolve the active entry owned by the requested Provider in this exact snapshot. */
internal data class ProviderCredentials(
    val keys: List<ApiKeyEntry> = emptyList(),
    val activeIds: Map<String, String> = emptyMap(),
) {
    fun activeKey(provider: String): String? {
        val active = activeIds[provider] ?: return null
        return keys.singleOrNull { it.provider == provider && it.id == active }?.key
    }

    override fun toString() = "ProviderCredentials(redacted)"
}

/**
 * Explicit-save draft of one remote Provider detail page.
 *
 * Fields that do not apply to the edited Provider carry its current stored value and are written
 * back unchanged. [apiKeys] is the complete ordered key list for this Provider only.
 */
data class ProviderEditorDraft(
    val name: String,
    val baseUrl: String,
    val protocol: CustomEndpointProtocol?,
    val responsesApiEnabled: Boolean,
    val cacheEnabled: Boolean,
    val cacheTtl: String,
    val apiKeys: List<ApiKeyEntry>,
    val activeKeyId: String?,
    val providerId: String? = null,
) {
    override fun toString() = "ProviderEditorDraft(redacted)"
}

enum class ProviderEditorCommitResult { SAVED, NAME_CONFLICT, URL_REQUIRED, MISSING, FAILED }

/**
 * Draft for the Add Provider editor. Prompt cache starts enabled, matching
 * [CustomProviderConfig.anthropicCacheEnabled]'s own default so a created Provider does not
 * silently lose caching compared with a decoded config.
 */
fun newProviderEditorDraft(cacheTtl: String): ProviderEditorDraft = ProviderEditorDraft(
    name = "",
    baseUrl = "",
    protocol = CustomEndpointProtocol.OPENAI,
    responsesApiEnabled = false,
    cacheEnabled = true,
    cacheTtl = cacheTtl,
    apiKeys = emptyList(),
    activeKeyId = null,
)

/** The welcome form edits one connection. Never inherit an unrelated inactive key. */
internal data class WelcomeProvider(
    val name: String,
    val custom: CustomProviderConfig? = null,
    val url: String? = null,
    val activeId: String? = null,
    val entry: ApiKeyEntry? = null,
    val listed: Boolean = false,
    val readable: Boolean = true,
) {
    override fun toString() = "WelcomeProvider(redacted)"
}

internal fun ProviderConnections.welcome(name: String): WelcomeProvider {
    val id = credentials.activeIds[name]
    val own = credentials.keys.filter { it.provider == name }
    val entry = if (id == null) own.firstOrNull() else own.singleOrNull { it.id == id }
    return WelcomeProvider(name, custom.singleOrNull { it.name == name }, urls[name], id, entry, name in listed, readable)
}

internal data class WelcomeSave(val result: ProviderEditorCommitResult, val saved: WelcomeProvider?)

internal fun MutablePreferences.writeProviderKeys(keys: List<ApiKeyEntry>, json: Json) {
    val previous = this[API_KEYS_JSON]
    val encoded = SecretCrypto.encrypt(json.encodeToString(keys))
    check(previous == null || !SecretCrypto.isEncrypted(previous) || SecretCrypto.isEncrypted(encoded))
    this[API_KEYS_JSON] = encoded
    markProviderCredentialChange()
}

/** Commits a Provider editor draft as one DataStore edit, so readers never see a partial save. */
internal class ProviderEditorStore(
    private val dataStore: DataStore<Preferences>,
    private val json: Json,
    private val providerList: ProviderListStore,
) {
    // Validate and prepare a private copy. Any refused edit, including one that fails during
    // the final credential write, leaves the original record and its membership untouched.
    private suspend fun transact(edit: MutablePreferences.() -> ProviderEditorCommitResult): ProviderEditorCommitResult {
        var result = ProviderEditorCommitResult.FAILED
        try {
            dataStore.updateData { current ->
                val next = current.toMutablePreferences()
                result = next.edit()
                if (result == ProviderEditorCommitResult.SAVED) next.toPreferences() else current
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return ProviderEditorCommitResult.FAILED
        }
        return result
    }

    suspend fun commit(start: ProviderEditorDraft, draft: ProviderEditorDraft) =
        transact { apply(start.name, draft, start) }

    suspend fun create(draft: ProviderEditorDraft) = transact { createInPlace(draft) }

    /** A blank key never deletes other keys. Return the committed version for back navigation. */
    suspend fun onboard(
        expected: WelcomeProvider,
        url: String?,
        key: String?,
        protocol: CustomEndpointProtocol?,
    ): WelcomeSave {
        var saved: WelcomeProvider? = null
        val result = transact {
            val name = expected.name
            val membershipOnly = protocol == null && key.isNullOrBlank() && url.isNullOrBlank()
            if (membershipOnly) {
                if (name !in BUILT_IN_REMOTE_PROVIDERS) return@transact ProviderEditorCommitResult.MISSING
                providerList.addBuiltInInPlace(this, name)
                return@transact ProviderEditorCommitResult.SAVED
            }
            val current = providerConnections(json, strict = true)
            val initial = current.welcome(name)
            if (initial.custom != expected.custom) return@transact ProviderEditorCommitResult.MISSING
            if (initial != expected) return@transact ProviderEditorCommitResult.FAILED
            if (protocol != null) {
                val customs = customConfigurations()
                val existing = initial.custom
                if (existing == null) {
                    if (CustomProviderNamePolicy.hasConflict(name, customs.map { it.name })) {
                        return@transact ProviderEditorCommitResult.NAME_CONFLICT
                    }
                    if (url.isNullOrBlank()) return@transact ProviderEditorCommitResult.URL_REQUIRED
                    val created = CustomProviderConfig(name, protocol, id = CustomProviderIdentityPolicy.newId())
                    this[CUSTOM_PROVIDERS_JSON] = json.encodeToString(customs + created)
                } else if (!url.isNullOrBlank() && protocol != existing.protocol) {
                    this[CUSTOM_PROVIDERS_JSON] = json.encodeToString(
                        customs.map { if (it == existing) it.copy(protocol = protocol) else it },
                    )
                }
            } else {
                if (name !in BUILT_IN_REMOTE_PROVIDERS) return@transact ProviderEditorCommitResult.MISSING
                providerList.addBuiltInInPlace(this, name)
            }
            if (!url.isNullOrBlank() && (url != initial.url || protocol != initial.custom?.protocol)) {
                this[PROVIDER_BASE_URLS] = json.encodeToString(current.urls + (name to url))
                changeResolution(name, null)
            }
            if (!key.isNullOrBlank()) {
                val credentials = current.credentials
                val previous = initial.entry
                val entry = previous?.copy(key = key) ?: ApiKeyEntry(name = name, key = key, provider = name)
                if (previous == null) {
                    writeProviderKeys(credentials.keys + entry, json)
                } else if (previous != entry) {
                    check(credentials.keys.count { it.provider == name && it.id == previous.id } == 1)
                    writeProviderKeys(credentials.keys.map { if (it == previous) entry else it }, json)
                }
                if (initial.activeId != entry.id) {
                    this[ACTIVE_API_KEY_IDS_JSON] = json.encodeToString(credentials.activeIds + (name to entry.id))
                }
            }
            saved = providerConnections(json, strict = true).welcome(name)
            ProviderEditorCommitResult.SAVED
        }
        return WelcomeSave(result, saved.takeIf { result == ProviderEditorCommitResult.SAVED })
    }

    /** Rename just the selected identity. Legacy entries without an explicit URL are valid here. */
    suspend fun rename(expected: CustomProviderConfig, newName: String) = transact {
        val customs = customConfigurations()
        val name = expected.name
        if (!CustomProviderNamePolicy.isAllowed(name) || customs.singleOrNull { it.name == name } != expected) {
            return@transact ProviderEditorCommitResult.MISSING
        }
        if (CustomProviderNamePolicy.hasConflict(newName, customs.map { it.name }, currentName = name)) {
            return@transact ProviderEditorCommitResult.NAME_CONFLICT
        }
        if (name == newName) return@transact ProviderEditorCommitResult.SAVED
        this[CUSTOM_PROVIDERS_JSON] = json.encodeToString(
            customs.map { if (it == expected) it.copy(name = newName) else it },
        )
        changeResolution(name, newName)
        moveMapEntry(PROVIDER_BASE_URLS, name, newName)
        val keys = storedKeys()
        if (keys.any { it.provider == name }) {
            writeProviderKeys(keys.map { if (it.provider == name) it.copy(provider = newName) else it }, json)
        }
        moveMapEntry(ACTIVE_API_KEY_IDS_JSON, name, newName)
        renameProviderModelReferences(json, name, newName)
        providerList.renameInPlace(this, name, newName)
        ProviderEditorCommitResult.SAVED
    }

    suspend fun delete(expected: CustomProviderConfig) = transact {
        val customs = customConfigurations()
        val name = expected.name
        if (!CustomProviderNamePolicy.isAllowed(name) || customs.singleOrNull { it.name == name } != expected) {
            return@transact ProviderEditorCommitResult.MISSING
        }
        this[CUSTOM_PROVIDERS_JSON] = json.encodeToString(customs - expected)
        changeResolution(name, null)
        val catalogs = json.decodeFromString<Map<String, List<String>>>(this[AVAILABLE_MODELS_JSON] ?: "{}")
        this[AVAILABLE_MODELS_JSON] = json.encodeToString(catalogs - name)
        val prefix = expected.providerId + ":"
        for (field in listOf(CUSTOM_MODELS, ENABLED_MODELS)) {
            this[field] = this[field].orEmpty().filterNotTo(linkedSetOf()) { it.startsWith(prefix) }
        }
        if (this[SUBAGENT_RECOMMENDED_MODEL] !in this[ENABLED_MODELS].orEmpty().intersect(this[SUBAGENT_ENABLED_MODELS].orEmpty())) {
            remove(SUBAGENT_RECOMMENDED_MODEL)
        }
        removeProviderDisplayPreferences(json, expected.providerId)
        moveMapEntry(PROVIDER_BASE_URLS, name, null)
        val keys = storedKeys()
        if (keys.any { it.provider == name }) writeProviderKeys(keys.filterNot { it.provider == name }, json)
        moveMapEntry(ACTIVE_API_KEY_IDS_JSON, name, null)
        this[PROVIDER_LIST_JSON]?.let { raw ->
            this[PROVIDER_LIST_JSON] = json.encodeToString(json.decodeFromString<List<String>>(raw) - name)
        }
        remove(LAST_MODELS_FETCH_FINGERPRINT)
        ProviderEditorCommitResult.SAVED
    }

    private fun Preferences.customConfigurations(): List<CustomProviderConfig> =
        json.decodeFromString(this[CUSTOM_PROVIDERS_JSON] ?: "[]")

    private fun Preferences.storedKeys(): List<ApiKeyEntry> =
        json.decodeFromString(SecretCrypto.decrypt(this[API_KEYS_JSON] ?: "[]"))

    private fun MutablePreferences.moveMapEntry(field: Preferences.Key<String>, old: String, new: String?) {
        val entries = decodeMap(field)
        val value = entries.remove(old) ?: return
        if (new != null) entries[new] = value
        this[field] = json.encodeToString(entries)
    }

    private fun MutablePreferences.changeResolution(old: String, new: String?) {
        val raw = this[CUSTOM_ENDPOINT_RESOLUTIONS_JSON] ?: return
        val entries = json.decodeFromString<MutableMap<String, CustomEndpointResolution>>(raw)
        val value = entries.remove(old) ?: return
        if (new != null) entries[new] = value
        this[CUSTOM_ENDPOINT_RESOLUTIONS_JSON] = json.encodeToString(entries)
    }

    private fun MutablePreferences.createInPlace(draft: ProviderEditorDraft): ProviderEditorCommitResult {
        val name = draft.name.trim()
        val customs = runCatching {
            json.decodeFromString<List<CustomProviderConfig>>(this[CUSTOM_PROVIDERS_JSON] ?: "[]")
        }.getOrNull() ?: return ProviderEditorCommitResult.FAILED
        if (CustomProviderNamePolicy.hasConflict(name, customs.map { it.name })) {
            return ProviderEditorCommitResult.NAME_CONFLICT
        }
        if (draft.baseUrl.isBlank()) return ProviderEditorCommitResult.URL_REQUIRED
        val created = CustomProviderConfig(
            name = name,
            protocol = draft.protocol ?: CustomEndpointProtocol.OPENAI,
            id = CustomProviderIdentityPolicy.newId(),
        )
        this[CUSTOM_PROVIDERS_JSON] = json.encodeToString(customs + created)
        // The config now exists, so the ordinary commit owns the URL, keys, cache fields and the
        // materialized Provider list for this name.
        return apply(name, draft.copy(name = name))
    }

    private fun MutablePreferences.apply(
        originalName: String,
        draft: ProviderEditorDraft,
        start: ProviderEditorDraft? = null,
    ): ProviderEditorCommitResult {
        val isBuiltIn = originalName in BUILT_IN_REMOTE_PROVIDERS
        val customs = runCatching {
            json.decodeFromString<List<CustomProviderConfig>>(this[CUSTOM_PROVIDERS_JSON] ?: "[]")
        }.getOrNull() ?: return ProviderEditorCommitResult.FAILED
        val custom = customs.singleOrNull { it.name == originalName }
        if ((!isBuiltIn && custom == null) || (isBuiltIn && custom != null)) return ProviderEditorCommitResult.MISSING
        if (start != null && custom?.providerId != start.providerId) return ProviderEditorCommitResult.MISSING
        val newName = if (custom != null) draft.name.trim() else originalName
        if (
            custom != null && CustomProviderNamePolicy.hasConflict(
                name = newName,
                existingNames = customs.map { it.name },
                currentName = originalName,
            )
        ) return ProviderEditorCommitResult.NAME_CONFLICT
        val url = draft.baseUrl.trim()
        if (custom != null && url.isBlank()) return ProviderEditorCommitResult.URL_REQUIRED
        if (draft.cacheTtl != "5m" && draft.cacheTtl != "1h") return ProviderEditorCommitResult.FAILED
        // Undecodable keys are never overwritten: failing closed keeps the encrypted blob intact.
        val allKeys = this[API_KEYS_JSON]?.let { raw ->
            runCatching {
                json.decodeFromString<List<ApiKeyEntry>>(SecretCrypto.decrypt(raw))
            }.getOrNull() ?: return ProviderEditorCommitResult.FAILED
        }.orEmpty()

        val urls = decodeMap(PROVIDER_BASE_URLS)
        val activeIds = decodeMap(ACTIVE_API_KEY_IDS_JSON)
        val previousUrl = urls.remove(originalName).orEmpty()
        if (start != null) {
            // Compare only this editor's original fields. Concurrent saves for other Providers
            // survive and unrelated cache defaults cannot invalidate this draft.
            if (start.baseUrl != previousUrl || start.apiKeys != allKeys.filter { it.provider == originalName } ||
                start.activeKeyId != activeIds[originalName] || start.protocol != custom?.protocol
            ) return ProviderEditorCommitResult.FAILED
            if (custom != null || originalName == Constants.PROVIDER_OPENAI) {
                val responses = custom?.responsesApiEnabled ?: this[OPENAI_RESPONSES_API_ENABLED] ?: false
                if (start.responsesApiEnabled != responses) return ProviderEditorCommitResult.FAILED
            }
            if (custom != null || originalName == Constants.PROVIDER_ANTHROPIC) {
                val enabled = custom?.anthropicCacheEnabled ?: this[ANTHROPIC_CACHE_ENABLED] ?: true
                val ttl = custom?.anthropicCacheTtl ?: this[ANTHROPIC_CACHE_TTL]
                val normalizedTtl = if (ttl == "5m") ttl else "1h"
                if (start.cacheEnabled != enabled || start.cacheTtl != normalizedTtl) return ProviderEditorCommitResult.FAILED
            }
        }

        // Membership is fixed before credentials change; a legacy-derived list would otherwise
        // drop a built-in whose last key this save removes.
        if (this[PROVIDER_LIST_JSON] == null) {
            this[PROVIDER_LIST_JSON] = json.encodeToString(resolvedProviderList(json))
        }
        // A built-in picked from the Add page is unlisted until here: Save is what joins the list.
        if (isBuiltIn) providerList.addBuiltInInPlace(this, originalName)
        val renamed = newName != originalName

        if (url.isNotBlank()) urls[newName] = url
        this[PROVIDER_BASE_URLS] = json.encodeToString(urls)

        val endpointChanged = previousUrl != url || (custom != null && draft.protocol != custom.protocol)
        val resolutionsRaw = this[CUSTOM_ENDPOINT_RESOLUTIONS_JSON]
        if (resolutionsRaw != null) {
            val resolutions = runCatching {
                json.decodeFromString<MutableMap<String, CustomEndpointResolution>>(resolutionsRaw)
            }.getOrNull()
            if (resolutions != null) {
                val previous = resolutions.remove(originalName)
                if (previous != null && !endpointChanged) resolutions[newName] = previous
                this[CUSTOM_ENDPOINT_RESOLUTIONS_JSON] = json.encodeToString(resolutions)
            }
        }

        if (custom != null) {
            val updated = custom.copy(
                name = newName,
                protocol = draft.protocol ?: custom.protocol,
                responsesApiEnabled = draft.responsesApiEnabled,
                anthropicCacheEnabled = draft.cacheEnabled,
                anthropicCacheTtl = draft.cacheTtl,
            )
            this[CUSTOM_PROVIDERS_JSON] =
                json.encodeToString(customs.map { if (it.name == originalName) updated else it })
        } else {
            when (originalName) {
                Constants.PROVIDER_OPENAI -> this[OPENAI_RESPONSES_API_ENABLED] = draft.responsesApiEnabled
                Constants.PROVIDER_ANTHROPIC -> {
                    this[ANTHROPIC_CACHE_ENABLED] = draft.cacheEnabled
                    this[ANTHROPIC_CACHE_TTL] = draft.cacheTtl
                }
            }
        }

        if (renamed) {
            renameProviderModelReferences(json, originalName, newName)
            providerList.renameInPlace(this, originalName, newName)
        }

        val ownKeys = draft.apiKeys.map { it.copy(provider = newName) }
        val keys = allKeys.filter { it.provider != originalName && it.provider != newName } + ownKeys
        if (keys != allKeys) writeProviderKeys(keys, json)
        activeIds.remove(originalName)
        val activeId = draft.activeKeyId?.takeIf { id -> ownKeys.any { it.id == id } }
            ?: ownKeys.firstOrNull()?.id
        if (activeId != null) activeIds[newName] = activeId else activeIds.remove(newName)
        if (activeIds.isEmpty()) remove(ACTIVE_API_KEY_IDS_JSON)
        else this[ACTIVE_API_KEY_IDS_JSON] = json.encodeToString(activeIds)
        return ProviderEditorCommitResult.SAVED
    }

    private fun Preferences.decodeMap(
        key: Preferences.Key<String>,
    ): MutableMap<String, String> = json.decodeFromString(this[key] ?: "{}")
}
