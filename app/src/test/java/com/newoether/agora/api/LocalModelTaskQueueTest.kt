package com.newoether.agora.api

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LocalModelTaskQueueTest {
    @Test
    fun `failed load and allocation error release before retry and preserve the failure`() = runTest {
        val events = mutableListOf<String>()
        val queue = LocalModelTaskQueue(onQueueIdle = { events += "idle" })
        val failure = OutOfMemoryError("fixture allocation")
        val close = { events += "close" }
        val first = queue.run { loadLocalResident<String>(close) { null } }
        assertEquals(null, first)
        val thrown = runCatching {
            queue.run { loadLocalResident<String>(close) { throw failure } }
        }.exceptionOrNull()
        assertTrue(thrown === failure)
        val success = queue.run { loadLocalResident(close) { events += "retry"; "loaded" } }
        assertEquals("loaded", success)
        assertEquals(listOf("close", "idle", "close", "idle", "retry", "idle"), events)
    }

    @Test
    fun `cancelled fast paths neither start native work nor unload the resident`() = runTest {
        var arrivals = 0
        val queue = LocalModelTaskQueue(onTaskArrived = { arrivals++ })
        val events = mutableListOf<String>()
        launch {
            cancel()
            queue.run { events += "inference" }
        }.join()
        launch {
            cancel()
            queue.runIfIdle { events += "unload" }
        }.join()

        queue.run { events += "next" }
        assertEquals(listOf("next"), events)
        assertEquals(1, arrivals)
    }

    @Test
    fun `waiting unload yields to admitted work even when ahead in the permit queue`() = runTest {
        val queue = LocalModelTaskQueue()
        val releaseFirst = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        launch { queue.run { releaseFirst.await() } }
        launch { assertFalse(queue.runIfIdle { events += "unload" }) }
        launch { queue.run { events += "embedding" } }
        runCurrent()
        releaseFirst.complete(Unit)
        advanceUntilIdle()
        assertTrue(queue.runIfIdle { events += "idle" })
        assertEquals(listOf("embedding", "idle"), events)
    }

    @Test
    fun `a detached stop cannot hit the next chat on the same engine`() = runTest {
        val queue = LocalModelTaskQueue()
        var stops = 0
        val cancelEngine = { stops++; Unit }
        val stale = queue.run { LocalChatCancellation(cancelEngine).also { it.retire() } }
        queue.run {
            val active = LocalChatCancellation(cancelEngine)
            stale.cancel()
            assertEquals(0, stops)
            active.cancel()
            active.retire()
        }
        assertEquals(1, stops)
    }

    @Test
    fun `waiters run in strict fifo order without overlap`() = runTest {
        val queue = LocalModelTaskQueue()
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        var active = 0

        launch {
            queue.run {
                assertEquals(0, active++)
                events += "first-start"
                firstStarted.complete(Unit)
                releaseFirst.await()
                events += "first-end"
                active--
            }
        }
        firstStarted.await()
        launch {
            queue.run {
                assertEquals(0, active++)
                events += "second"
                active--
            }
        }
        launch {
            queue.run {
                assertEquals(0, active++)
                events += "third"
                active--
            }
        }

        runCurrent()
        assertEquals(listOf("first-start"), events)
        releaseFirst.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("first-start", "first-end", "second", "third"), events)
        assertEquals(0, active)
    }

    @Test
    fun `cancelled waiter is removed without disturbing later work`() = runTest {
        var arrivals = 0
        var idleTransitions = 0
        val queue = LocalModelTaskQueue(
            onTaskArrived = { arrivals++ },
            onQueueIdle = { idleTransitions++ },
        )
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()

        launch {
            queue.run {
                events += "first"
                firstStarted.complete(Unit)
                releaseFirst.await()
            }
        }
        firstStarted.await()
        val cancelled = launch { queue.run { events += "cancelled" } }
        launch { queue.run { events += "last" } }

        runCurrent()
        cancelled.cancelAndJoin()
        assertEquals(0, idleTransitions)
        releaseFirst.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("first", "last"), events)
        assertEquals(3, arrivals)
        assertEquals(1, idleTransitions)
    }

    @Test
    fun `conditional idle maintenance shares the task permit`() = runTest {
        var idleSignals = 0
        val queue = LocalModelTaskQueue(onQueueIdle = { idleSignals++ })
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()

        launch {
            queue.run {
                events += "task-start"
                firstStarted.complete(Unit)
                releaseFirst.await()
                events += "task-end"
            }
        }
        firstStarted.await()
        assertFalse(queue.signalIdleIfEmpty())
        assertEquals(0, idleSignals)
        val maintenance = launch {
            assertTrue(queue.runIfIdle { events += "maintenance" })
        }

        runCurrent()
        assertEquals(listOf("task-start"), events)
        releaseFirst.complete(Unit)
        maintenance.join()

        assertEquals(listOf("task-start", "task-end", "maintenance"), events)
        assertEquals(1, idleSignals)
    }

    @Test
    fun `only context constructing parameters belong to resident identity`() {
        val path = "C:/models/model.gguf"

        assertEquals(
            LocalModelIdentity.Chat(path, 2048, 4, "q8_0"),
            LocalModelIdentity.Chat(path, 2048, 4, "q8_0"),
        )
        assertNotEquals(
            LocalModelIdentity.Chat(path, 2048, 4, "q8_0"),
            LocalModelIdentity.Chat(path, 4096, 4, "q8_0"),
        )
        assertNotEquals(
            LocalModelIdentity.Chat(path, 2048, 4, "q8_0"),
            LocalModelIdentity.Chat(path, 2048, 8, "q8_0"),
        )
        assertNotEquals(
            LocalModelIdentity.Chat(path, 2048, 4, "q8_0"),
            LocalModelIdentity.Chat(path, 2048, 4, "f16"),
        )
        assertNotEquals(
            LocalModelIdentity.Chat(path, 2048, 4, "q8_0") as LocalModelIdentity,
            LocalModelIdentity.Embedding(path),
        )
    }

    @Test fun inFlightStopDrainsBeforeNextAdmissionAndIdleUnload() = runBlocking {
        withTimeout(5_000) {
            val queue = LocalModelTaskQueue()
            val active = CompletableDeferred<LocalChatCancellation>()
            val entered = CompletableDeferred<Unit>()
            val retiring = CompletableDeferred<Unit>()
            val proceed = CountDownLatch(1)
            val events = mutableListOf<String>()
            val cancelled = AtomicBoolean()
            val first = launch(Dispatchers.IO) {
                queue.run {
                    val handle = LocalChatCancellation {
                        entered.complete(Unit)
                        check(proceed.await(4, TimeUnit.SECONDS))
                        cancelled.set(true)
                        events += "cancel"
                    }
                    active.complete(handle)
                    entered.await()
                    retiring.complete(Unit)
                    handle.retire()
                    events += "retire"
                }
            }
            val stale = active.await()
            val stop = launch(Dispatchers.IO) { stale.cancel() }
            val next = try {
                retiring.await()
                assertFalse(first.isCompleted)
                assertFalse(stop.isCompleted)
                launch(start = CoroutineStart.UNDISPATCHED) {
                    queue.run {
                        assertTrue(cancelled.getAndSet(false))
                        stale.cancel()
                        assertFalse(cancelled.get())
                        events += "next"
                    }
                }
            } finally {
                proceed.countDown()
            }
            first.join()
            stop.join()
            next.join()
            assertTrue(queue.runIfIdle { events += "unload" })
            assertEquals(listOf("cancel", "retire", "next", "unload"), events)
        }
    }
}
