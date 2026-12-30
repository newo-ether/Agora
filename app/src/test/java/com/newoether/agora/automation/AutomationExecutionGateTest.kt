package com.newoether.agora.automation

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AutomationExecutionGateTest {
    @Test
    fun exclusiveImportWaitsForActiveExecutionAndBlocksNewOnes() = runTest {
        val gate = AutomationExecutionGate()
        val releaseFirst = CompletableDeferred<Unit>()
        val firstStarted = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()

        launch {
            gate.withExecution {
                events += "first-start"
                firstStarted.complete(Unit)
                releaseFirst.await()
                events += "first-end"
            }
        }
        firstStarted.await()
        val import = async {
            gate.withExclusiveImport(onQuiescing = { events += "quiesce" }) {
                events += "import"
            }
        }
        runCurrent()
        val second = async {
            gate.withExecution { events += "second" }
        }
        runCurrent()

        assertFalse(import.isCompleted)
        assertFalse(second.isCompleted)
        releaseFirst.complete(Unit)
        import.await()
        second.await()

        assertEquals(
            listOf("first-start", "quiesce", "first-end", "import", "second"),
            events,
        )
    }

    @Test
    fun cancelledExclusiveWaiterReopensGate() = runTest {
        val gate = AutomationExecutionGate()
        val releaseExecution = CompletableDeferred<Unit>()
        val executionStarted = CompletableDeferred<Unit>()
        val running = launch {
            gate.withExecution {
                executionStarted.complete(Unit)
                releaseExecution.await()
            }
        }
        executionStarted.await()
        val waitingImport = launch { gate.withExclusiveImport { error("must not run") } }
        runCurrent()
        waitingImport.cancel()
        waitingImport.join()
        releaseExecution.complete(Unit)
        running.join()

        var entered = false
        gate.withExecution { entered = true }
        assertTrue(entered)
    }

    @Test
    fun cancelledExecutionDrainsEvenWhenItsReleaseMustWaitForTheMutex() =
        cancelDuringContendedRelease(exclusive = false)

    @Test
    fun cancelledImportReopensAdmissionEvenWhenItsReleaseMustWaitForTheMutex() =
        cancelDuringContendedRelease(exclusive = true)

    private fun cancelDuringContendedRelease(exclusive: Boolean) = runTest {
        val gate = AutomationExecutionGate()
        // Normal bookkeeping holds this mutex only briefly. Force that exact interleaving
        // without production hooks, sleeps, or scheduling assumptions about other threads.
        val mutex = AutomationExecutionGate::class.java.getDeclaredField("mutex").let {
            it.isAccessible = true
            it.get(gate) as Mutex
        }
        val entered = CompletableDeferred<Unit>()
        val owner = launch {
            val hold: suspend () -> Unit = {
                entered.complete(Unit)
                awaitCancellation()
            }
            if (exclusive) gate.withExclusiveImport(block = hold) else gate.withExecution(hold)
        }
        entered.await()
        mutex.withLock {
            owner.cancel()
            runCurrent()
        }
        owner.join()
        val probe = launch {
            if (exclusive) gate.withExecution { } else gate.withExclusiveImport { }
        }
        try {
            runCurrent()
            assertTrue("The next opposite operation must be admitted", probe.isCompleted)
        } finally {
            probe.cancel()
        }
    }
}
