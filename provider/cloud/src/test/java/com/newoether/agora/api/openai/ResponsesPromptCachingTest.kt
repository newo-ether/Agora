package com.newoether.agora.api.openai

import com.newoether.agora.api.OAuthTokenSource
import com.newoether.agora.api.OpenAiResponsesRequest
import com.newoether.agora.api.OpenAiResponseStreamEvent
import com.newoether.agora.api.StreamEvent
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ResponsesPromptCachingTest {
    private val account = ChatGptProvider(object : OAuthTokenSource {
        override val signedIn = true
        override suspend fun accessToken() = "fixture"
        override suspend fun onUnauthorized() = false
    })
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private fun item(role: String) = json.parseToJsonElement(
        """{"type":"message","role":"$role","content":[{"type":"input_text","text":"hello"}]}""",
    ).jsonObject

    private val request = OpenAiResponsesRequest(
        model = "gpt-6.3-astra",
        input = listOf(item("developer"), item("developer"), item("user")),
        promptCacheKey = "conversation",
        serviceTier = "fast",
    )

    @Test fun keepsImplicitHistoryAndMarksOnlyEndOfDeveloperBlock() {
        val custom = CustomOpenAiProvider("relay", "https://example.org")
        for (provider in listOf(account, OpenAiProvider(), custom)) {
            val original = when (provider) {
                account -> chatGptResponsesRequest(request.copy(model = "gpt-6.2-sol"))
                custom -> request.copy(model = "openai/gpt-6.3-astra")
                else -> request
            }
            val cache = ResponsesPromptCaching(provider, CacheMarkerRejections())
            val result = cache.prepare(original)
            result.requireValidWireFormat(provider.name)
            val wire = json.encodeToJsonElement(OpenAiResponsesRequest.serializer(), result).jsonObject
            assertEquals("implicit", wire.getValue("prompt_cache_options").jsonObject["mode"]?.jsonPrimitive?.content)
            assertEquals(original.input.first(), result.input.first())
            assertEquals(original.input.last(), result.input.last())
            val part = result.input[1].getValue("content").jsonArray.last().jsonObject
            assertEquals("explicit", part.getValue("prompt_cache_breakpoint").jsonObject["mode"]?.jsonPrimitive?.content)
            assertEquals("hello", part.getValue("text").jsonPrimitive.content)
            assertFalse(cache.retryWithoutOptions(400, "invalid service_tier"))
            assertFalse(cache.retryWithoutOptions(500, "prompt_cache_options"))
            assertTrue(cache.retryWithoutOptions(400, "unknown parameter input[1].content[0].prompt_cache_breakpoint"))
            assertEquals(original, cache.prepare(original))
            assertFalse(cache.retryWithoutOptions(400, "prompt_cache_options"))
        }
    }

    @Test fun accountAstraUsesTheStableKeyWithoutProbingMarkers() {
        for (model in listOf("gpt-6.3-astra", "gpt-6.3-astra-2026-12-01", "GPT-6-3-ASTRA")) {
            val original = chatGptResponsesRequest(request.copy(model = model))
            val cache = ResponsesPromptCaching(account)
            assertEquals(original, cache.prepare(original))
            assertEquals("conversation", original.promptCacheKey)
            assertFalse(cache.retryWithoutOptions(400, "unsupported prompt_cache_options"))
        }
    }

    @Test fun rejectionIsScopedToProviderEndpointAndModelAndExpires() {
        var nanos = 0L
        val memory = CacheMarkerRejections { nanos }
        val endpoint = "https://example.org/v1/responses"
        fun policy() = ResponsesPromptCaching(OpenAiProvider(), memory)
        val cache = policy()
        assertNotNull(cache.prepare(request, endpoint).promptCacheOptions)
        assertFalse(cache.retryWithoutOptions(400, "prompt_cache_options present but service tier exceeds quota"))
        assertFalse(cache.retryWithoutOptions(400,
            """{"error":{"message":"unsupported service_tier"},"request":{"prompt_cache_options":{}}}"""))
        assertNotNull(policy().prepare(request, endpoint).promptCacheOptions)
        assertTrue(cache.retryWithoutOptions(400,
            """{"error":{"message":"prompt_cache_options is not supported on this model","code":"invalid_parameter"}}"""))
        val next = request.copy(promptCacheKey = "different-conversation")
        assertEquals(next, policy().prepare(next, endpoint))
        assertNotNull(policy().prepare(next, "$endpoint/other").promptCacheOptions)
        assertNotNull(policy().prepare(next.copy(model = "gpt-6.2-sol"), endpoint).promptCacheOptions)
        val custom = CustomOpenAiProvider("relay", endpoint)
        assertNotNull(ResponsesPromptCaching(custom, memory).prepare(next, endpoint).promptCacheOptions)
        nanos = java.util.concurrent.TimeUnit.HOURS.toNanos(6)
        assertNotNull(policy().prepare(next, endpoint).promptCacheOptions)
    }

    @Test fun optOutAndLegacyModelsDoNotSendNewFields() {
        val cache = ResponsesPromptCaching(CustomOpenAiProvider("relay", "https://example.org"))
        for (model in listOf("gpt-5.5", "gpt-5-2025-08-07", "other/gpt-test", "other-model")) {
            val old = request.copy(model = model)
            assertEquals(old, cache.prepare(old))
        }
        val off = request.copy(promptCacheKey = null)
        assertEquals(off, cache.prepare(off))
    }

    @Test fun completionReportsServerTierEvenWhenFastWasRequested() {
        val router = OpenAiResponsesEventRouter(json, requestedTier = "priority")
        val event = json.decodeFromString<OpenAiResponseStreamEvent>(
            """{"type":"response.completed","sequence_number":1,"response":{"status":"completed",
                "service_tier":"default","prompt_cache_retention":"24h","usage":{"input_tokens":22440,
                "input_tokens_details":{"cached_tokens":19456,"cache_write_tokens":0}}}}""",
        )
        val usage = router.route(event).filterIsInstance<StreamEvent.UsageUpdate>().single().usage
        assertEquals(19456, usage.cachedInputTokenCount)
        assertEquals("priority", usage.responseDetails?.requestedTier)
        assertEquals("default", usage.responseDetails?.actualTier)
        assertEquals("24h", usage.responseDetails?.retention)
    }
}
