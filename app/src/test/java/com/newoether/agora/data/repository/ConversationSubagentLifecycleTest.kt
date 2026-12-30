package com.newoether.agora.data.repository

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationSubagentLifecycleTest {
    private val lifecycle = ConversationSubagentLifecycle(MutableStateFlow(emptySet()))

    @Test fun anAlreadyCancelledJobAndAPrestartCancellationEachReleaseOnce() = runTest {
        var releases = 0
        val cancelled = Job().also { it.cancel() }
        assertTrue(lifecycle.tryRegister("child", cancelled) { releases++ })
        assertTrue(lifecycle.jobs.value.isEmpty())
        val lazy = launch(start = CoroutineStart.LAZY) { error("must not start") }
        assertTrue(lifecycle.tryRegister("child", lazy) { releases++ })
        assertSame(lazy, lifecycle.jobs.value["child"])
        lazy.cancelAndJoin()
        assertTrue(lifecycle.jobs.value.isEmpty())
        assertEquals(2, releases)
    }

    @Test fun competingReservationsAdmitOneAndRejectingOthersCannotReleaseIt() = runTest {
        val gate = CompletableDeferred<Unit>()
        val released = AtomicInteger()
        val contenders = List(16) { Job() }
        try {
            val results = contenders.map { job ->
                async(Dispatchers.Default) {
                    gate.await()
                    if (lifecycle.tryRegister("child", job) { released.incrementAndGet() }) job
                    else {
                        job.cancel()
                        null
                    }
                }
            }
            gate.complete(Unit)
            val winner = results.awaitAll().filterNotNull().single()
            assertSame(winner, lifecycle.jobs.value["child"])
            assertEquals(0, released.get())
            winner.complete()
            assertTrue(lifecycle.jobs.value.isEmpty())
            assertEquals(1, released.get())
        } finally {
            contenders.forEach { it.cancel() }
        }
    }

    @Test fun releasingTheOldReservationCanReenterWithANewOwner() {
        val old = Job()
        val next = Job()
        var releases = 0
        assertTrue(lifecycle.tryRegister("child", old) {
            assertTrue(lifecycle.tryRegister("child", next) { releases++ })
        })
        old.complete()
        assertSame(next, lifecycle.jobs.value["child"])
        assertFalse(old.complete())
        assertEquals(0, releases)
        next.complete()
        assertEquals(1, releases)
        assertTrue(lifecycle.jobs.value.isEmpty())
    }

    @Test fun rebindingManagerDoesNotReplaceTheCommittedWaitOutbox() = runTest {
        val events = mutableListOf<String>()
        lifecycle.terminal("no-manager")
        lifecycle.beforeDeletion("no-manager")
        lifecycle.bindManager({ events += "first $it" }) { events += "old delete $it" }
        lifecycle.bindWaitDelivery { parent, receipts -> events += "$parent ${receipts["child"]}" }
        lifecycle.terminal("a")
        lifecycle.bindManager({ events += "second $it" }) { events += "new delete $it" }
        lifecycle.terminal("b")
        lifecycle.beforeDeletion("b")
        lifecycle.waitCommitted("b", mapOf("child" to "receipt"))
        assertEquals(listOf("first a", "second b", "new delete b", "b receipt"), events)
    }
}
