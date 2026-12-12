package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Owns the per-model native context-window cache discovered during provider model sync, plus the
 * raw read of the stored user context-budget preference.
 *
 * Metadata keys are fully qualified canonical model IDs ("Provider:model" / "customProviderId:model"),
 * so providers with identical unprefixed model IDs never collide and a lookup can never inherit
 * another model's window. An entry exists only where the provider reported metadata; absence
 * stays unknown. The catalog save below is one atomic DataStore edit so a refresh can never
 * publish a new model catalog while its context metadata is still the previous generation's.
 */
internal class SettingsModelContextWindowStore(
    private val dataStore: DataStore<Preferences>,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val modelContextWindows: Flow<Map<String, Int>> = dataStore.data.map { pref ->
        val jsonStr = pref[MODEL_CONTEXT_WINDOWS_JSON] ?: "{}"
        try {
            json.decodeFromString<Map<String, Int>>(jsonStr)
        } catch (e: Exception) {
            DebugLog.e("SettingsManager", "Failed to decode modelContextWindows", e)
            emptyMap()
        }
    }

    /**
     * Persists one provider's fetched catalog and its context-window metadata in one edit.
     * [namespace] is the stable model-ID prefix the provider owns (its built-in name, or a
     * custom provider's immutable ID); its previous entries are replaced first, so models that
     * no longer appear cannot keep stale metadata. Unrelated providers are never touched.
     */
    suspend fun saveAvailableModelCatalog(
        provider: String,
        models: List<String>,
        contextWindows: Map<String, Int>,
        namespace: String,
    ) {
        dataStore.edit { prefs ->
            val catalogs = runCatching {
                json.decodeFromString<MutableMap<String, List<String>>>(
                    prefs[AVAILABLE_MODELS_JSON] ?: "{}",
                )
            }.getOrDefault(mutableMapOf())
            catalogs[provider] = models
            prefs[AVAILABLE_MODELS_JSON] = json.encodeToString(catalogs)

            val windows = runCatching {
                json.decodeFromString<MutableMap<String, Int>>(
                    prefs[MODEL_CONTEXT_WINDOWS_JSON] ?: "{}",
                )
            }.getOrDefault(mutableMapOf())
            val prefix = "$namespace:"
            windows.keys.removeAll { it.startsWith(prefix) }
            windows.putAll(contextWindows)
            if (windows.isEmpty()) {
                prefs.remove(MODEL_CONTEXT_WINDOWS_JSON)
            } else {
                prefs[MODEL_CONTEXT_WINDOWS_JSON] = json.encodeToString(windows)
            }
        }
    }

    /** Drops one provider's metadata when its catalog is cleared; unrelated entries survive. */
    suspend fun clearModelContextWindows(namespace: String) {
        dataStore.edit { prefs ->
            val windows = runCatching {
                json.decodeFromString<MutableMap<String, Int>>(
                    prefs[MODEL_CONTEXT_WINDOWS_JSON] ?: "{}",
                )
            }.getOrNull() ?: return@edit
            val prefix = "$namespace:"
            if (windows.keys.removeAll { it.startsWith(prefix) }) {
                if (windows.isEmpty()) {
                    prefs.remove(MODEL_CONTEXT_WINDOWS_JSON)
                } else {
                    prefs[MODEL_CONTEXT_WINDOWS_JSON] = json.encodeToString(windows)
                }
            }
        }
    }
}

/**
 * Raw stored context-budget preference; `null` means the user never configured one, which is
 * the automatic mode that follows the selected model's native context window. Unlike
 * [SettingsManager.maxContextWindow] this performs no migration or defaulting, so callers can
 * distinguish an explicit budget from the unset automatic mode.
 */
internal val SettingsManager.contextBudgetSetting: Flow<Int?>
    get() = context.dataStore.data.map { preferences ->
        preferences[CONTEXT_TOKEN_BUDGET]?.toIntOrNull()
            ?: preferences[MAX_CONTEXT_WINDOW]?.toIntOrNull()
    }

