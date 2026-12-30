package com.newoether.agora.viewmodel

import io.mockk.mockk
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class VoicePromptOwnershipTest {
    private val requests = GenerationRequestBuilder(
        mockk(), mockk(), mockk(), mockk(), mockk(), mockk(), mockk(),
    )

    @Test fun releasingAnOlderPageCannotClearTheNewOneOrReviveAnEarlierRegistration() {
        assertNull(requests.voicePromptFor("a"))
        val reader: (String) -> String? = { if (it == "a") "voice" else null }
        val first = requests.attachVoicePrompt(reader)
        val second = requests.attachVoicePrompt(reader)
        first.close()
        first.close()
        assertEquals("voice", requests.voicePromptFor("a"))
        assertNull(requests.voicePromptFor("b"))
        second.close()
        assertNull(requests.voicePromptFor("a"))
        val previous = requests.attachVoicePrompt(reader)
        requests.attachVoicePrompt { "next" }.close()
        assertNull(requests.voicePromptFor("a"))
        previous.close()
    }

    @Test fun oldReadOverlappingReplacementCannotPublishStaleVoiceGuidance() {
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val old = requests.attachVoicePrompt {
            started.countDown()
            check(resume.await(10, TimeUnit.SECONDS))
            "stale"
        }
        val pending = CompletableFuture.supplyAsync { requests.voicePromptFor("a") }
        try {
            assertTrue(started.await(10, TimeUnit.SECONDS))
            val latest = requests.attachVoicePrompt { "current" }
            old.close()
            resume.countDown()
            assertNull(pending.get(10, TimeUnit.SECONDS))
            assertEquals("current", requests.voicePromptFor("a"))
            latest.close()
        } finally {
            resume.countDown()
            old.close()
        }
    }
}
