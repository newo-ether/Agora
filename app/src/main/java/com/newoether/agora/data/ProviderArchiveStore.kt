package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.newoether.agora.api.ProviderDefaults
import com.newoether.agora.data.PortableSettingsArchive.ImportedCustomProviderIdentities
import com.newoether.agora.util.Constants
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

/** The structural serializer never receives a key, login, approval or discovery result. */
internal class PortableProviderSettings(
    connections: ProviderConnections,
    val hidden: Map<String, Set<String>>,
) {
    val custom = connections.custom
    val urls = connections.urls
    val listed = connections.listed
    val defaults = connections.defaults
}

internal class ProviderArchiveSnapshot(
    val settings: PortableProviderSettings,
    val credentials: ProviderCredentials,
)

internal class ProviderKeyImport(secrets: NativeBackupSecrets, val replace: Boolean) {
    val credentials = ProviderCredentials(secrets.apiKeys, secrets.activeApiKeyIds)
}

/** Only these built-ins accept API keys. Account sessions are device-local. */
private val keyProviders = BUILT_IN_REMOTE_PROVIDERS - setOf(
    Constants.PROVIDER_CHATGPT, Constants.PROVIDER_DEEPSEEK_ACCOUNT, Constants.PROVIDER_OPENCODE_ACCOUNT,
)

internal class ProviderArchiveStore(
    private val data: DataStore<Preferences>,
    private val json: Json,
) {
    suspend fun capture(): ProviderArchiveSnapshot {
        val prefs = data.data.first()
        val providers = prefs.connections()
        return ProviderArchiveSnapshot(
            PortableProviderSettings(providers, prefs.hiddenProviderModels(json)),
            providers.credentials,
        )
    }

    suspend fun captureSettings(): PortableProviderSettings {
        val prefs = data.data.first()
        return PortableProviderSettings(prefs.connections(includeCredentials = false), prefs.hiddenProviderModels(json))
    }

    private fun Preferences.connections(includeCredentials: Boolean = true): ProviderConnections = try {
        providerConnections(json, strict = true, includeCredentials = includeCredentials)
    } catch (_: IllegalArgumentException) {
        // JSON decoding diagnostics may include the source buffer.
        throw IllegalArgumentException("Unreadable local provider records")
    }

    /**
     * A null settings decision uses archive metadata for verification only. The actual destination
     * and any local credentials to retain are read inside the same edit as the final writes.
     */
    suspend fun restore(
        settings: JsonObject?,
        replaceSettings: Boolean?,
        keys: ProviderKeyImport?,
        warnings: MutableList<String>,
    ): ImportedCustomProviderIdentities {
        if (replaceSettings == false && keys == null &&
            settings?.containsKey("customProviders") != true && settings?.containsKey("providerBaseUrls") != true
        ) {
            return PortableSettingsArchive.prepareImportedCustomProviders(emptyList(), emptyList(), false)
        }
        val source = try {
            ArchiveProviders(
                settings?.get("customProviders")?.let { json.decodeFromJsonElement<List<CustomProviderConfig>>(it) },
                settings?.get("providerBaseUrls")?.let { json.decodeFromJsonElement<Map<String, String>>(it) },
            )
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid provider settings")
        }
        lateinit var identities: ImportedCustomProviderIdentities
        data.edit { prefs ->
            val current = prefs.connections()
            identities = source.identities(current, replaceSettings == true)
            val target = if (replaceSettings == null) current else {
                source.applySettings(current, identities, replaceSettings, keys, warnings)
            }
            val credentials = if (keys == null) current.credentials else {
                source.applyKeys(current, target, identities, keys, replaceSettings != null, warnings)
            }
            if (current.custom != target.custom) {
                prefs[CUSTOM_PROVIDERS_JSON] = json.encodeToString(target.custom)
            }
            if (current.urls != target.urls) {
                if (target.urls.isEmpty()) prefs.remove(PROVIDER_BASE_URLS)
                else prefs[PROVIDER_BASE_URLS] = json.encodeToString(target.urls)
            }
            if (current.credentials.keys != credentials.keys) {
                prefs.writeProviderKeys(credentials.keys, json)
            } else if (current.credentials.activeIds != credentials.activeIds) {
                prefs.markProviderCredentialChange()
            }
            if (current.credentials.activeIds != credentials.activeIds) {
                prefs[ACTIVE_API_KEY_IDS_JSON] = json.encodeToString(credentials.activeIds)
            }
        }
        return identities
    }
}

