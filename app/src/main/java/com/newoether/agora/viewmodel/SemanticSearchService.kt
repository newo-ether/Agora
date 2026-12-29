package com.newoether.agora.viewmodel

import com.newoether.agora.data.EmbeddingModelConfig
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.repository.SettingsRepository

internal data class SemanticSearchInput(
    val activeEmbeddingConfig: EmbeddingModelConfig?,
    val embeddingApiKey: String,
    val ragThreshold: Float,
) {
    override fun toString() = "SemanticSearchInput(configured=${activeEmbeddingConfig != null})"
}

/** Builds one immutable search context and delegates the actual semantic search. */
internal class SemanticSearchService(
    private val settings: SettingsRepository,
    private val activeEmbeddingConfig: () -> EmbeddingModelConfig?,
    private val resolveEmbeddingApiKey: () -> String?,
    private val search: suspend (
        query: String,
        limit: Int,
        context: SemanticSearchInput,
    ) -> List<Pair<MessageEntity, Float>>,
) {
    suspend fun search(query: String, limit: Int): List<Pair<MessageEntity, Float>> {
        val context = SemanticSearchInput(
            activeEmbeddingConfig = activeEmbeddingConfig(),
            embeddingApiKey = resolveEmbeddingApiKey().orEmpty(),
            ragThreshold = settings.search.ragThreshold.state.value,
        )
        return search(query, limit, context)
    }
}
