package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Device-only model catalog and inference preferences. Changed worker count and cache
 * precision take effect when the next request loads the model.
 */
internal class SettingsLocalInferenceStore(
    private val dataStore: DataStore<Preferences>,
    json: Json,
    filesDir: () -> File,
) {
    val catalog = LocalModelCatalog(dataStore, json, filesDir)
    val localModelIdleRetentionMinutes: Flow<Int> = dataStore.data.map {
        normalizeLocalModelIdleRetentionMinutes(it[LOCAL_MODEL_IDLE_RETENTION_MINUTES])
    }
    val localLowContextModeEnabled: Flow<Boolean> = dataStore.data.map {
        it[LOCAL_LOW_CONTEXT_MODE_ENABLED] ?: DEFAULT_LOCAL_LOW_CONTEXT_MODE_ENABLED
    }
    suspend fun saveLocalModelIdleRetentionMinutes(minutes: Int) {
        dataStore.edit { it[LOCAL_MODEL_IDLE_RETENTION_MINUTES] = normalizeLocalModelIdleRetentionMinutes(minutes) }
    }
    suspend fun saveLocalLowContextModeEnabled(enabled: Boolean) {
        dataStore.edit { it[LOCAL_LOW_CONTEXT_MODE_ENABLED] = enabled }
    }

    val localToolIncapableModels: Flow<Set<String>> = dataStore.data.map { it[LOCAL_TOOL_INCAPABLE_MODELS] ?: emptySet() }

    val inferenceThreads: Flow<Int> = dataStore.data.map {
        normalizeLocalInferenceThreads(it[LOCAL_INFERENCE_THREADS])
    }
    val kvCacheType: Flow<String> = dataStore.data.map {
        normalizeLocalKvCacheType(it[LOCAL_KV_CACHE_TYPE])
    }

    suspend fun saveInferenceThreads(threads: Int) {
        dataStore.edit { it[LOCAL_INFERENCE_THREADS] = normalizeLocalInferenceThreads(threads) }
    }

    suspend fun saveKvCacheType(type: String) {
        dataStore.edit { it[LOCAL_KV_CACHE_TYPE] = normalizeLocalKvCacheType(type) }
    }
}
