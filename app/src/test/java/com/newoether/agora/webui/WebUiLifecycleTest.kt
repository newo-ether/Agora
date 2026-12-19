package com.newoether.agora.webui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class WebUiLifecycleTest {
    @Test
    fun stopDoesNotBlockTheCallerOrOvertakeAnInFlightStart() = runBlocking {
        withTimeout(5000) {
            val events = mutableListOf<String>()
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val lifecycle = WebUiLifecycle(this)
            lifecycle.submit {
                started.complete(Unit)
                release.await()
                events.add("start")
            }
            started.await()
            lifecycle.submit { events.add("stop") }
            val next = lifecycle.submit { events.add("next") }
            release.complete(Unit)
            next.join()
            assertEquals(listOf("start", "stop", "next"), events)
        }
    }
}
