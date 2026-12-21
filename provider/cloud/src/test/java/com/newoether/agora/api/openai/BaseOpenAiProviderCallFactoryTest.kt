package com.newoether.agora.api.openai

import com.newoether.agora.api.ProviderConfig
import com.newoether.agora.api.StreamEvent
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class BaseOpenAiProviderCallFactoryTest : OpenAiSseTestFixture() {

    @Test
    fun usesProvidedCallFactory() {
        SseServer(1, 200, null) { socket, _ ->
            socket.writeContentSse("factory", "stop")
            socket.writeSse("[DONE]")
        }.use { server ->
            val client = OkHttpClient()
            val calls = AtomicInteger()
            val factory = object : Call.Factory {
                override fun newCall(request: Request): Call {
                    calls.incrementAndGet()
                    val query = request.url.encodedQuery?.let { "?$it" }.orEmpty()
                    val target = server.baseUrl.removeSuffix("/v1") + request.url.encodedPath + query
                    return client.newCall(request.newBuilder().url(target).build())
                }
            }
            val provider = object : BaseOpenAiProvider() {
                override val name = "test"
                override val defaultBaseUrl = "https://example.invalid/v1"
                override suspend fun callFactory(config: ProviderConfig): Call.Factory = factory
                override fun retryDelayMillis(attempt: Int) = 1L
            }

            val events = collect(
                provider,
                ProviderConfig(
                    apiKey = "",
                    modelId = "test-model",
                    baseUrl = "https://example.invalid/v1",
                    thinkingEnabled = false,
                ),
            )

            assertTrue(events.any { it is StreamEvent.TextChunk && it.text == "factory" })
            assertEquals(1, calls.get())
        }
    }

    @Test
    fun fatalTransportFailureIsNotRetried() = runBlocking {
        val attempts = AtomicInteger()
        val provider = object : BaseOpenAiProvider() {
            override val name = "test"
            override val defaultBaseUrl = "https://example.invalid/v1"
            override suspend fun callFactory(config: ProviderConfig): Call.Factory? {
                attempts.incrementAndGet()
                throw IllegalStateException("attestation failed")
            }
            override fun isFatalTransportFailure(cause: Throwable) = true
            override fun retryDelayMillis(attempt: Int) = 1L
        }

        val events = provider.generateResponse(
            messages(),
            ProviderConfig(
                apiKey = "",
                modelId = "test-model",
                baseUrl = "https://example.invalid/v1",
            ),
        ).toList()

        assertEquals(1, attempts.get())
        assertTrue(events.any { it is StreamEvent.Error })
    }
}
