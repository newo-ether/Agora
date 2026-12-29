package com.newoether.agora.data.repository

import com.newoether.agora.data.EmbeddingCatalog
import com.newoether.agora.data.EmbeddingModelEdits
import com.newoether.agora.data.SearchPreferences
import kotlinx.coroutines.flow.StateFlow

internal class SearchSettings(
    private val store: SearchPreferences,
    publication: SettingsFlowPublication,
) {
    val ragSearchEnabled: StateFlow<Boolean> = publication.hot(store.ragSearchEnabled, false)
    val embeddingCatalog = publication.hot(store.embeddingCatalog, EmbeddingCatalog())
    val modelSearchMethod = publication.editable(store.modelSearchMethod, "keyword", store.embeddings::saveModelSearchMethod)
    val manualSearchMethod = publication.editable(store.manualSearchMethod, "keyword", store.embeddings::saveManualSearchMethod)
    val modelEdits: EmbeddingModelEdits = store.embeddings
    val searchContextWindow = publication.editable(store.searchContextWindow, 8, store::saveSearchContextWindow)
    val searchMatchLimit = publication.editable(store.searchMatchLimit, 10, store::saveSearchMatchLimit)
    val ragThreshold = publication.editable(store.ragThreshold, 0.5f, store::saveRagThreshold)

    suspend fun settleSearchMethodsWithoutEmbeddingModel() = store.embeddings.settleIfEmpty()
}
