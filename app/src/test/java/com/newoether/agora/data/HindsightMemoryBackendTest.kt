package com.newoether.agora.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        val gets = mutableListOf<RecordedRequest>()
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

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMillis: Long,
        ): HindsightHttpResponse {
            gets += RecordedRequest(url, "", headers, replaySafe = true, timeoutMillis)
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

    @Test
    fun recallCarriesTagsAndMatch() = runTest {
        val transport = FakeTransport()
        HindsightMemoryBackend(transport).recall(
            config, "q", tags = listOf("project:agora"), tagsMatch = "any",
        )
        val body = transport.requests.single().body
        assertTrue(body.contains("\"tags\":[\"project:agora\"]"))
        assertTrue(body.contains("\"tags_match\":\"any\""))
    }

    @Test
    fun retainCarriesDocumentIdAndTimestamp() = runTest {
        val transport = FakeTransport()
        HindsightMemoryBackend(transport).retain(
            config, "User said hi", documentId = "agora-c-3", timestamp = "2026-01-01T00:00:00Z",
        )
        val body = transport.requests.single().body
        assertTrue(body.contains("\"document_id\":\"agora-c-3\""))
        assertTrue(body.contains("\"timestamp\":\"2026-01-01T00:00:00Z\""))
    }

    @Test
    fun listBanksParsesBankEntries() = runTest {
        val transport = FakeTransport()
        transport.body = """{"banks":[{"bank_id":"agora","name":"Agora","fact_count":12}],"total":1}"""
        val result = HindsightMemoryBackend(transport).listBanks(config)
        assertTrue(result.isSuccess)
        assertEquals(listOf(HindsightBank("agora", "Agora", 12)), result.banks)
        assertEquals("http://localhost:8888/v1/default/banks", transport.gets.single().url)
    }

    @Test
    fun listBanksRequestsServerWithoutExplicitBankId() = runTest {
        val transport = FakeTransport()
        transport.body = """{"banks":[{"bank_id":"agora","name":"Agora","fact_count":1}]}"""
        val result = HindsightMemoryBackend(transport).listBanks(config.copy(bankId = ""))
        assertEquals(listOf(HindsightBank("agora", "Agora", 1)), result.banks)
        assertEquals(1, transport.gets.size)
    }

    @Test
    fun listBanksReportsRejectedCredentialsDistinctly() = runTest {
        val transport = FakeTransport()
        transport.code = 401
        transport.body = """{"detail":"bad key"}"""
        val result = HindsightMemoryBackend(transport).listBanks(config.copy(bankId = ""))
        assertNull(result.banks.firstOrNull())
        val error = requireNotNull(result.error)
        assertTrue(error.contains("401"))
        assertTrue(error.contains("the API key was rejected"))
        assertTrue(error.contains("bad key"))
        assertEquals(1, transport.gets.size)
    }

    @Test
    fun listBanksWithoutBaseUrlNeverTouchesTransport() = runTest {
        val transport = FakeTransport()
        val result = HindsightMemoryBackend(transport).listBanks(config.copy(baseUrl = ""))
        assertTrue(result.error!!.contains("not configured: set a base URL"))
        assertTrue(transport.gets.isEmpty())
    }

    @Test
    fun listMentalModelsFormatsItems() = runTest {
        val transport = FakeTransport()
        transport.body = """{"items":[{"id":"m1","name":"Prefs","content":"Likes tea","is_stale":true}],"total":1}"""
        val outcome = HindsightMemoryBackend(transport).listMentalModels(config, listOf("project:agora"), "all_strict")
        val text = (outcome as HindsightMemoryBackend.Outcome.Ok).text
        assertTrue(text.contains("### Prefs (stale)") && text.contains("Likes tea"))
        val request = transport.gets.single()
        assertTrue(request.url.contains("/mental-models?detail=content"))
        assertTrue(request.url.contains("tags=project%3Aagora"))
        assertTrue(request.url.contains("tags_match=all_strict"))
    }

    @Test
    fun refreshMentalModelPostsOperationEndpoint() = runTest {
        val transport = FakeTransport()
        transport.body = """{"operation_id":"op-1","status":"queued"}"""
        val outcome = HindsightMemoryBackend(transport).refreshMentalModel(config, "m1", full = true)
        val text = (outcome as HindsightMemoryBackend.Outcome.Ok).text
        assertTrue(text.contains("op-1"))
        val request = transport.requests.single()
        assertEquals(
            "http://localhost:8888/v1/default/banks/my-bank/mental-models/m1/refresh",
            request.url,
        )
        assertTrue(request.body.contains("\"mode\":\"full\""))
        assertFalse(request.replaySafe)
    }
}