private class ArchiveProviders(
    private val custom: List<CustomProviderConfig>?,
    private val urls: Map<String, String>?,
) {
    private val byName = custom.orEmpty().associateBy { it.name }
    private val rejected = CustomProviderNamePolicy.sanitize(custom.orEmpty()).rejected
        .mapTo(hashSetOf()) { it.name.trim().lowercase() }

    fun identities(current: ProviderConnections, replace: Boolean): ImportedCustomProviderIdentities {
        val imported = custom.orEmpty()
        val ids = imported.map { it.id.trim() }.filter(CustomProviderIdentityPolicy::isStableId)
        require(ids.size == ids.distinct().size) { "Duplicate custom provider identity" }
        val existing = current.custom.associateBy { it.providerId }
        require(existing.size == current.custom.size) { "Ambiguous local provider identity" }
        if (!replace) {
            // An ID pointing to A and a name pointing to B cannot authorize either association.
            val names = current.custom.associateBy { it.name.lowercase() }
            for (entry in imported) {
                if (!CustomProviderIdentityPolicy.isStableId(entry.id)) continue
                val owner = existing[entry.id] ?: continue
                val sameName = names[entry.name.lowercase()] ?: continue
                require(owner == sameName) { "Conflicting custom provider identities" }
            }
        }
        val result = PortableSettingsArchive.prepareImportedCustomProviders(imported, current.custom, replace)
        require(result.providers.distinctBy { it.providerId }.size == result.providers.size) {
            "Ambiguous custom provider mapping"
        }
        return result
    }

    private fun targetName(name: String, identities: ImportedCustomProviderIdentities): String? =
        if (name.trim().lowercase() in rejected) null else identities.providerNameRemap[name] ?: name

    fun applySettings(
        current: ProviderConnections,
        identities: ImportedCustomProviderIdentities,
        replace: Boolean,
        keys: ProviderKeyImport?,
        warnings: MutableList<String>,
    ): ProviderConnections {
        val customs = if (replace) linkedMapOf() else current.custom.associateByTo(linkedMapOf()) { it.providerId }
        identities.providers.forEach { customs[it.providerId] = it }
        val addresses = if (replace) linkedMapOf() else current.urls.toMutableMap()
        val names = customs.values.mapTo(hashSetOf()) { it.name }
        val seen = hashSetOf<String>()
        var ignored = 0
        for ((raw, url) in urls.orEmpty()) {
            val name = targetName(raw, identities)
            if (name == null || name !in keyProviders && name !in names) {
                ignored++
                continue
            }
            require(seen.add(name)) { "Ambiguous provider address" }
            if (url.isBlank()) addresses.remove(name) else addresses[name] = url.trim()
        }
        if (ignored != 0) warnings += "ignored $ignored provider address record(s) without a matching owner"

        // Keeping even an inactive old key under a repointed name could make a future selection
        // send it elsewhere. Preserve that binding as a unit unless keys are also being replaced.
        if (keys?.replace != true) {
            val existing = current.custom.associateBy { it.name }
            val proposed = customs.values.associateBy { it.name }
            val protectedNames = current.credentials.keys.mapTo(linkedSetOf()) { it.provider }.filterTo(linkedSetOf()) { name ->
                existing[name]?.providerId != proposed[name]?.providerId ||
                    endpoint(name, current.urls) != endpoint(name, addresses)
            }
            if (protectedNames.isNotEmpty()) {
                // Remove every conflicting proposal before putting back any owner. Two imported
                // providers may have exchanged names while keeping their original stable IDs.
                val retained = existing.filterKeys { it in protectedNames }.values
                val retainedIds = retained.mapTo(hashSetOf()) { it.providerId }
                val clashes = customs.values.filter { it.name in protectedNames || it.providerId in retainedIds }
                for (provider in clashes) {
                    customs.remove(provider.providerId)
                    addresses.remove(provider.name)
                }
                for (provider in retained) customs[provider.providerId] = provider
                for (name in protectedNames) {
                    val url = current.urls[name]
                    if (url == null) addresses.remove(name) else addresses[name] = url
                }
                warnings += "kept ${protectedNames.size} local provider binding(s) to preserve existing credentials"
            }
        }
        val providers = customs.values.toList()
        require(CustomProviderNamePolicy.sanitize(providers).rejected.isEmpty()) {
            "Conflicting local provider names"
        }
        return current.copy(custom = providers, urls = addresses)
    }

    private fun endpoint(name: String, addresses: Map<String, String>): String? =
        (addresses[name]?.trim()?.takeIf(String::isNotBlank) ?: ProviderDefaults.modelBaseUrl(name))?.trimEnd('/')

    fun applyKeys(
        current: ProviderConnections,
        target: ProviderConnections,
        identities: ImportedCustomProviderIdentities,
        keys: ProviderKeyImport,
        applyingSettings: Boolean,
        warnings: MutableList<String>,
    ): ProviderCredentials {
        val incoming = keys.credentials
        val names = target.custom.associateBy { it.name }
        val existing = current.custom.associateBy { it.name }
        val retained = linkedSetOf<String>()
        val validated = linkedMapOf<String, String>()
        for (raw in incoming.keys.mapTo(linkedSetOf()) { it.provider } + incoming.activeIds.keys) {
            val name = targetName(raw, identities)
            val archived = byName[raw]
            val owner = names[name]
            val supported = (name != null && name in keyProviders) || (owner != null && (custom == null || archived != null))
            val sameIdentity = archived == null || owner != null &&
                (!CustomProviderIdentityPolicy.isStableId(archived.id) || archived.id == owner.id ||
                    applyingSettings && identities.providers.any { it.name == name && it.id == owner.id })
            if (name != null && supported && sameIdentity &&
                (urls == null || endpoint(raw, urls) == endpoint(name, target.urls))
            ) {
                require(name !in validated.values) { "Ambiguous provider credential mapping" }
                validated[raw] = name
            } else {
                retained += name ?: raw
            }
        }
        if (retained.isNotEmpty()) {
            // If a rejected group retains old credentials, the same edit must not repoint them.
            require(current.credentials.keys.none {
                val name = it.provider
                name in retained && (name in validated.values ||
                    existing[name]?.providerId != names[name]?.providerId ||
                    endpoint(name, current.urls) != endpoint(name, target.urls))
            }) { "Conflicting provider credentials and settings" }
            warnings += "ignored ${retained.size} provider credential group(s) without a matching owner and endpoint"
        }
        val previous = current.credentials
        val merged = previous.keys.filterTo(mutableListOf()) { !keys.replace || it.provider in retained }
        val ids = merged.mapTo(hashSetOf()) { it.id }
        val remap = hashMapOf<Pair<String, String>, String>()
        val byOwnerId = merged.withIndex().associate { (index, entry) -> (entry.provider to entry.id) to index }
        require(byOwnerId.size == merged.size) { "Ambiguous local provider credential ID" }
        // Do not let an inactive import silently satisfy a dangling local selection.
        val active = previous.activeIds.filter { (provider, id) -> (provider to id) in byOwnerId }.toMutableMap()
        val additions = mutableListOf<ApiKeyEntry>()
        // Apply stable-ID changes first. Otherwise a semantic alias could select an old key
        // which a later record in this archive replaces with different bytes.
        val seen = hashSetOf<Pair<String, String>>()
        for (entry in incoming.keys) {
            val name = validated[entry.provider] ?: continue
            val source = entry.provider to entry.id
            require(entry.id.isNotBlank() && seen.add(source)) { "Invalid or duplicate provider credential ID" }
            val index = byOwnerId[name to entry.id]
            if (index == null) additions += entry else {
                merged[index] = entry.copy(provider = name)
                remap[source] = entry.id
            }
        }
        val semantic = hashMapOf<Pair<String, String>, String>()
        if (!keys.replace) merged.forEach { semantic.putIfAbsent(it.provider to it.key, it.id) }
        for (entry in additions) {
            val name = validated.getValue(entry.provider)
            val alias = name to entry.key
            val mapped = semantic[alias] ?: run {
                val id = if (ids.add(entry.id)) entry.id else UUID.randomUUID().toString().also(ids::add)
                merged += entry.copy(provider = name, id = id)
                if (!keys.replace) semantic[alias] = id
                id
            }
            remap[entry.provider to entry.id] = mapped
        }
        var skipped = 0
        for ((raw, id) in incoming.activeIds) {
            val name = validated[raw] ?: continue
            val mapped = remap[raw to id]
            if (mapped == null) skipped++ else active[name] = mapped
        }
        if (skipped > 0) warnings += "ignored $skipped active provider key reference(s) without an imported key"
        return ProviderCredentials(merged, active)
    }
}
