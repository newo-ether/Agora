package com.newoether.agora.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsPublicationTest {
    @Test
    fun scopeCancelledBeforeCollectionDoesNotStrandReadinessOrPersistAnEdit() = runTest {
        val owner = Job().also { it.cancel() }
        val publication = SettingsFlowPublication(CoroutineScope(coroutineContext + owner))
        var persisted = false
        val option = publication.editable(MutableStateFlow(5), 0) { persisted = true }
        val outcome = runCatching { publication.awaitInitialLoad() }
        assertTrue(outcome.exceptionOrNull() is CancellationException)
        assertTrue(option.set(7).isCancelled)
        assertFalse(persisted)
    }

    @Test
    fun emptySourceFailsTheBarrierAndNeverAdmitsTheDefault() = runTest {
        val publication = SettingsFlowPublication(this)
        publication.hot(emptyFlow<Int>(), 0)
        val failure = runCatching { publication.awaitInitialLoad() }.exceptionOrNull()
        assertTrue(failure is NoSuchElementException)
    }

    @Test
    fun cancellingTheReaderDoesNotCancelOtherReadersOrAdmitAPartialSnapshot() = runTest {
        val owner = SupervisorJob(coroutineContext[Job])
        try {
            val publication = SettingsFlowPublication(CoroutineScope(coroutineContext + owner))
            val release = CompletableDeferred<Unit>()
            val stored = publication.hot(flow { release.await(); emit(3) }, 1)
            val impatient = async { publication.awaitInitialLoad() }
            val reader = async { publication.awaitInitialLoad(); stored.value }
            testScheduler.runCurrent()
            impatient.cancelAndJoin()
            assertFalse(reader.isCompleted)
            release.complete(Unit)
            assertEquals(3, reader.await())
        } finally {
            owner.cancelAndJoin()
        }
    }

    @Test
    fun rapidEditsQueueInCallOrderAndACancelledMiddleEditCannotUndoTheLast() = runTest {
        val owner = Job(coroutineContext[Job])
        try {
            val publication = SettingsFlowPublication(CoroutineScope(coroutineContext + owner))
            val source = MutableStateFlow(4)
            val writes = mutableListOf<Int>()
            val firstPersist = CompletableDeferred<Unit>()
            val option = publication.editable(source, 0) { value ->
                if (value == 1) firstPersist.await()
                writes.add(value)
                source.value = value
            }
            publication.awaitInitialLoad()
            val first = option.set(1)
            val cancelled = option.set(2)
            val last = option.set(3)
            testScheduler.runCurrent()
            assertEquals(4, option.state.value)
            assertTrue(writes.isEmpty())
            cancelled.cancelAndJoin()
            firstPersist.complete(Unit)
            joinAll(first, last)
            assertEquals(listOf(1, 3), writes)
            assertEquals(3, source.value)
            testScheduler.runCurrent()
            assertEquals(3, option.state.value)
        } finally {
            owner.cancelAndJoin()
        }
    }
}
