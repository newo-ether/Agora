package com.newoether.agora.api.openai

import android.content.Context
import android.content.pm.ApplicationInfo
import com.newoether.agora.util.CloudDebugLog as DebugLog
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * OpenRouter reports per-model `context_length` on the same /v1/models list, while plain
 * OpenAI-compatible endpoints return only ids. Both shapes must keep working, and malformed
 * metadata must stay unknown without breaking model discovery.
 */
class BaseOpenAiProviderModelMetadataTest {
    private data class TestResponse(
        val status: String = "200 OK",
        val body: String,
    )

    @Before
    fun disableAndroidLoggingForJvmNetworkTests() {
        val context = mockk<Context>()
        every { context.applicationInfo } returns ApplicationInfo().apply { flags = 0 }
        DebugLog.forceEnabled = false
        DebugLog.init(context)
    }

    @Test
    fun openRouterStyleContextLengthIsParsedLenientlyPerModel() {
        // Two calls are made below (metadata-aware and plain); both hit the same list.
        val listBody = """
            {
              "data": [
                {"id":"model-number","context_length":278528},
                {"id":"model-string","context_length":"1048576"},
                {"id":"model-large","context_length":4194304},
                {"id":"model-limit","limit":{"context":4194304,"output":4194304}},
                {"id":"model-limit-text","limit":{"context":"huge"}},
                {"id":"model-missing"},
                {"id":"model-null","context_length":null},
                {"id":"model-zero","context_length":0},
                {"id":"model-negative","context_length":-5},
                {"id":"model-text","context_length":"huge"},
                {"id":"model-object","context_length":{"nested":1}},
                {"id":"model-oversized","context_length":9999999999999},
                {"id":"model-plain"}
              ]
            }
        """.trimIndent()
        withModelServer(
            responses = listOf(TestResponse(body = listBody), TestResponse(body = listBody)),
        ) { baseUrl, requests ->
            val provider = testProvider(baseUrl)
            val discovered = runBlocking {
                provider.fetchModelsWithMetadata(apiKey = "secret", baseUrl = null)
            }

            assertEquals(13, discovered.size)
            val windows = discovered.associate { it.id to it.contextWindowTokens }
            assertEquals(278_528, windows["model-number"])
            assertEquals(1_048_576, windows["model-string"])
            assertEquals(4_194_304, windows["model-large"])
            // OpenCode Go-style limit.context (verified live: subq-savant-1.4-free = 4M).
            assertEquals(4_194_304, windows["model-limit"])
            assertNull(windows["model-limit-text"])
            assertNull(windows["model-missing"])
            assertNull(windows["model-null"])
            assertNull(windows["model-zero"])
            assertNull(windows["model-negative"])
            assertNull(windows["model-text"])
            assertNull(windows["model-object"])
            assertNull(windows["model-oversized"])
            assertNull(windows["model-plain"])

            // The plain path is unchanged by metadata support.
            val ids = runBlocking { provider.fetchModels(apiKey = "secret", baseUrl = null) }
            assertEquals(13, ids.size)
            assertEquals(ids, ids.sorted())
            assertEquals(2, requests.size)
            requests.forEach { request ->
                assertEquals("GET /v1/models HTTP/1.1", request.first)
                assertEquals("Bearer secret", request.second["authorization"])
            }
        }
    }

    @Test
    fun idsOnlyListKeepsEveryContextWindowUnknown() {
        withModelServer(
            responses = listOf(
                TestResponse(
                    body = """{"object":"list","data":[{"id":"model-b"},{"id":"model-a"}]}""",
                ),
            ),
        ) { baseUrl, _ ->
            val discovered = runBlocking {
                testProvider(baseUrl).fetchModelsWithMetadata(apiKey = "", baseUrl = null)
            }
            assertEquals(listOf("model-a", "model-b"), discovered.map { it.id })
            discovered.forEach { model -> assertNull(model.contextWindowTokens) }
        }
    }

    @Test
    fun metadataFollowsTheSamePaginationAsPlainDiscovery() {
        withModelServer(
            responses = listOf(
                TestResponse(
                    body = """
                        {
                          "data": [{"id":"model-b","context_length":131072}],
                          "has_more": true,
                          "last_id": "cursor"
                        }
                    """.trimIndent(),
                ),
                TestResponse(
                    body = """
                        {
                          "data": [{"id":"model-a","context_length":278528},{"id":"model-b","context_length":999}],
                          "has_more": false
                        }
                    """.trimIndent(),
                ),
            ),
        ) { baseUrl, requests ->
            val discovered = runBlocking {
                testProvider(baseUrl).fetchModelsWithMetadata(apiKey = "secret", baseUrl = null)
            }

            // First occurrence wins, exactly like plain discovery.
            val windows = discovered.associate { it.id to it.contextWindowTokens }
            assertEquals(131_072, windows["model-b"])
            assertEquals(278_528, windows["model-a"])
            assertEquals(
                listOf(
                    "GET /v1/models HTTP/1.1",
                    "GET /v1/models?after=cursor HTTP/1.1",
                ),
                requests.map { it.first },
            )
        }
    }

    private fun testProvider(baseUrl: String): BaseOpenAiProvider =
        object : BaseOpenAiProvider() {
            override val name: String = "Test"
            override val defaultBaseUrl: String = baseUrl
        }

    private fun withModelServer(
        responses: List<TestResponse>,
        block: (baseUrl: String, requests: List<Pair<String, Map<String, String>>>) -> Unit,
    ) {
        val server = ServerSocket(0, responses.size, InetAddress.getByName("127.0.0.1")).apply {
            soTimeout = 5_000
        }
        val requests = Collections.synchronizedList(
            mutableListOf<Pair<String, Map<String, String>>>(),
        )
        val serverFailure = AtomicReference<Throwable?>(null)
        val worker = thread(name = "model-metadata-test-server", isDaemon = true) {
            try {
                responses.forEach { response ->
                    server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader()
                        val requestLine = reader.readLine()
                            ?: error("Missing HTTP request line")
                        val headers = buildMap {
                            while (true) {
                                val line = reader.readLine() ?: break
                                if (line.isEmpty()) break
                                val separator = line.indexOf(':')
                                if (separator > 0) {
                                    put(
                                        line.substring(0, separator).trim().lowercase(),
                                        line.substring(separator + 1).trim(),
                                    )
                                }
                            }
                        }
                        requests += requestLine to headers
                        val responseBytes = response.body.toByteArray()
                        val rawResponse = buildString {
                            append("HTTP/1.1 ${response.status}\r\n")
                            append("Content-Type: application/json\r\n")
                            append("Content-Length: ${responseBytes.size}\r\n")
                            append("Connection: close\r\n\r\n")
                            append(response.body)
                        }
                        socket.getOutputStream().apply {
                            write(rawResponse.toByteArray())
                            flush()
                        }
                    }
                }
            } catch (error: Throwable) {
                if (!server.isClosed) serverFailure.set(error)
            } finally {
                server.close()
            }
        }

        try {
            block("http://127.0.0.1:${server.localPort}/v1", requests)
        } finally {
            server.close()
            worker.join(5_000)
        }

        assertFalse("HTTP server did not finish", worker.isAlive)
        assertNull(serverFailure.get())
    }
}
