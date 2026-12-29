package com.newoether.agora.viewmodel

import com.newoether.agora.data.EmbeddingModelConfig
import com.newoether.agora.data.EmbeddingModelType
import com.newoether.agora.data.repository.SettingsRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SemanticSearchServiceTest {
    @Test
    fun searchReadsOnlyEmbeddingConfigurationAndThreshold() = runTest {
        val settings = mockk<SettingsRepository>()
        // Strict mock: reading Web keys, memory permissions or tool-only limits must fail.
        every { settings.search.ragThreshold.state } returns MutableStateFlow(0.75f)
        val embedding = EmbeddingModelConfig(
            id = "embedding",
            name = "Embedding",
            type = EmbeddingModelType.REMOTE,
            remoteApiKey = "embedding-key",
        )
        var capturedQuery = ""
        var capturedLimit = 0
        lateinit var capturedContext: SemanticSearchInput
        val service = SemanticSearchService(
            settings = settings,
            activeEmbeddingConfig = { embedding },
            search = { query, limit, context ->
                capturedQuery = query
                capturedLimit = limit
                capturedContext = context
                emptyList()
            },
        )

        service.search("query", 17)

        assertEquals("query", capturedQuery)
        assertEquals(17, capturedLimit)
        assertEquals(embedding, capturedContext.activeEmbeddingConfig)
        assertEquals("embedding-key", capturedContext.activeEmbeddingConfig?.remoteApiKey)
        assertEquals(0.75f, capturedContext.ragThreshold)
    }
}
