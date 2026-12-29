package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

internal data class EmbeddingCatalog(
    val models: List<EmbeddingModelConfig> = emptyList(),
    val activeId: String = "",
) {
    val active get() = models.singleOrNull { it.id.isNotBlank() && it.id == activeId }
}

internal class SearchPreferences(
    private val store: DataStore<Preferences>,
    json: Json,
    filesDir: () -> File,
) {
    val ragSearchEnabled: Flow<Boolean> = store.data.map { it[RAG_SEARCH_ENABLED] ?: false }

    suspend fun saveRagSearchEnabled(enabled: Boolean) {
        store.edit { it[RAG_SEARCH_ENABLED] = enabled }
    }

    val modelSearchMethod: Flow<String> = store.data.map { it[MODEL_SEARCH_METHOD] ?: "keyword" }

    val manualSearchMethod: Flow<String> = store.data.map { it[MANUAL_SEARCH_METHOD] ?: "keyword" }

    val embeddings = EmbeddingModelStore(store, json, filesDir)
    val embeddingCatalog = embeddings.catalog
    val embeddingModels = embeddingCatalog.map { it.models }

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
