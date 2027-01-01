package com.newoether.agora.api.openai

import com.newoether.agora.api.GenerationError
import com.newoether.agora.api.GenerationRetries
import com.newoether.agora.api.RetryCondition
import com.newoether.agora.api.StreamEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResponsesStreamErrorRetryTest : OpenAiSseTestFixture() {
    private val success = """data: {"type":"response.completed","sequence_number":1,"response":{"status":"completed"}}"""
    private val bare = """data: {"type":"error","sequence_number":1}"""
    private val fallback = GenerationError.Api(null, "responses_error", "Provider reported a Responses stream error")
    private val upstream = GenerationRetries(count = 2, conditions = setOf(RetryCondition.UPSTREAM))

    private fun events(vararg lines: String, retries: GenerationRetries = upstream) =
        collectWithMockedStream(lines.toList(), responsesApiEnabled = true, retries = retries)

    @Test
    fun certificateAndOtherIoFailuresReachTheSameOptInLoopBeforeAndAfterHeaders() {
        val failures = listOf(
            javax.net.ssl.SSLHandshakeException("Chain validation failed").apply {
                initCause(java.security.cert.CertificateExpiredException())
            } to RetryCondition.CERTIFICATE,
            java.io.IOException("unclassified transport error") to RetryCondition.OTHER_NETWORK,
        )
        for ((failure, condition) in failures) {
            for (opening in listOf(true, false)) {
                fun attempt(options: GenerationRetries) = collectWithMockedStream(
                    if (opening) listOf(success) else listOf(failure, success), responsesApiEnabled = true,
                    openingFailures = if (opening) listOf(failure) else emptyList(), retries = options,
                )
                val initial = attempt(GenerationRetries())
                assertTrue(initial.none { it is StreamEvent.Retrying })
                assertEquals(1, initial.filterIsInstance<StreamEvent.Error>().size)
                val retried = attempt(GenerationRetries(count = 1, conditions = setOf(condition)))
                assertEquals(1, retried.filterIsInstance<StreamEvent.Retrying>().size)
                assertTrue(retried.none { it is StreamEvent.Error })
            }
        }
    }

    @Test
    fun upstreamInvalidPromptRequiresExplicitSelectionAndKeepsTheAttemptLimit() {
        val rejected = """data: {"type":"error","code":"upstream_error","message":"Invalid prompt: your prompt was flagged as potentially violating our usage policy. Please try again with a different prompt."}"""
        assertTrue(events(rejected, success, retries = GenerationRetries()).none { it is StreamEvent.Retrying })
        val options = GenerationRetries(count = 1, conditions = setOf(RetryCondition.INVALID_PROMPT))
        val retried = events(rejected, success, retries = options)
        assertEquals(1, retried.filterIsInstance<StreamEvent.Retrying>().size)
        assertTrue(retried.none { it is StreamEvent.Error })
        val exhausted = events(rejected, rejected, success, retries = options)
        assertEquals(1, exhausted.filterIsInstance<StreamEvent.Retrying>().size)
        assertEquals(1, exhausted.filterIsInstance<StreamEvent.Error>().size)
    }

    @Test
    fun topLevelErrorRetainsDiagnosticAndResetsOnlyThePartialAttempt() {
        val result = events(
            """data: {"type":"response.output_text.delta","sequence_number":1,"delta":"partial"}""",
            """data: {"type":"error","sequence_number":2,"code":"server_error","message":"Backend failed","param":null}""",
            success,
        )
        val retry = result.filterIsInstance<StreamEvent.Retrying>().single()
        assertTrue(retry.resetCurrentAttempt)
        assertEquals(GenerationError.Api("server_error", "responses_error", "Backend failed"), retry.error)
        assertTrue(result.none { it is StreamEvent.Error })
    }

    @Test
    fun nestedAndMixedRelayFieldsSurvive() {
        val result = events(
            """data: {"type":"error","sequence_number":1,"error":{"code":"internal_error","type":"relay","message":"Busy"}}""",
            """data: {"type":"error","sequence_number":1,"message":"Retry later","error":{"code":"server_error"}}""",
            success,
        )
        assertEquals(
            listOf(
                GenerationError.Api("internal_error", "relay", "Busy"),
                GenerationError.Api("server_error", "responses_error", "Retry later"),
            ),
            result.filterIsInstance<StreamEvent.Retrying>().map { it.error },
        )
        assertTrue(result.none { it is StreamEvent.Error })
    }

    @Test
    fun detailFreeErrorsUseOnlyUpstreamAndStopAtConfiguredLimit() {
        val empty = """data: {"type":"error","sequence_number":1,"code":null,"message":" ","error":{"message":null}}"""
        val result = events(bare, empty, bare, success)
        val retries = result.filterIsInstance<StreamEvent.Retrying>()
        assertEquals(listOf(1, 2), retries.map { it.attempt })
        assertTrue(retries.all { it.maxAttempts == 2 && it.error == fallback })
        assertEquals(fallback, result.filterIsInstance<StreamEvent.Error>().single().error)
        for (options in listOf(upstream.copy(count = 0), upstream.copy(conditions = RetryCondition.all - RetryCondition.UPSTREAM))) {
            val disabled = events(bare, success, retries = options)
            assertTrue(disabled.none { it is StreamEvent.Retrying })
            assertEquals(fallback, disabled.filterIsInstance<StreamEvent.Error>().single().error)
        }
    }

    @Test
    fun permanentFieldsOnEitherLevelWinEvenWithoutSequenceAndWithUnlimitedRetries() {
        val unlimited = GenerationRetries(count = GenerationRetries.UNLIMITED)
        val cases = listOf(
            """{"type":"error","code":"invalid_api_key","message":"Timeout"}""" to "invalid_api_key",
            """{"type":"error","sequence_number":1,"code":"invalid_request_error","message":"Overloaded"}""" to "invalid_request_error",
            """{"type":"error","sequence_number":1,"code":"server_error","message":"Busy","error":{"code":"insufficient_quota"}}""" to "insufficient_quota",
            """{"type":"error","sequence_number":1,"code":"forbidden","error":{"code":"server_error","message":"Busy"}}""" to "forbidden",
        )
        for ((json, code) in cases) {
            val result = events("data: $json", success, retries = unlimited)
            assertTrue(json, result.none { it is StreamEvent.Retrying })
            assertEquals(code, (result.filterIsInstance<StreamEvent.Error>().single().error as GenerationError.Api).code)
        }
    }

    @Test
    fun explicitUnknownFailuresAndIncompleteResponsesDoNotGetFallbackRetries() {
        for (json in listOf(
            """{"type":"error","sequence_number":1,"code":"provider_rejected"}""",
            """{"type":"error","sequence_number":1,"message":"Request rejected"}""",
            """{"type":"response.failed","sequence_number":1,"response":{"status":"failed"}}""",
            """{"type":"response.incomplete","sequence_number":1,"response":{"status":"incomplete"}}""",
        )) {
            val result = events("data: $json", success, retries = GenerationRetries())
            assertTrue(json, result.none { it is StreamEvent.Retrying })
            assertTrue(result.filterIsInstance<StreamEvent.Error>().single().error is GenerationError.Api)
        }
    }
}
