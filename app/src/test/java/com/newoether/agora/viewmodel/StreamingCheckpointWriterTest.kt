package com.newoether.agora.viewmodel

import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.Participant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingCheckpointWriterTest {
    @Test
    fun ordinaryUpdatesConflateWhileFlushWaitsForNewestDurableSnapshot() = runBlocking {
        val firstWriteStarted = CompletableDeferred<Unit>()
        val releaseFirstWrite = CompletableDeferred<Unit>()
        val persisted = mutableListOf<String>()
        var first = true
        val writer = StreamingCheckpointWriter(
            scope = this,
            persist = { message ->
                if (first) {
                    first = false
                    firstWriteStarted.complete(Unit)
                    releaseFirstWrite.await()
                }
                synchronized(persisted) { persisted += message.text }
                true
            },
            onFailure = { throw AssertionError(it) },
        )

        writer.enqueue(message("one"))
        firstWriteStarted.await()
        // These calls are synchronous even though the Room writer is deliberately blocked.
        writer.enqueue(message("two"))
        writer.enqueue(message("three"))
        val flushed = async { writer.flush(message("four")) }
        releaseFirstWrite.complete(Unit)

        assertTrue(flushed.await())
        writer.cancelAndJoin()
        assertEquals("one", persisted.first())
        assertEquals("four", persisted.last())
        assertTrue(persisted.size <= 3)
    }

    @Test
    fun ordinaryPersistenceFailureDoesNotKillTheWriter() = runBlocking {
        val expected = IllegalStateException("ordinary checkpoint failed")
        val firstAttempted = CompletableDeferred<Unit>()
        val failures = mutableListOf<Exception>()
        val persisted = mutableListOf<String>()
        val writer = StreamingCheckpointWriter(
            scope = this,
            persist = { message ->
                if (message.text == "bad") {
                    firstAttempted.complete(Unit)
                    throw expected
                }
                persisted += message.text
                true
            },
            onFailure = failures::add,
        )

        writer.enqueue(message("bad"))
        firstAttempted.await()
        assertTrue(writer.flush(message("recovered")))
        writer.cancelAndJoin()

        assertEquals(listOf("recovered"), persisted)
        assertEquals(listOf(expected), failures)
    }

    @Test
    fun forcedPersistenceFailurePropagatesAndALaterFlushRecovers() = runBlocking {
        val expected = IllegalStateException("forced checkpoint failed")
        val failures = mutableListOf<Exception>()
        var failNext = true
        val writer = StreamingCheckpointWriter(
            scope = this,
            persist = {
                if (failNext) {
                    failNext = false
                    throw expected
                }
                true
            },
            onFailure = failures::add,
        )

        val failure = runCatching { writer.flush(message("fails")) }.exceptionOrNull()
        assertSame(expected, failure)
        assertTrue(writer.flush(message("recovers")))
        writer.cancelAndJoin()

        assertEquals(listOf(expected), failures)
    }

    @Test
    fun streamingCheckpointOwnerRechecksLatestIdentityAtTheWriterBoundary() = runBlocking {
        var latestChecks = 0
        val persisted = mutableListOf<String>()
        val checkpoints = StreamingMessageCheckpoints(
            scope = this,
            isLatestPersist = { ++latestChecks == 1 },
            persist = { message ->
                persisted += message.text
                true
            },
            onFailure = { throw AssertionError(it) },
        )

        checkpoints.persist(message("stale"), force = true)
        checkpoints.close()

        assertTrue(latestChecks >= 2)
        assertTrue(persisted.isEmpty())
    }

    @Test
    fun throttledLazyCheckpointDoesNotBuildGrowingSnapshot() = runBlocking {
        var now = 1_000L
        var snapshotsBuilt = 0
        val checkpoints = StreamingMessageCheckpoints(
            scope = this,
            isLatestPersist = { true },
            persist = { true },
            onFailure = { throw AssertionError(it) },
            nowMs = { now },
        )

        checkpoints.persistLazy {
            snapshotsBuilt++
            message("first")
        }
        checkpoints.persistLazy {
            snapshotsBuilt++
            message("suppressed")
        }
        now += 1_000L
        checkpoints.persistLazy {
            snapshotsBuilt++
            message("second")
        }
        checkpoints.close()

        assertEquals(2, snapshotsBuilt)
    }

    @Test
    fun parentCancellationSettlesWaitingAndFutureFlushes() = runBlocking {
        val parent = Job()
        val entered = CompletableDeferred<Unit>()
        val writer = StreamingCheckpointWriter(CoroutineScope(parent), persist = {
            entered.complete(Unit)
            awaitCancellation()
        }, onFailure = { throw AssertionError(it) })
        val pending = async { runCatching { writer.flush(message("waiting")) } }
        entered.await()
        parent.cancelAndJoin()
        try {
            val failure = withTimeout(5_000L) { pending.await().exceptionOrNull() }
            assertTrue(failure is CancellationException)
            assertNull(writer.enqueue(message("late")))
            assertFalse(writer.flush(message("also late")))
        } finally {
            writer.cancelAndJoin()
        }
    }

    @Test
    fun disappearingTargetFailsAllQueuedBarriersWithoutRecreatingTheRow() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val attempts = mutableListOf<String>()
        val writer = StreamingCheckpointWriter(this, persist = {
            attempts += it.text
            entered.complete(Unit)
            release.await()
            false
        }, onFailure = { throw AssertionError(it) })
        try {
            writer.enqueue(message("first"))
            entered.await()
            val pending = List(16) { i ->
                async(start = CoroutineStart.UNDISPATCHED) { writer.flush(message("later-$i")) }
            }
            release.complete(Unit)
            assertTrue(withTimeout(5_000L) { pending.awaitAll() }.none { it })
            assertNull(writer.enqueue(message("revive")))
            assertEquals(listOf("first"), attempts)
        } finally {
            writer.cancelAndJoin()
        }
    }

    @Test
    fun concurrentProducersCannotOverwriteTheHighestSequence() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val persisted = mutableListOf<String>()
        val second = CompletableDeferred<Unit>()
        val writer = StreamingCheckpointWriter(this, persist = {
            entered.complete(Unit)
            release.await()
            persisted += it.text
            if (persisted.size == 2) second.complete(Unit)
            true
        }, onFailure = { throw AssertionError(it) })
        try {
            writer.enqueue(message("first"))
            entered.await()
            val requests = List(128) { i ->
                async(Dispatchers.Default) {
                    val text = "producer-$i"
                    checkNotNull(writer.enqueue(message(text))) to text
                }
            }.awaitAll()
            assertEquals(128, requests.map { it.first }.distinct().size)
            release.complete(Unit)
            withTimeout(5_000L) { second.await() }
            writer.cancelAndJoin()
            assertEquals(listOf("first", requests.maxBy { it.first }.second), persisted)
        } finally {
            writer.cancelAndJoin()
        }
    }

    @Test
    fun terminalCloseWaitsForAnAlreadyCommittingWriteAndRejectsLateOutput() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val writer = StreamingCheckpointWriter(this, persist = {
            withContext(NonCancellable) {
                entered.complete(Unit)
                release.await()
            }
            true
        }, onFailure = { throw AssertionError(it) })
        writer.enqueue(message("committing"))
        entered.await()
        val closing = async(start = CoroutineStart.UNDISPATCHED) { writer.cancelAndJoin() }
        try {
            assertFalse(closing.isCompleted)
            assertNull(writer.enqueue(message("late")))
        } finally {
            release.complete(Unit)
            closing.await()
        }
    }

    private fun message(text: String) = ChatMessage(
        id = "model",
        text = text,
        participant = Participant.MODEL,
    )
}
