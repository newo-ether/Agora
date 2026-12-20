package com.newoether.agora.api.openai

import com.newoether.agora.api.HttpClient
import com.newoether.agora.api.ModelFetchHttpException
import com.newoether.agora.api.ProviderConfig
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCodeAccountProviderTest {
    private class Tokens : OpenCodeTokenSource {
        var rotations = 0
        override val signedIn = true
        override suspend fun session() = OpenCodeSession("token-$rotations", "org-test")
        override suspend fun onUnauthorized(): Boolean { rotations++; return true }
    }

    @Test fun pinsGoRequestsAndFiltersCatalogAfterOneRefresh() = runBlocking {
        val tokens = Tokens()
        val sessions = mutableListOf<String>()
        val provider = OpenCodeAccountProvider(tokens, "test") { url, headers ->
            assertEquals("https://opencode.ai/inference/go/v1/models", url)
            assertEquals("Bearer token-${tokens.rotations}", headers["Authorization"])
            assertEquals("org-test", headers["x-org-id"])
            assertEquals("Agora/test", headers["User-Agent"])
            sessions += headers.getValue("x-opencode-session")
            when (tokens.rotations) {
                0 -> HttpClient.TextResponse(401, "", false)
                else -> HttpClient.TextResponse(200, """{"data":[
                    {"id":"b","type":"chat"},{"id":"a","type":"chat"},{"id":"a","type":"chat"},
                    {"id":"c","type":"decision"},{"id":"d","type":"embedding"},{"id":"e"}]}""", true)
            }
        }
        assertEquals(listOf("a", "b"), provider.fetchModels("unused", "https://example.org"))
        assertEquals(1, tokens.rotations)
        assertEquals(2, sessions.size)
        assertTrue(sessions.distinct().single().isNotBlank())
        val custom = ProviderConfig("key", "m", baseUrl = "https://example.org", responsesApiEnabled = true)
        val pinned = provider.goConfig(custom)
        assertEquals("https://opencode.ai/inference/go/v1", pinned.baseUrl)
        assertEquals("", pinned.apiKey)
        assertFalse(pinned.responsesApiEnabled)
        assertTrue(!pinned.sessionId.isNullOrBlank())
        assertEquals("chat", provider.goConfig(custom.copy(sessionId = "chat")).sessionId)
        val imported = custom.copy(sessionId = "chat\nother")
        val safe = provider.goConfig(imported).sessionId
        assertTrue(!safe.isNullOrBlank() && '\n' !in safe)
        assertEquals(safe, provider.goConfig(imported).sessionId)
        assertEquals("https://opencode.ai/zen/go/v1", OpenCodeGoProvider().defaultBaseUrl)
    }

    @Test fun noFallbackAfterSubscriptionRejection() = runBlocking {
        val tokens = Tokens()
        var calls = 0
        val provider = OpenCodeAccountProvider(tokens, "test") { _, _ ->
            calls++
            HttpClient.TextResponse(403, "Subscription required", false)
        }
        val error = runCatching { provider.fetchModels("", null) }.exceptionOrNull()
        assertTrue(error is ModelFetchHttpException)
        assertEquals(1, calls)
        assertEquals(0, tokens.rotations)
    }
}
