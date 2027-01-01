package com.newoether.agora.automation

import android.app.Application
import android.database.sqlite.SQLiteDatabaseLockedException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteTableLockedException
import com.newoether.agora.data.local.LoopEntity
import com.newoether.agora.service.AppForegroundTracker
import com.newoether.agora.util.DebugLog
import com.newoether.agora.viewmodel.observeCurrentLoop
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class AutomationObservationsTest {
    @Before fun setUp() {
        AppForegroundTracker.setInForeground(true)
        mockkObject(DebugLog)
        every { DebugLog.e(any(), any()) } returns Unit
    }

    @After fun tearDown() {
        unmockkObject(DebugLog)
        AppForegroundTracker.setInForeground(false)
    }

    @Test fun lockRetriesOnlyReadAndNeverReplaysCollector() = runTest {
        var reads = 0
        var writes = 0
        val failure = SQLiteDatabaseLockedException("downstream write")
        try {
            flow {
                if (++reads == 1) throw SQLiteDatabaseLockedException()
                if (reads == 2) throw SQLiteTableLockedException()
                emit(1)
            }.observeAutomationReads("test").collect {
                writes++
                throw failure
            }
            fail("Downstream failure must propagate")
        } catch (error: SQLiteDatabaseLockedException) {
            assertSame(failure, error)
        }
        assertEquals(3, reads)
        assertEquals(1, writes)
    }

    @Test fun healthyObservationBetweenLockBurstsRestoresTheRetryBudget() = runTest {
        var attempts = 0
        val snapshots = mutableListOf<Int>()
        backgroundScope.launch {
            flow {
                attempts++
                if (attempts in listOf(1, 2, 3, 5)) throw SQLiteDatabaseLockedException()
                if (attempts == 4) {
                    emit(1)
                    org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(2))
                    emit(2)
                    throw SQLiteTableLockedException()
                }
                emit(3)
            }.observeAutomationReads("test").collect { snapshots.add(it) }
        }
        advanceTimeBy(2000)
        assertEquals(listOf(1, 2, 3), snapshots)
        assertEquals(6, attempts)
    }

    @Test fun repeatedInitialSnapshotDoesNotCauseUnlimitedPolling() = runTest {
        var reads = 0
        backgroundScope.launch {
            flow {
                reads++
                emit(1)
                throw SQLiteDatabaseLockedException()
            }.observeAutomationReads("test").collect {}
        }
        advanceTimeBy(60_000)
        assertEquals(4, reads)
    }

    @Test fun persistentLockNeverReplacesLastScheduleAndRecoversOnForeground() = runTest {
        var reads = 0
        val snapshots = mutableListOf<List<String>>()
        backgroundScope.launch {
            flow {
                if (++reads == 1) emit(listOf("old"))
                if (reads <= 4) throw SQLiteDatabaseLockedException("sensitive")
                emit(listOf("new"))
            }.observeAutomationReads("test").collect { snapshots.add(it) }
        }
        advanceTimeBy(60_000)
        assertEquals(4, reads)
        assertEquals(listOf(listOf("old")), snapshots)
        verify(exactly = 1) { DebugLog.e("test", "Database observation paused (SQLiteDatabaseLockedException)") }
        AppForegroundTracker.setInForeground(false)
        runCurrent()
        AppForegroundTracker.setInForeground(true)
        runCurrent()
        assertEquals(listOf(listOf("old"), listOf("new")), snapshots)
    }

    @Test fun failedPrepareClearsOnlySelectedTimerAndSwitchCancelsPendingRetry() = runTest {
        val timer = LoopEntity("a", 1000, null, 5)
        val second = timer.copy(conversationId = "b")
        var attempts = 0
        val manager = mockk<LoopManager> {
            every { runningConversationIds } returns MutableStateFlow(emptySet())
            every { loopForConversation("a") } returns flow {
                attempts++
                emit(timer)
                throw SQLiteException("sensitive")
            }
            every { loopForConversation("b") } returns flowOf(second)
        }
        val conversation = MutableStateFlow<String?>("a")
        val state = manager.observeCurrentLoop(conversation, backgroundScope)
        runCurrent()
        verify(exactly = 1) { DebugLog.e("LoopPresentation", "Database observation paused (SQLiteException)") }
        assertNull(state.value)
        conversation.value = "b"
        runCurrent()
        assertEquals(second, state.value)
        AppForegroundTracker.setInForeground(false)
        runCurrent()
        AppForegroundTracker.setInForeground(true)
        runCurrent()
        assertEquals(1, attempts)
        assertEquals(second, state.value)
    }
}
