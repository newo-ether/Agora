package com.newoether.agora.data.repository

import com.newoether.agora.data.EmbeddingModelConfig
import com.newoether.agora.data.SearchPreferences
import com.newoether.agora.util.Constants
import kotlinx.coroutines.flow.StateFlow

internal class SearchSettings(
    private val store: SearchPreferences,
    publication: SettingsFlowPublication,
) {
    val ragSearchEnabled: StateFlow<Boolean> = publication.hot(store.ragSearchEnabled, false)
    val modelSearchMethod = publication.editable(store.modelSearchMethod, "keyword", store::saveModelSearchMethod)
    val manualSearchMethod = publication.editable(store.manualSearchMethod, "keyword", store::saveManualSearchMethod)
    val embeddingModels: StateFlow<List<EmbeddingModelConfig>> = publication.hot(store.embeddingModels, emptyList())
    val activeEmbeddingModelId: StateFlow<String> = publication.hot(store.activeEmbeddingModelId, "")
    val searchContextWindow = publication.editable(store.searchContextWindow, 8, store::saveSearchContextWindow)
    val searchMatchLimit = publication.editable(store.searchMatchLimit, 10, store::saveSearchMatchLimit)
    val ragThreshold = publication.editable(store.ragThreshold, 0.5f, store::saveRagThreshold)

    /**
     * Drops a stored semantic selection once no embedding model is configured. Every reader
     * settles the same way, so the two writes below are never observed as a usable semantic
     * selection while no embedding model exists.
     */
    suspend fun settleSearchMethodsWithoutEmbeddingModel() {
        if (modelSearchMethod.state.value == Constants.SEARCH_METHOD_RAG) {
            store.saveModelSearchMethod(Constants.SEARCH_METHOD_KEYWORD)
        }
        if (manualSearchMethod.state.value == Constants.SEARCH_METHOD_RAG) {
            store.saveManualSearchMethod(Constants.SEARCH_METHOD_KEYWORD)
        }
    }

    suspend fun saveEmbeddingModels(models: List<EmbeddingModelConfig>) = store.saveEmbeddingModels(models)

    suspend fun setActiveEmbeddingModelId(id: String) = store.setActiveEmbeddingModelId(id)
}
