package com.newoether.agora.speech

import kotlinx.coroutines.CompletableDeferred
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceEngineSlotTest {
    @Test
    fun cancelledStartCannotAcquireTheMicrophoneEvenWithAnEmptySlot() = runBlocking {
        val slot = VoiceEngineSlot<String>({})
        var starts = 0
        launch {
            cancel()
            slot.startAfterTeardown { starts++ }
        }.join()
        assertEquals(0, starts)
    }

    @Test
    fun nextCallWaitsForEveryReleaseEvenWhenDispatchedOutOfOrder() = runBlocking {
        val tasks = ArrayDeque<Runnable>()
        val dispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                tasks.addLast(block)
            }
        }
        val events = mutableListOf<String>()
        val slot = VoiceEngineSlot<String>({ events += it }, CoroutineScope(dispatcher))
        slot.attach("first")
        slot.detachAndRelease()
        slot.discard("late")
        val open = launch(start = CoroutineStart.UNDISPATCHED) {
            slot.startAfterTeardown { events += "open" }
        }
        tasks.removeLast().run()
        assertTrue(events.isEmpty())
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        open.join()
        assertEquals(listOf("first", "late", "open"), events)
    }


    private class FakeEngine(private val failOnRelease: Boolean = false) {
        @Volatile
        var released = 0
            private set

        fun release() {
            released++
            if (failOnRelease) throw IllegalStateException("release failed")
        }
    }

    @Test
    fun repeatedExitReleasesTheEngineOnce() = runBlocking {
        val engine = FakeEngine()
        val slot = VoiceEngineSlot<FakeEngine>(releaseEngine = { it.release() })
        slot.attach(engine)

        slot.detachAndRelease()
        slot.awaitTeardown()
        // The hang-up button, the notification action, and ViewModel clearing can all reach the
        // same exit path. None of them may release (or join) the engine a second time.
        slot.detachAndRelease()
        slot.awaitTeardown()
        slot.detachAndRelease()

        assertEquals(1, engine.released)
        assertNull(slot.current())
    }

    @Test
    fun exitStillReleasesAfterTheUiScopeIsCancelled() = runBlocking {
        // onCleared() runs after viewModelScope is cancelled: a release launched there never runs.
        val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakeEngine()
        val slot = VoiceEngineSlot<FakeEngine>(releaseEngine = { it.release() })
        slot.attach(engine)
        uiScope.cancel()

        slot.detachAndRelease()
        slot.awaitTeardown()

        assertEquals(1, engine.released)
        uiScope.cancel()
    }

    @Test
    fun engineThatNeverBecameLiveIsStillReleased() = runBlocking {
        val engine = FakeEngine()
        val slot = VoiceEngineSlot<FakeEngine>(releaseEngine = { it.release() })

        slot.discard(engine)
        slot.awaitTeardown()

        assertEquals(1, engine.released)
        assertNull(slot.current())
    }

    @Test
    fun quickCallReentryLeavesNoEngineBehind() = runBlocking {
        val slot = VoiceEngineSlot<FakeEngine>(releaseEngine = { it.release() })
        val engines = List(5) { FakeEngine() }

        for (engine in engines) {
            slot.attach(engine)
            assertTrue(slot.current() === engine)
            slot.detachAndRelease()
            slot.awaitTeardown()
            assertNull(slot.current())
        }

        assertEquals(5, engines.sumOf { it.released })
    }

    @Test
    fun nextStartWaitsForLateDiscardAndReleaseBeforeOpeningAnotherRecorder() = runBlocking {
        val engine = FakeEngine()
        val slot = VoiceEngineSlot<FakeEngine>(releaseEngine = { it.release() })
        val gate = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            slot.startAfterTeardown {
                try {
                    withContext(NonCancellable) { gate.await() }
                } finally {
                    slot.discard(engine)
                }
            }
        }
        first.cancel()
        val next = launch(start = CoroutineStart.UNDISPATCHED) {
            slot.startAfterTeardown { assertEquals(1, engine.released) }
        }
        assertTrue(next.isActive)
        gate.complete(Unit)
        first.join()
        next.join()
        assertTrue(first.isCancelled)
        assertEquals(1, engine.released)
    }

    @Test
    fun failingReleaseDoesNotPoisonTheNextCall() = runBlocking {
        val slot = VoiceEngineSlot<FakeEngine>(releaseEngine = { it.release() })
        val broken = FakeEngine(failOnRelease = true)
        val healthy = FakeEngine()

        slot.attach(broken)
        slot.detachAndRelease()
        slot.awaitTeardown()

        slot.attach(healthy)
        slot.detachAndRelease()
        slot.awaitTeardown()

        assertEquals(1, broken.released)
        assertEquals(1, healthy.released)
    }
}
