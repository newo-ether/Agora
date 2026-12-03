package com.newoether.agora.mcp

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpOAuthTest {
    @Test
    fun challengeParsesNotionHeader() {
        val challenge = parseOAuthChallenge(
            "Bearer realm=\"OAuth\", " +
                "resource_metadata=\"https://mcp.notion.com/.well-known/oauth-protected-resource/mcp\", " +
                "scope=\"default\"",
        )
        assertEquals(
            "https://mcp.notion.com/.well-known/oauth-protected-resource/mcp",
            challenge.resourceMetadataUrl,
        )
        assertEquals("default", challenge.scope)
    }

    @Test
    fun challengeWithoutBearerParametersIsEmpty() {
        val challenge = parseOAuthChallenge("Bearer")
        assertEquals(null, challenge.resourceMetadataUrl)
        assertEquals(null, challenge.scope)
    }

    @Test
    fun protectedResourceMetadataUsesPathInsertion() {
        val urls = protectedResourceMetadataUrls("https://mcp.notion.com/mcp".toHttpUrl())
        assertEquals(
            "https://mcp.notion.com/.well-known/oauth-protected-resource/mcp",
            urls.first().toString(),
        )
    }

    @Test
    fun authorizationServerMetadataUsesPathInsertion() {
        val urls = authorizationServerMetadataUrls("https://auth.example.com/tenant".toHttpUrl())
        assertEquals(
            "https://auth.example.com/.well-known/oauth-authorization-server/tenant",
            urls.first().toString(),
        )
    }

    @Test
    fun accessTokenFreshnessHonoursExpirySkew() {
        assertTrue(isMcpAccessTokenFresh(expiresAt = 0L, now = 1_000L))
        assertFalse(isMcpAccessTokenFresh(expiresAt = 30_000L, now = 1_000L))
        assertTrue(isMcpAccessTokenFresh(expiresAt = 300_000L, now = 1_000L))
    }

    @Test
    fun bearerTokensOnlyTravelOverSecureEndpoints() {
        assertTrue(isSecureOAuthUrl("https://mcp.notion.com/mcp"))
        assertTrue(isSecureOAuthUrl("http://127.0.0.1:8787/mcp"))
        assertFalse(isSecureOAuthUrl("http://mcp.example.com/mcp"))
    }
}
