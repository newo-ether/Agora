package com.newoether.agora.api.util

import com.newoether.agora.api.GenerationError
import com.newoether.agora.api.GenerationRetries
import com.newoether.agora.api.RetryCondition
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationRetryPlanTest {
    @Test
    fun optInErrorsNeverBorrowTransientSelections() {
        fun plan(vararg conditions: RetryCondition) =
            GenerationRetryPlan(GenerationRetries(conditions = conditions.toSet()))
        val defaults = GenerationRetryPlan(GenerationRetries())
        val cases = listOf(
            Triple(429, """{"error":{"code":"insufficient_quota","message":"overloaded"}}""", RetryCondition.QUOTA),
            Triple(401, "timeout", RetryCondition.AUTHENTICATION),
            Triple(400, "Invalid prompt: try again with a different prompt", RetryCondition.INVALID_PROMPT),
            Triple(503, "invalid request", RetryCondition.INVALID_REQUEST),
            Triple(507, "storage", RetryCondition.OTHER_HTTP),
        )
        for ((code, body, required) in cases) {
            assertFalse(body, defaults.allowsHttp(code, body, emptySet()))
            assertTrue(body, plan(required).allowsHttp(code, body, emptySet()))
            assertFalse(body, plan(*(RetryCondition.all - required).toTypedArray()).allowsHttp(code, body, emptySet()))
        }
        val error = GenerationError.Api(null, "unknown", "unclassified refusal")
        val stream = StreamTermination(false, null, true, toolCallInFlight = false, streamError = error)
        assertFalse(defaults.allows(stream))
        assertTrue(plan(RetryCondition.OTHER_PROVIDER).allows(stream))
        val all = plan(*RetryCondition.entries.toTypedArray())
        assertFalse(all.allows(stream.copy(alreadyReportedError = true)))
        assertFalse(all.allows(stream.copy(stopReason = "length")))
        assertFalse(all.allows(stream.copy(streamError = GenerationError.Cancelled)))
        assertFalse(all.allowsOpening(AttachmentUnavailableException("file changed")))
        val io = java.io.IOException("unclassified network failure")
        assertFalse(defaults.allowsOpening(io))
        assertTrue(plan(RetryCondition.OTHER_NETWORK).allowsOpening(io))
    }

    @Test
    fun certificateFailuresStayVerifiedAndExposeTheNestedReasonWithoutCertificateData() {
        val expired = java.security.cert.CertificateExpiredException("private certificate subject")
        val failure = javax.net.ssl.SSLHandshakeException("Chain validation failed").apply { initCause(expired) }
        val defaults = GenerationRetryPlan(GenerationRetries())
        assertEquals(null, defaults.openingError(failure))
        val plan = GenerationRetryPlan(GenerationRetries(conditions = setOf(RetryCondition.CERTIFICATE)))
        val error = plan.openingError(failure) as GenerationError.Unknown
        assertTrue(error.detail().contains("expired"))
        assertFalse(error.detail().contains("private"))
        assertFalse(plan.allowsOpening(java.io.IOException("connection reset")))
        assertTrue(plan.allowsOpening(javax.net.ssl.SSLPeerUnverifiedException("mismatch")))
    }

    @Test
    fun fixedWaitAndAutomaticScheduleRespectLongerServerRequests() {
        val automatic = GenerationRetryPlan(GenerationRetries(10))
        assertEquals(11, automatic.maxAttempts)
        assertEquals(5_000L, automatic.delayMillis(3))
        assertEquals(30_000L, automatic.delayMillis(10))
        val fixed = GenerationRetryPlan(GenerationRetries(10, 2))
        assertEquals(2_000L, fixed.delayMillis(1))
        assertEquals(2_000L, fixed.delayMillis(10, "1"))
        assertEquals(121_000L, fixed.delayMillis(4, "121"))
        assertEquals(2_000L, fixed.delayMillis(4, "bad"))
    }

    @Test
    fun unlimitedNeverOverflowsOrRelaxesHardFailures() {
        val plan = GenerationRetryPlan(GenerationRetries(GenerationRetries.UNLIMITED))
        assertTrue(plan.canAttemptAfter(Int.MAX_VALUE))
        assertEquals(Int.MAX_VALUE, plan.nextAttempt(Int.MAX_VALUE))
        assertEquals(30_000L, plan.delayMillis(Int.MAX_VALUE))
        assertEquals(60_000L, plan.delayMillis(11, "60"))
        assertFalse(plan.allowsHttp(401, "timeout", setOf(401)))
        assertFalse(GenerationRetryPlan(GenerationRetries(0)).canAttemptAfter(1))
    }

    @Test
    fun defaultsNeverOverrideHardFailuresAndSelectingNoneNeverReplays() {
        val all = GenerationRetryPlan(GenerationRetries())
        val none = GenerationRetryPlan(GenerationRetries(conditions = emptySet()))
        for (code in RetryCondition.byHttpCode.keys) {
            assertTrue(all.allowsHttp(code, "timeout", emptySet()))
            assertFalse(all.allowsHttp(code, "insufficient quota", emptySet()))
            assertFalse(none.allowsHttp(code, "overloaded", setOf(code)))
        }
        assertFalse(all.allowsHttp(401, "timeout", setOf(401)))
        assertFalse(all.allowsHttp(403, "too many requests", setOf(403)))
        assertFalse(none.allowsOpening(SocketTimeoutException()))
        val certificate = java.security.cert.CertificateException("failed to generate, timeout")
        assertEquals(null, certificate.asRetryableTransportError())
    }

    @Test
    fun streamCodesOutrankFallbackTextAndTimeoutDoesNotEnableDroppedRequests() {
        val timeout = GenerationRetryPlan(GenerationRetries(conditions = setOf(RetryCondition.TIMEOUT)))
        val gateway = GenerationRetryPlan(GenerationRetries(conditions = setOf(RetryCondition.BAD_GATEWAY)))
        assertTrue(timeout.allowsOpening(SocketTimeoutException()))
        assertFalse(timeout.allowsOpening(UnknownHostException()))
        val eof = StreamTermination(false, null, true, toolCallInFlight = false)
        assertFalse(timeout.allows(eof))
        assertTrue(timeout.allows(eof.copy(timedOut = true)))
        val stream = eof.copy(streamError = GenerationError.Api("502", null, "timeout"))
        assertFalse(timeout.allows(stream))
        assertTrue(gateway.allows(stream))
        assertFalse(gateway.allows(stream.copy(streamError = GenerationError.Api("502", null, "invalid api key"))))
    }
}
