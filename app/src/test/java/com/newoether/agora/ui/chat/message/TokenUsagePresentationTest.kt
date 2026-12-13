package com.newoether.agora.ui.chat.message

import com.newoether.agora.model.TokenUsage
import org.junit.Assert.assertEquals
import org.junit.Test

class TokenUsagePresentationTest {
    @Test fun cacheRateAndTierReflectTheCompleteRun() {
        val receipt = com.newoether.agora.model.ResponseDetails.fromWire("priority", "default", "24h")!!
        val first = TokenUsage(100, 100, 25, responseDetails = receipt)
        val next = TokenUsage(300, 300, 175, responseDetails = receipt.copy(actualTier = "priority"))
        val combined = first.plusRequest(next)
        assertEquals(0.5, tokenUsagePresentation(combined).cacheHitFraction)
        assertEquals("mixed", combined.responseDetails?.actualTier)
        assertEquals("priority", combined.responseDetails?.requestedTier)
        assertEquals("24h", combined.responseDetails?.retention)
        assertEquals(null, first.plusRequest(TokenUsage(100)).responseDetails)
        assertEquals(null, tokenUsagePresentation(TokenUsage(0, 0, 0)).cacheHitFraction)
        assertEquals(null, tokenUsagePresentation(TokenUsage(5, 5, 6)).cacheHitFraction)
        assertEquals(receipt, com.newoether.agora.model.ResponseDetails.decode(receipt.encode()))
        assertEquals(null, com.newoether.agora.model.ResponseDetails.decode("""{"actualTier":"untrusted"}"""))
    }

    @Test
    fun completeBreakdown_presentsInputCachedSubsetAndOutput() {
        val presentation = tokenUsagePresentation(
            TokenUsage(
                totalTokenCount = 140,
                inputTokenCount = 100,
                cachedInputTokenCount = 25,
                uncachedInputTokenCount = 75,
                outputTokenCount = 40,
            )
        )

        assertEquals(
            TokenUsagePresentation(
                input = 100,
                cachedInput = 25,
                output = 40,
            ),
            presentation,
        )
    }

    @Test
    fun unknownCacheSplit_remainsUnknownInsteadOfBecomingZero() {
        val presentation = tokenUsagePresentation(
            TokenUsage(
                totalTokenCount = 140,
                inputTokenCount = 100,
                outputTokenCount = 40,
            )
        )

        assertEquals(
            TokenUsagePresentation(
                input = 100,
                cachedInput = null,
                output = 40,
            ),
            presentation,
        )
    }

    @Test
    fun missingInputOrOutput_isDerivedFromReportedTotal() {
        assertEquals(
            TokenUsagePresentation(input = 100, cachedInput = null, output = 40),
            tokenUsagePresentation(
                TokenUsage(totalTokenCount = 140, inputTokenCount = 100),
            ),
        )
        assertEquals(
            TokenUsagePresentation(input = 100, cachedInput = null, output = 40),
            tokenUsagePresentation(
                TokenUsage(totalTokenCount = 140, outputTokenCount = 40),
            ),
        )
    }

    @Test
    fun legacyTotalOnlyUsage_doesNotInventInputOutputSplit() {
        val unknown = TokenUsagePresentation(input = null, cachedInput = null, output = null)
        assertEquals(unknown, tokenUsagePresentation(TokenUsage(totalTokenCount = 140)))
        assertEquals(unknown, tokenUsagePresentation(null))
    }
}
