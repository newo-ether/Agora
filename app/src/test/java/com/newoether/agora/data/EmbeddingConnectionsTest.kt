package com.newoether.agora.data

import com.newoether.agora.api.ModelServiceUrls
import com.newoether.agora.util.Constants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class EmbeddingConnectionsTest {
    private val model = EmbeddingModelConfig(name = "test", type = EmbeddingModelType.REMOTE)
    private val openAi = Constants.PROVIDER_OPENAI
    private val router = Constants.PROVIDER_OPEN_ROUTER
    private val connections = ProviderConnections.Unavailable.copy(
        listed = listOf(router, openAi),
        urls = mapOf(openAi to "https://gateway.invalid/v1"),
        credentials = ProviderCredentials(
            listOf(
                ApiKeyEntry("first", "router", "router-secret", router),
                ApiKeyEntry("inactive", "old", "old-secret", openAi),
                ApiKeyEntry("selected", "current", "current-secret", openAi),
            ),
            mapOf(openAi to "selected", router to "first"),
        ),
        readable = true,
    )

    @Test fun legacyDefaultUsesOneActiveOpenAiConnectionRegardlessOfOrder() {
        val resolved = model.resolveEmbeddingConnection { connections }
        assertEquals("current-secret", resolved.remoteApiKey)
        assertEquals("https://gateway.invalid/v1", resolved.remoteBaseUrl)
        assertFalse(resolved.toString().contains("secret"))
        val saved = checkNotNull(connections.embeddingEndpoint(router))
        assertEquals("router-secret", saved.key)
        assertEquals(ModelServiceUrls.OPEN_ROUTER, saved.baseUrl)
        assertFalse(saved.toString().contains("secret"))
    }

    @Test fun disabledMissingCrossOwnerOrAmbiguousActiveKeyCannotSelectTheFirstSavedKey() {
        for (catalog in listOf(
            connections.copy(readable = false),
            connections.copy(listed = listOf(router)),
            connections.copy(credentials = connections.credentials.copy(activeIds = emptyMap())),
            connections.copy(credentials = connections.credentials.copy(activeIds = mapOf(openAi to "first"))),
            connections.copy(credentials = connections.credentials.copy(
                keys = connections.credentials.keys + connections.credentials.keys.last(),
            )),
        )) {
            assertNull(catalog.embeddingEndpoint(openAi))
            assertSame(model, model.resolveEmbeddingConnection { catalog })
        }
    }

    @Test fun customPresetNeverSendsItsKeyToAnUnrelatedDefaultUrl() {
        val name = "Mistral"
        val catalog = connections.copy(
            listed = listOf(name), custom = listOf(CustomProviderConfig(name)),
            credentials = ProviderCredentials(listOf(ApiKeyEntry("id", name, "key", name)), mapOf(name to "id")),
        )
        assertNull(catalog.embeddingEndpoint(name))
        val explicit = catalog.copy(urls = mapOf(name to "https://custom.invalid"))
        assertEquals("https://custom.invalid", explicit.embeddingEndpoint(name)?.baseUrl)
        assertNull(explicit.embeddingEndpoint("mistral"))
    }

    @Test fun explicitUrlsAndStandaloneCredentialsNeverConsultChatProviders() {
        val explicit = model.copy(remoteBaseUrl = "https://custom.invalid")
        for (config in listOf(
            explicit, explicit.copy(remoteApiKey = "independent"),
            model.copy(remoteBaseUrl = "http://localhost:11434/v1"),
            model.copy(type = EmbeddingModelType.LOCAL),
        )) {
            assertSame(config, config.resolveEmbeddingConnection { error("must not read credentials") })
        }
        val legacy = model.copy(remoteApiKey = "independent")
        assertEquals(
            legacy.copy(remoteBaseUrl = ModelServiceUrls.OPENAI),
            legacy.resolveEmbeddingConnection { error("must not consult mutable provider overrides") },
        )
    }
}
