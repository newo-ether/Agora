package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.edit
import com.newoether.agora.util.Constants
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Preserve the old presentation once, before any settings read or edit is admitted. */
internal val modelProviderNamesMigration = object : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        currentData[MODEL_PROVIDER_NAMES_JSON] == null

    override suspend fun migrate(currentData: Preferences): Preferences {
        if (!shouldMigrate(currentData)) return currentData
        val aliases = runCatching {
            Json.decodeFromString<Map<String, String>>(currentData[MODEL_ALIASES_JSON] ?: "{}")
        }.getOrDefault(emptyMap())
        return currentData.toMutablePreferences().apply {
            this[MODEL_PROVIDER_NAMES_JSON] = Json.encodeToString(
                aliases.filterValues(String::isNotBlank).mapValues { false },
            )
        }
    }

    override suspend fun cleanUp() = Unit
}

internal class SettingsModelPreferenceStore(
    private val dataStore: DataStore<Preferences>,
    private val json: Json,
) {
    val selectedModel: Flow<String> = dataStore.data.map { it[SELECTED_MODEL] ?: Constants.EXAMPLE_MODEL_ID }
    suspend fun saveAnthropicCacheEnabled(enabled: Boolean) {
        dataStore.edit { it[ANTHROPIC_CACHE_ENABLED] = enabled }
    }

    suspend fun saveAnthropicCacheTtl(ttl: String) {
        require(ttl == "5m" || ttl == "1h") { "Invalid Anthropic cache duration" }
        dataStore.edit { it[ANTHROPIC_CACHE_TTL] = ttl }
    }

    val availableModels: Flow<Map<String, List<String>>> = dataStore.data.map { pref ->
        val jsonStr = pref[AVAILABLE_MODELS_JSON] ?: "{}"
        try { json.decodeFromString<Map<String, List<String>>>(jsonStr) } catch (e: Exception) { DebugLog.e("SettingsManager", "Failed to decode availableModels", e); emptyMap() }
    }

    val customModels: Flow<Set<String>> =
        dataStore.data.map { it[CUSTOM_MODELS] ?: emptySet() }

    val enabledModels: Flow<Set<String>> = dataStore.data.map { it[ENABLED_MODELS] ?: emptySet() }
    val subagentEnabledModels: Flow<Set<String>?> = dataStore.data.map { it[SUBAGENT_ENABLED_MODELS] }
    val subagentRecommendedModel: Flow<String?> = dataStore.data.map { it[SUBAGENT_RECOMMENDED_MODEL] }
    val subagentModelIds: Flow<Set<String>> = dataStore.data.map { it.allowedSubagentModels() }

    private fun Preferences.allowedSubagentModels(): Set<String> {
        val enabled = this[ENABLED_MODELS] ?: emptySet()
        return this[SUBAGENT_ENABLED_MODELS].orEmpty().intersect(enabled)
    }

    private fun MutablePreferences.clearInvalidSubagentRecommendation() {
        if (this[SUBAGENT_RECOMMENDED_MODEL] !in allowedSubagentModels()) {
            remove(SUBAGENT_RECOMMENDED_MODEL)
        }
    }

    suspend fun saveSubagentEnabledModels(models: Set<String>?, merge: Boolean = false) {
        dataStore.edit { prefs ->
            when {
                models == null && merge -> Unit
                models == null -> prefs.remove(SUBAGENT_ENABLED_MODELS)
                merge -> prefs[SUBAGENT_ENABLED_MODELS] =
                    prefs[SUBAGENT_ENABLED_MODELS].orEmpty() + models
                else -> prefs[SUBAGENT_ENABLED_MODELS] = models
            }
            prefs.clearInvalidSubagentRecommendation()
        }
    }

    suspend fun addSubagentModels(models: Set<String>) {
        dataStore.edit { prefs ->
            val additions = models.intersect(prefs[ENABLED_MODELS].orEmpty())
            if (additions.isEmpty()) return@edit
            prefs[SUBAGENT_ENABLED_MODELS] =
                prefs[SUBAGENT_ENABLED_MODELS].orEmpty() + additions
        }
    }

    suspend fun removeSubagentModel(model: String) {
        dataStore.edit { prefs ->
            prefs[SUBAGENT_ENABLED_MODELS] =
                prefs[SUBAGENT_ENABLED_MODELS].orEmpty() - model
            prefs.clearInvalidSubagentRecommendation()
        }
    }

    suspend fun saveSubagentRecommendedModel(model: String?) {
        dataStore.edit { prefs ->
            // A settings picker may have become stale while it was open.
            if (model != null && model !in prefs.allowedSubagentModels()) return@edit
            if (model == null) prefs.remove(SUBAGENT_RECOMMENDED_MODEL)
            else prefs[SUBAGENT_RECOMMENDED_MODEL] = model
        }
    }

    val modelContextWindows = dataStore.data.map { it.readModelContexts() }

    suspend fun saveModelContextWindows(values: Map<String, Int>, replace: Boolean) {
        dataStore.edit { it.writeModelContexts(values, replace) }
    }

    val modelAliases: Flow<Map<String, String>> = dataStore.data.map { pref ->
        val jsonStr = pref[MODEL_ALIASES_JSON] ?: "{}"
        try { json.decodeFromString<Map<String, String>>(jsonStr) } catch (e: Exception) { emptyMap() }
    }

    val customProviders: Flow<List<CustomProviderConfig>> = dataStore.data.map { pref ->
        val jsonStr = pref[CUSTOM_PROVIDERS_JSON] ?: "[]"
        try {
            val decoded = json.decodeFromString<List<CustomProviderConfig>>(jsonStr)
            val sanitized = CustomProviderNamePolicy.sanitize(decoded)
            if (sanitized.rejected.isNotEmpty()) {
                DebugLog.w(
                    "SettingsManager",
                    "Quarantined invalid custom provider names: " +
                        sanitized.rejected.joinToString { it.name },
                )
            }
            sanitized.accepted
        } catch (e: Exception) {
            DebugLog.e("SettingsManager", "Failed to decode customProviders", e)
            emptyList()
        }
    }

    private fun Preferences.containsModel(id: String): Boolean {
        if (id in this[CUSTOM_MODELS].orEmpty()) return true
        val catalog = json.decodeFromString<Map<String, List<String>>>(this[AVAILABLE_MODELS_JSON] ?: "{}")
        return catalog.values.any { id in it }
    }

    private fun Preferences.hasOwner(modelId: String): Boolean {
        val owner = modelId.substringBefore(':')
        if (!CustomProviderIdentityPolicy.isStableId(owner)) return true
        val providers = json.decodeFromString<List<CustomProviderConfig>>(this[CUSTOM_PROVIDERS_JSON] ?: "[]")
        return providers.count { it.providerId == owner } == 1
    }

    /** A toggle owns one row. Other toggles and discovery may have committed since the last frame. */
    suspend fun setEnabled(model: String, enabled: Boolean) {
        dataStore.edit { prefs ->
            if (enabled && !prefs.containsModel(model)) return@edit
            val current = prefs[ENABLED_MODELS].orEmpty()
            prefs.replaceEnabledModels(if (enabled) current + model else current - model, selectFallback = true)
        }
    }

    suspend fun selectDefault(model: String, expected: String) {
        dataStore.edit { prefs ->
            if ((prefs[SELECTED_MODEL] ?: Constants.EXAMPLE_MODEL_ID) == expected &&
                model in prefs[ENABLED_MODELS].orEmpty()
            ) prefs[SELECTED_MODEL] = model
        }
    }

    /** The welcome picker explicitly starts a single-model setup. Publish both keys together. */
    suspend fun selectWelcome(model: String) {
        dataStore.edit { prefs ->
            if (!prefs.containsModel(model)) return@edit
            prefs[SELECTED_MODEL] = model
            prefs.replaceEnabledModels(setOf(model), selectFallback = false)
        }
    }

    /** A partial archive can omit any field. Merge against the committed value inside the edit. */
    suspend fun restoreSelection(
        replace: Boolean,
        selected: String? = null,
        custom: Set<String>? = null,
        enabled: Set<String>? = null,
        aliases: Map<String, String>? = null,
    ) {
        if (selected == null && custom == null && enabled == null && aliases == null) return
        dataStore.edit { prefs ->
            if (selected != null) prefs[SELECTED_MODEL] = selected
            if (custom != null) prefs[CUSTOM_MODELS] = if (replace) custom else prefs[CUSTOM_MODELS].orEmpty() + custom
            if (enabled != null) prefs.replaceEnabledModels(
                if (replace) enabled else prefs[ENABLED_MODELS].orEmpty() + enabled,
                selectFallback = false,
            )
            if (aliases != null) {
                val current = if (replace) emptyMap() else json.decodeFromString<Map<String, String>>(
                    prefs[MODEL_ALIASES_JSON] ?: "{}",
                )
                prefs[MODEL_ALIASES_JSON] = json.encodeToString(current + aliases)
            }
        }
    }

    suspend fun addCustomModel(
        modelId: String,
        alias: String,
        showProviderName: Boolean = providerNameShownByDefault(modelId),
        contextEdit: ModelContextEdit? = null,
    ) {
        dataStore.edit { prefs ->
            val current = prefs[CUSTOM_MODELS].orEmpty()
            if (modelId in current || !prefs.hasOwner(modelId)) return@edit
            val aliases = prefs.mutableModelAliasesOrNull() ?: return@edit
            prefs[CUSTOM_MODELS] = current + modelId
            prefs[ENABLED_MODELS] = prefs[ENABLED_MODELS].orEmpty() + modelId
            if (prefs[SELECTED_MODEL].isNullOrBlank()) prefs[SELECTED_MODEL] = modelId
            prefs[MODEL_ALIASES_JSON] = json.encodeToString(aliases.replaceCustomModelAlias(modelId, modelId, alias))
            prefs.setModelProviderName(modelId, showProviderName)
            prefs.editModelContext(modelId, modelId, contextEdit)
        }
    }

    suspend fun replaceCustomModel(
        oldModelId: String,
        newModelId: String?,
        alias: String,
        showProviderName: Boolean? = null,
        contextEdit: ModelContextEdit? = null,
    ): Boolean {
        var accepted = false
        dataStore.edit { prefs ->
            val customModels = prefs[CUSTOM_MODELS].orEmpty()
            if (oldModelId !in customModels) return@edit
            if (newModelId != oldModelId && newModelId in customModels) return@edit
            if (newModelId != null && !prefs.hasOwner(newModelId)) return@edit
            val aliases = prefs.mutableModelAliasesOrNull() ?: return@edit
            prefs[MODEL_ALIASES_JSON] = json.encodeToString(
                aliases.replaceCustomModelAlias(oldModelId, newModelId, alias),
            )
            prefs.editModelContext(oldModelId, newModelId, contextEdit)
            accepted = true
            if (oldModelId == newModelId) {
                if (showProviderName != null) prefs.setModelProviderName(oldModelId, showProviderName)
                return@edit
            }

            prefs[CUSTOM_MODELS] = customModels.replaceModelReference(oldModelId, newModelId)
            val updatedEnabled = prefs[ENABLED_MODELS].orEmpty().replaceModelReference(oldModelId, newModelId)
            prefs[ENABLED_MODELS] = updatedEnabled

            val visibility = json.decodeFromString<MutableMap<String, Boolean>>(
                prefs[MODEL_PROVIDER_NAMES_JSON] ?: "{}",
            )
            val previousVisibility = visibility.remove(oldModelId) ?: true
            if (newModelId != null) visibility[newModelId] = showProviderName ?: previousVisibility
            prefs[MODEL_PROVIDER_NAMES_JSON] = json.encodeToString(visibility)

            if (prefs[SELECTED_MODEL] == oldModelId) {
                prefs[SELECTED_MODEL] =
                    newModelId ?: updatedEnabled.firstOrNull().orEmpty()
            }

            prefs.replaceModelDependents(oldModelId, newModelId)
        }
        return accepted
    }

    val modelProviderNames: Flow<Map<String, Boolean>> = dataStore.data.map { pref ->
        json.decodeFromString(pref[MODEL_PROVIDER_NAMES_JSON] ?: "{}")
    }

    /**
     * Changes one alias against the value currently stored on disk.  Callers must not rebuild
     * the complete alias map from a StateFlow snapshot: that snapshot can predate startup
     * identity migration and would restore legacy custom-provider keys after migration commits.
     */
    suspend fun updateModelAlias(
        modelId: String,
        alias: String,
        showProviderName: Boolean? = null,
        contextEdit: ModelContextEdit? = null,
    ) {
        dataStore.edit { prefs ->
            val aliases = prefs.mutableModelAliasesOrNull() ?: return@edit
            if (alias.isBlank()) {
                aliases.remove(modelId)
            } else {
                aliases[modelId] = alias.trim()
            }
            prefs[MODEL_ALIASES_JSON] = json.encodeToString(aliases)
            if (showProviderName != null) prefs.setModelProviderName(modelId, showProviderName)
            prefs.editModelContext(modelId, modelId, contextEdit)
        }
    }

    private fun MutablePreferences.setModelProviderName(modelId: String, visible: Boolean) {
        val visibility = json.decodeFromString<MutableMap<String, Boolean>>(
            this[MODEL_PROVIDER_NAMES_JSON] ?: "{}",
        )
        visibility[modelId] = visible
        this[MODEL_PROVIDER_NAMES_JSON] = json.encodeToString(visibility)
    }

    suspend fun saveModelProviderNames(values: Map<String, Boolean>, replace: Boolean = true) {
        dataStore.edit { prefs ->
            val current = if (replace) emptyMap() else json.decodeFromString<Map<String, Boolean>>(
                prefs[MODEL_PROVIDER_NAMES_JSON] ?: "{}",
            )
            prefs[MODEL_PROVIDER_NAMES_JSON] = json.encodeToString(current + values)
        }
    }

    private fun Preferences.mutableModelAliasesOrNull(): MutableMap<String, String>? {
        val raw = this[MODEL_ALIASES_JSON] ?: return mutableMapOf()
        return runCatching {
            json.decodeFromString<MutableMap<String, String>>(raw)
        }.getOrNull()
    }

    /**
     * Atomically assigns immutable IDs to legacy custom providers and rewrites every DataStore
     * model reference that used the mutable provider name. Provider connection settings remain
     * name-keyed for compatibility; only model ownership moves to the stable namespace.
     *
     * Legacy names stay on the provider config until the independent Room migration succeeds.
     * That marker makes a crash between the two stores recoverable and lets background execution
     * resolve old task/conversation references in the meantime.
     */
    suspend fun normalizeCustomProviderIdentities(): List<CustomProviderIdentityMigration> {
        var migrations = emptyList<CustomProviderIdentityMigration>()
        dataStore.edit { prefs ->
            val raw = prefs[CUSTOM_PROVIDERS_JSON] ?: "[]"
            val decoded = runCatching {
                json.decodeFromString<List<CustomProviderConfig>>(raw)
            }.getOrNull() ?: return@edit
            val normalization = CustomProviderIdentityPolicy.normalize(
                decoded,
                newId = { provider -> CustomProviderIdentityPolicy.legacyId(provider.name) },
            )
            migrations = normalization.migrations
            val migrationMap = migrations.associate {
                it.legacyReference to it.providerId
            }
            val providersChanged = normalization.providers != decoded
            if (providersChanged) {
                prefs[CUSTOM_PROVIDERS_JSON] = json.encodeToString(normalization.providers)
            }

            fun remap(modelId: String): String = modelId.remapProviderReference(migrationMap)
            var modelReferencesChanged = false
            val rawCustomModels = prefs[CUSTOM_MODELS]
            val rawEnabledModels = prefs[ENABLED_MODELS]
            val rawTranscriptionModels = prefs[IMAGE_TRANSCRIPTION_ENABLED_MODELS]
            val rawSubagentModels = prefs[SUBAGENT_ENABLED_MODELS]
            val subagentModels = rawSubagentModels?.mapTo(linkedSetOf(), ::remap).orEmpty()
            if (rawSubagentModels != null) prefs[SUBAGENT_ENABLED_MODELS] = subagentModels
            val customModels = rawCustomModels?.mapTo(linkedSetOf(), ::remap).orEmpty()
            val enabledModels = rawEnabledModels?.mapTo(linkedSetOf(), ::remap).orEmpty()
            val transcriptionModels = rawTranscriptionModels
                ?.mapTo(linkedSetOf(), ::remap)
                .orEmpty()
            if (rawCustomModels != null) prefs[CUSTOM_MODELS] = customModels
            if (rawEnabledModels != null) prefs[ENABLED_MODELS] = enabledModels
            if (rawTranscriptionModels != null) {
                prefs[IMAGE_TRANSCRIPTION_ENABLED_MODELS] = transcriptionModels
            }
            modelReferencesChanged =
                (rawCustomModels != null && rawCustomModels != customModels) ||
                (rawEnabledModels != null && rawEnabledModels != enabledModels) ||
                (rawSubagentModels != null && rawSubagentModels != subagentModels) ||
                (rawTranscriptionModels != null &&
                    rawTranscriptionModels != transcriptionModels)
            val scalarKeys = listOf(
                SELECTED_MODEL,
                TITLE_GENERATION_MODEL,
                IMAGE_TRANSCRIPTION_MODEL,
                IMAGE_GEN_MODEL,
                CONTEXT_COMPACT_MODEL,
                SUBAGENT_RECOMMENDED_MODEL,
            )
            val scalarModels = scalarKeys.mapNotNull { key ->
                prefs[key]?.let { modelId ->
                    val remapped = remap(modelId)
                    if (remapped != modelId) modelReferencesChanged = true
                    prefs[key] = remapped
                }
                prefs[key]
            }
            val catalogs = runCatching {
                json.decodeFromString<Map<String, List<String>>>(
                    prefs[AVAILABLE_MODELS_JSON] ?: "{}",
                )
            }.getOrNull()
            val remappedCatalogs = catalogs?.mapValues { (_, models) -> models.map(::remap) }
            if (remappedCatalogs != null) {
                prefs[AVAILABLE_MODELS_JSON] = json.encodeToString(remappedCatalogs)
                if (remappedCatalogs != catalogs) modelReferencesChanged = true
            }
            val aliases = runCatching {
                json.decodeFromString<Map<String, String>>(prefs[MODEL_ALIASES_JSON] ?: "{}")
            }.getOrNull()
            val remappedAliases = aliases?.let { remapModelPreferenceKeys(it, migrationMap) }
            val repairedAliases = remappedAliases?.let {
                repairOrphanedCustomProviderPreferenceKeys(
                    aliases = it,
                    knownModelReferences = buildList {
                        addAll(customModels)
                        addAll(enabledModels)
                        addAll(transcriptionModels)
                        addAll(subagentModels)
                        addAll(scalarModels)
                        remappedCatalogs?.values?.forEach(::addAll)
                    },
                    activeProviderIds = normalization.providers.mapTo(linkedSetOf()) {
                        it.providerId
                    },
                )
            }
            if (repairedAliases != null) {
                prefs[MODEL_ALIASES_JSON] = json.encodeToString(repairedAliases)
            }
            val visibility = json.decodeFromString<Map<String, Boolean>>(
                prefs[MODEL_PROVIDER_NAMES_JSON] ?: "{}",
            )
            prefs.remapModelContexts(
                migrationMap,
                customModels + enabledModels + transcriptionModels + subagentModels +
                    scalarModels + remappedCatalogs.orEmpty().values.flatten(),
                normalization.providers.mapTo(linkedSetOf()) { it.providerId },
            )
            val remappedVisibility = remapModelPreferenceKeys(visibility, migrationMap)
            prefs[MODEL_PROVIDER_NAMES_JSON] = json.encodeToString(
                repairOrphanedCustomProviderPreferenceKeys(
                    aliases = remappedVisibility,
                    knownModelReferences = customModels + enabledModels + transcriptionModels + subagentModels +
                        scalarModels + remappedCatalogs.orEmpty().values.flatten(),
                    activeProviderIds = normalization.providers.mapTo(linkedSetOf()) { it.providerId },
                ),
            )
            if (
                providersChanged || modelReferencesChanged ||
                repairedAliases != aliases
            ) {
                prefs.remove(LAST_MODELS_FETCH_FINGERPRINT)
            }
        }
        return migrations
    }

    /** Clears only markers whose exact Room migration was confirmed successful. */
    suspend fun clearLegacyCustomProviderNames(
        completed: List<CustomProviderIdentityMigration>,
    ) {
        if (completed.isEmpty()) return
        val completedById = completed.groupBy(
            keySelector = CustomProviderIdentityMigration::providerId,
            valueTransform = CustomProviderIdentityMigration::legacyReference,
        )
        dataStore.edit { prefs ->
            val decoded = runCatching {
                json.decodeFromString<List<CustomProviderConfig>>(
                    prefs[CUSTOM_PROVIDERS_JSON] ?: "[]",
                )
            }.getOrNull() ?: return@edit
            val updated = decoded.map { provider ->
                val names = completedById[provider.id].orEmpty().toSet()
                if (names.isEmpty()) provider else provider.copy(
                    legacyNames = provider.legacyNames - names,
                )
            }
            if (updated != decoded) {
                prefs[CUSTOM_PROVIDERS_JSON] = json.encodeToString(updated)
            }
        }
    }

    suspend fun invalidatePortableModelCaches() {
        dataStore.edit { prefs ->
            prefs.remove(AVAILABLE_MODELS_JSON)
            prefs.remove(CUSTOM_ENDPOINT_RESOLUTIONS_JSON)
            prefs.remove(LAST_MODELS_FETCH_FINGERPRINT)
        }
    }
}
