package com.newoether.agora.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class HindsightMemoryBackendTest {

    private class RecordedRequest(
        val url: String,
        val body: String,
        val headers: Map<String, String>,
        val replaySafe: Boolean,
        val timeoutMillis: Long,
    )

    private class FakeTransport : HindsightHttpTransport {
        val requests = mutableListOf<RecordedRequest>()
        var code = 200
        var body = "{}"
        var failure: Exception? = null

        override suspend fun post(
            url: String,
            body: String,
            headers: Map<String, String>,
            replaySafe: Boolean,
            callTimeoutMillis: Long,
        ): HindsightHttpResponse {
            requests += RecordedRequest(url, body, headers, replaySafe, callTimeoutMillis)
            failure?.let { throw it }
            return HindsightHttpResponse(code = code, body = this.body)
        }
    }

    private val config = HindsightMemoryConfig(
        baseUrl = "http://localhost:8888/",
        bankId = "my-bank",
        apiKey = "hsk_test",
    )

    @Test
    fun recallPostsToRecallEndpointAndFormatsResults() = runTest {
        val transport = FakeTransport()
        transport.body = """{"results":[
            {"text":"Alice works at Google","type":"world","context":"career"},
            {"text":"Bob likes tea"}]}"""
        val backend = HindsightMemoryBackend(transport)

        val outcome = backend.recall(config, "Where does Alice work?", maxTokens = 512)

        assertTrue(outcome is HindsightMemoryBackend.Outcome.Ok)
        assertEquals(
            "- [world] Alice works at Google (career)\n- Bob likes tea",
            (outcome as HindsightMemoryBackend.Outcome.Ok).text,
        )
        val request = transport.requests.single()
        assertEquals("http://localhost:8888/v1/default/banks/my-bank/memories/recall", request.url)
        assertTrue(request.body.contains("\"query\":\"Where does Alice work?\""))
        assertTrue(request.body.contains("\"max_tokens\":512"))
        assertEquals("Bearer hsk_test", request.headers["Authorization"])
        assertTrue(request.replaySafe)
    }

    @Test
    fun emptyRecallReportsNoMatches() = runTest {
        val transport = FakeTransport()
        transport.body = """{"results":[]}"""
        val outcome = HindsightMemoryBackend(transport).recall(config, "anything")
        assertEquals("No matching memories.", (outcome as HindsightMemoryBackend.Outcome.Ok).text)
    }

    @Test
    fun retainPostsSingleItemWithoutReplay() = runTest {
        val transport = FakeTransport()
        val outcome = HindsightMemoryBackend(transport).retain(
            config, "User prefers dark mode.", context = "preferences", tags = listOf("app:agora"),
        )
        assertTrue(outcome is HindsightMemoryBackend.Outcome.Ok)
        val request = transport.requests.single()
        assertEquals("http://localhost:8888/v1/default/banks/my-bank/memories", request.url)
        assertTrue(request.body.contains("\"content\":\"User prefers dark mode.\""))
        assertTrue(request.body.contains("\"context\":\"preferences\""))
        assertTrue(request.body.contains("\"tags\":[\"app:agora\"]"))
        assertTrue(request.body.contains("\"async\":false"))
        assertFalse(request.replaySafe)
    }

    @Test
    fun reflectReturnsSynthesizedText() = runTest {
        val transport = FakeTransport()
        transport.body = """{"text":"## Summary"}"""
        val outcome = HindsightMemoryBackend(transport).reflect(config, "What do you know?", budget = "mid")
        assertEquals("## Summary", (outcome as HindsightMemoryBackend.Outcome.Ok).text)
        val request = transport.requests.single()
        assertEquals("http://localhost:8888/v1/default/banks/my-bank/reflect", request.url)
        assertTrue(request.body.contains("\"budget\":\"mid\""))
    }

    @Test
    fun reflectWithoutTextFails() = runTest {
        val transport = FakeTransport()
        transport.body = """{"usage":{"total_tokens":1}}"""
        val outcome = HindsightMemoryBackend(transport).reflect(config, "q")
        assertTrue(outcome is HindsightMemoryBackend.Outcome.Failed)
    }

    @Test
    fun rejectedApiKeyReportsFailure() = runTest {
        val transport = FakeTransport()
        transport.code = 401
        transport.body = "unauthorized"
        val outcome = HindsightMemoryBackend(transport).recall(config, "q")
        val message = (outcome as HindsightMemoryBackend.Outcome.Failed).message
        assertTrue(message.contains("HTTP 401") && message.contains("API key"))
    }

    @Test
    fun serverErrorIncludesDetail() = runTest {
        val transport = FakeTransport()
        transport.code = 500
        transport.body = "boom"
        val outcome = HindsightMemoryBackend(transport).recall(config, "q")
        val message = (outcome as HindsightMemoryBackend.Outcome.Failed).message
        assertTrue(message.contains("HTTP 500") && message.contains("boom"))
    }

    @Test
    fun unreachableServerIsUnavailable() = runTest {
        val transport = FakeTransport()
        transport.failure = IOException("connection refused")
        val outcome = HindsightMemoryBackend(transport).recall(config, "q")
        assertTrue(outcome is HindsightMemoryBackend.Outcome.Unavailable)
    }

    @Test
    fun incompleteConfigNeverTouchesTransport() = runTest {
        val transport = FakeTransport()
        val backend = HindsightMemoryBackend(transport)
        assertTrue(
            backend.recall(HindsightMemoryConfig(baseUrl = "", bankId = "b"), "q")
                is HindsightMemoryBackend.Outcome.Unavailable
        )
        assertTrue(
            backend.recall(HindsightMemoryConfig(baseUrl = "http://localhost", bankId = "  "), "q")
                is HindsightMemoryBackend.Outcome.Unavailable
        )
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun invalidBaseUrlIsUnavailable() = runTest {
        val transport = FakeTransport()
        val outcome = HindsightMemoryBackend(transport).recall(config.copy(baseUrl = "not-a-url"), "q")
        assertTrue(outcome is HindsightMemoryBackend.Outcome.Unavailable)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun blankApiKeyOmitsAuthorizationHeader() = runTest {
        val transport = FakeTransport()
        HindsightMemoryBackend(transport).recall(config.copy(apiKey = " "), "q")
        assertTrue(transport.requests.single().headers.isEmpty())
    }
}
