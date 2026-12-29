package com.newoether.agora.viewmodel

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GenerationForegroundLeaseGateTest {
    private val main = StandardTestDispatcher()
    private val events = mutableListOf<String>()
    private val lease = GenerationForegroundLease { events += "release" }

    @Before fun setup() = Dispatchers.setMain(main)
    @After fun teardown() = Dispatchers.resetMain()

    @Test fun localGenerationContinuesWithoutLeaseWhenForegroundServiceIsUnavailable() = runTest {
        lease.use {
            it.acquire(managedExternally = false) { events += "attempt"; false }
            events += "continue"
        }
        assertEquals(listOf("attempt", "continue"), events)
    }

    @Test fun successfulLeaseReleasesOnlyOnceEvenWhenCompletionClosesBeforeNotification() = runTest {
        lease.use {
            it.acquire(managedExternally = false) { events += "start"; true }
            it.close()
            events += "notify"
        }
        assertEquals(listOf("start", "release", "notify"), events)
    }

    @Test fun externallyManagedGenerationDoesNotAcquireAgoraLease() = runTest {
        lease.use { it.acquire(managedExternally = true) { events += "start"; true } }
        assertTrue(events.isEmpty())
    }

    @Test fun cancellationBeforeDispatchBackFromMainCannotLoseTheAcquiredLease() = runTest {
        val task = launch(StandardTestDispatcher(testScheduler)) {
            try {
                lease.acquire(managedExternally = false) {
                    events += "start"
                    // Cancel before Main returns the successful platform response to the worker.
                    cancel()
                    true
                }
                events += "unexpected return"
            } finally {
                lease.use { events += "finalize" }
            }
        }
        task.join()
        assertTrue(task.isCancelled)
        assertEquals(listOf("start", "finalize", "release"), events)
    }

    @Test fun failedFinalizationBeforePresentationCannotLeakTheLease() = runTest {
        lease.acquire(managedExternally = false) { true }
        val failure = IllegalStateException("terminal write")
        val result = runCatching { lease.use { throw failure } }
        assertSame(failure, result.exceptionOrNull())
        assertEquals(listOf("release"), events)
    }
}
