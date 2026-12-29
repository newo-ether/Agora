package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class SearchPreferences(
    private val store: DataStore<Preferences>,
    private val json: Json,
) {
    val ragSearchEnabled: Flow<Boolean> = store.data.map { it[RAG_SEARCH_ENABLED] ?: false }

    suspend fun saveRagSearchEnabled(enabled: Boolean) {
        store.edit { it[RAG_SEARCH_ENABLED] = enabled }
    }

    val modelSearchMethod: Flow<String> = store.data.map { it[MODEL_SEARCH_METHOD] ?: "keyword" }

    suspend fun saveModelSearchMethod(method: String) { store.edit { it[MODEL_SEARCH_METHOD] = method } }

    val manualSearchMethod: Flow<String> = store.data.map { it[MANUAL_SEARCH_METHOD] ?: "keyword" }

    suspend fun saveManualSearchMethod(method: String) { store.edit { it[MANUAL_SEARCH_METHOD] = method } }

    val embeddingModels: Flow<List<EmbeddingModelConfig>> = store.data.map { pref ->
        val jsonStr = pref[EMBEDDING_MODELS_JSON] ?: "[]"
        try { json.decodeFromString<List<EmbeddingModelConfig>>(jsonStr) } catch (e: Exception) { emptyList() }
    }

    suspend fun saveEmbeddingModels(models: List<EmbeddingModelConfig>) {
        store.edit { it[EMBEDDING_MODELS_JSON] = json.encodeToString(models) }
    }

    val activeEmbeddingModelId: Flow<String> = store.data.map { it[ACTIVE_EMBEDDING_MODEL_ID] ?: "" }

    suspend fun setActiveEmbeddingModelId(id: String) {
        store.edit { it[ACTIVE_EMBEDDING_MODEL_ID] = id }
    }

    val searchContextWindow: Flow<Int> = store.data.map { it[SEARCH_CONTEXT_WINDOW] ?: 8 }

    suspend fun saveSearchContextWindow(n: Int) {
        store.edit { it[SEARCH_CONTEXT_WINDOW] = n }
    }

    val searchMatchLimit: Flow<Int> = store.data.map { it[SEARCH_MATCH_LIMIT] ?: 10 }

    suspend fun saveSearchMatchLimit(n: Int) {
        store.edit { it[SEARCH_MATCH_LIMIT] = n }
    }

    val ragThreshold: Flow<Float> = store.data.map { it[RAG_THRESHOLD]?.toFloatOrNull() ?: 0.5f }

    suspend fun saveRagThreshold(threshold: Float) {
        store.edit { it[RAG_THRESHOLD] = threshold.toString() }
    }
}
