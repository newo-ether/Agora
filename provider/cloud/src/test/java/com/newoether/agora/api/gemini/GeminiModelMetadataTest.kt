package com.newoether.agora.api.gemini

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
 * Gemini's model list reports the native prompt-side limit as `inputTokenLimit`; models without
 * it (and non-generation entries filtered out) stay unknown without breaking discovery.
 */
class GeminiModelMetadataTest {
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
    fun inputTokenLimitBecomesTheNativeContextWindowAndMissingStaysUnknown() {
        // Two calls are made below (metadata-aware and plain); both hit the same list.
        val listBody = """
            {
              "models": [
                {"name":"models/gemini-2.5-pro","displayName":"Gemini 2.5 Pro",
                 "supportedGenerationMethods":["generateContent"],"inputTokenLimit":1048576},
                {"name":"models/gemini-1.5-flash-8b","displayName":"Gemini 1.5 Flash 8B",
                 "supportedGenerationMethods":["generateContent"]},
                {"name":"models/gemini-string-limit","displayName":"String Limit",
                 "supportedGenerationMethods":["generateContent"],"inputTokenLimit":"1048576"},
                {"name":"models/imagen-3.0-generate-002","displayName":"Imagen",
                 "supportedGenerationMethods":["predict"]}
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

            assertEquals(
                listOf("gemini-2.5-pro", "gemini-1.5-flash-8b", "gemini-string-limit"),
                discovered.map { it.id },
            )
            val windows = discovered.associate { it.id to it.contextWindowTokens }
            assertEquals(1_048_576, windows["gemini-2.5-pro"])
            assertNull(windows["gemini-1.5-flash-8b"])
            // Numeric strings are accepted, matching the OpenAI-compatible parser semantics.
            assertEquals(1_048_576, windows["gemini-string-limit"])

            // The plain path still yields the same IDs.
            val ids = runBlocking { provider.fetchModels(apiKey = "secret", baseUrl = null) }
            assertEquals(discovered.map { it.id }, ids)
            assertEquals(2, requests.size)
            requests.forEach { request ->
                assertEquals("GET /v1beta/models HTTP/1.1", request.first)
                assertEquals("secret", request.second["x-goog-api-key"])
            }
        }
    }

    private fun testProvider(baseUrl: String): GeminiProvider =
        GeminiProvider(name = "TestGemini", defaultBaseUrl = baseUrl)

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
        val worker = thread(name = "gemini-metadata-test-server", isDaemon = true) {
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
            block("http://127.0.0.1:${server.localPort}/v1beta", requests)
        } finally {
            server.close()
            worker.join(5_000)
        }

        assertFalse("HTTP server did not finish", worker.isAlive)
        assertNull(serverFailure.get())
    }
}
