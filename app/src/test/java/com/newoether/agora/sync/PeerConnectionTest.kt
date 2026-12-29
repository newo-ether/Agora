package com.newoether.agora.sync

import java.net.Socket
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PeerConnectionTest {
    @Test fun cancelledIntermediateRestartCannotBypassOlderCleanupOrForget() = runTest {
        val connection = PeerConnection()
        val release = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        lateinit var first: Socket
        val a = launch(start = CoroutineStart.UNDISPATCHED) {
            connection.open(120_000) { socket ->
                first = socket
                events += "A opened"
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        release.await()
                        events += "A cleaned"
                    }
                }
            }
        }
        try {
            a.cancel()
            connection.close()
            assertTrue(first.isClosed)
            val b = launch(start = CoroutineStart.UNDISPATCHED) {
                connection.open(120_000) { error("Cancelled restart entered exchange") }
            }
            b.cancelAndJoin()
            connection.close()
            val c = launch(start = CoroutineStart.UNDISPATCHED) {
                connection.open(120_000) {
                    assertFalse(it.isClosed)
                    events += "C opened"
                }
            }
            val forget = launch(start = CoroutineStart.UNDISPATCHED) {
                connection.awaitClosed()
                events += "forget"
            }
            assertEquals(listOf("A opened"), events)
            assertFalse(c.isCompleted)
            assertFalse(forget.isCompleted)
            release.complete(Unit)
            a.join()
            c.join()
            forget.join()
            assertEquals(listOf("A opened", "A cleaned", "C opened", "forget"), events)
        } finally {
            release.complete(Unit)
            a.cancelAndJoin()
            connection.close()
        }
    }
}
