package com.newoether.agora.api.openai

import com.newoether.agora.api.GenerationError
import com.newoether.agora.api.ProviderConfig
import com.newoether.agora.api.StreamEvent
import com.newoether.agora.api.util.RequestFormatException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class TinfoilProviderTest : OpenAiSseTestFixture() {

    private class FakeTransportFactory(
        private val serverOrigin: String,
        private val verified: AtomicInteger,
    ) : TinfoilTransportFactory {
        private val client = OkHttpClient()

        override suspend fun connect(host: String): TinfoilTransport {
            val callFactory = object : Call.Factory {
                override fun newCall(request: Request): Call {
                    val query = request.url.encodedQuery?.let { "?$it" }.orEmpty()
                    val target = serverOrigin + request.url.encodedPath + query
                    return client.newCall(request.newBuilder().url(target).build())
                }
            }
            return TinfoilTransport(
                callFactory = callFactory,
                origin = serverOrigin,
                ensureVerified = { verified.incrementAndGet(); Unit },
                close = {},
            )
        }
    }

    @Test
    fun streamingUsesAttestedCallFactory() {
        SseServer(1, 200, null) { socket, _ ->
            socket.writeContentSse("hello", "stop")
            socket.writeSse("[DONE]")
        }.use { server ->
            val verified = AtomicInteger()
            val provider = TinfoilProvider(
                FakeTransportFactory(server.baseUrl.removeSuffix("/v1"), verified),
            )
            val events = collect(
                provider,
                ProviderConfig(
                    apiKey = "test-key",
                    modelId = "gpt-oss-120b",
                    baseUrl = "https://inference.tinfoil.sh/v1",
                    thinkingEnabled = false,
                ),
            )

            assertTrue(events.any { it is StreamEvent.TextChunk && it.text == "hello" })
            assertTrue(verified.get() > 0)
            val request = server.requests.single()
            assertTrue(request.requestLine.contains("/v1/chat/completions"))
            assertTrue(request.body.contains("\"model\":\"gpt-oss-120b\""))
        }
    }

    @Test
    fun rejectsInsecureBaseUrlBeforeAnyNetwork() = runBlocking {
        val provider = TinfoilProvider(
            object : TinfoilTransportFactory {
                override suspend fun connect(host: String): TinfoilTransport =
                    error("Tinfoil transport must not be created")
            },
        )
        val events = provider.generateResponse(
            messages(),
            ProviderConfig(
                apiKey = "test-key",
                modelId = "gpt-oss-120b",
                baseUrl = "http://example.test/v1",
            ),
        ).toList()

        val error = events.filterIsInstance<StreamEvent.Error>().single().error
        assertTrue(error is GenerationError.RequestFormat)
    }

    @Test
    fun rejectsBlankApiKeyBeforeAnyNetwork() = runBlocking {
        val provider = TinfoilProvider(
            object : TinfoilTransportFactory {
                override suspend fun connect(host: String): TinfoilTransport =
                    error("Tinfoil transport must not be created")
            },
        )
        val events = provider.generateResponse(
            messages(),
            ProviderConfig(
                apiKey = "",
                modelId = "gpt-oss-120b",
                baseUrl = "https://inference.tinfoil.sh/v1",
            ),
        ).toList()

        val error = events.filterIsInstance<StreamEvent.Error>().single().error
        assertTrue(error is GenerationError.RequestFormat)
    }

    @Test
    fun fetchModelsRejectsInvalidBaseUrlBeforeAnyNetwork() = runBlocking {
        val provider = TinfoilProvider(
            object : TinfoilTransportFactory {
                override suspend fun connect(host: String): TinfoilTransport =
                    error("Tinfoil transport must not be created")
            },
        )
        try {
            provider.fetchModels("test-key", "https://example.test/no-v1")
            fail("Expected RequestFormatException")
        } catch (error: RequestFormatException) {
            assertEquals("Tinfoil", error.provider)
        }
    }
}
