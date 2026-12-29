package com.newoether.agora.speech

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SystemTtsConnectionTest {
    private val callbacks = mutableListOf<(Boolean) -> Unit>()
    private val released = mutableListOf<Int>()
    private val connection = SystemTtsConnection(
        create = { ready -> callbacks += ready; callbacks.size },
        dispose = { released += it },
    )

    @Test
    fun timeoutReleasesTheAttemptAndLateSuccessCannotReplaceTheRetry() = runTest {
        val stalled = async { runCatching { connection.obtain() } }
        runCurrent()
        advanceTimeBy(10_000L)
        runCurrent()
        assertTrue(stalled.await().exceptionOrNull() is TtsException)
        assertEquals(listOf(1), released)
        val next = async { connection.obtain() }
        runCurrent()
        callbacks[1](true)
        assertEquals(2, next.await())
        callbacks[0](true)
        callbacks[0](false)
        assertEquals(2, connection.current())
        assertEquals(2, connection.obtain())
        connection.shutdown()
        assertEquals(listOf(1, 2), released)
    }

    @Test
    fun oneCancelledWaiterDoesNotTearDownTheOther() = runTest {
        val listing = async { connection.obtain() }
        val speech = async { connection.obtain() }
        runCurrent()
        listing.cancelAndJoin()
        assertTrue(released.isEmpty())
        callbacks.single()(true)
        assertEquals(1, speech.await())
        connection.shutdown()
        assertEquals(listOf(1), released)
    }

    @Test
    fun shutdownDuringInitRejectsLateCallbacksAndReleasesExactlyOnce() = runTest {
        val pending = async { runCatching { connection.obtain() } }
        runCurrent()
        connection.shutdown()
        callbacks.single()(true)
        assertTrue(pending.await().exceptionOrNull() is TtsException)
        connection.shutdown()
        assertNull(connection.current())
        assertEquals(listOf(1), released)
    }

    @Test
    fun inlineStatusDoesNotDependOnConstructorReturningFirst() = runTest {
        val local = SystemTtsConnection(create = { ready -> ready(true); "ok" }, dispose = {})
        assertEquals("ok", local.obtain())
        local.shutdown()
    }
}
