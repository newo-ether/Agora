package com.newoether.agora.automation

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.data.local.ChatDao
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.LoopEntity
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.failOnMaintenance
import com.newoether.agora.data.repository.TaskRepository
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LoopScheduleOwnershipRoomTest {
    private lateinit var database: ChatDatabase
    private val dao get() = database.chatDao()
    private val now = 100_000L
    private val original = LoopEntity(
        conversationId = "owner", intervalMs = LoopPolicy.MIN_INTERVAL_MS, prompt = "Old",
        nextFireAt = now - 1L, cycleCount = 1, maxCycles = 3, revision = 7,
    )
    private val restored = original.copy(prompt = "Imported", active = false, nextFireAt = 0L)
    private val gate = AutomationExecutionGate()
    private var cancellations = 0

    @Before fun open() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), ChatDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After fun close() = database.close()

    private suspend fun manager(
        initial: LoopEntity = original,
        afterRead: suspend () -> Unit = {},
    ): LoopManager {
        dao.upsertConversation(ChatEntity(original.conversationId, "Test"))
        dao.upsertLoop(initial)
        val racing = object : ChatDao by dao {
            override fun getLoop(conversationId: String) = flow {
                val before = dao.getLoop(conversationId).first()
                afterRead()
                emit(before)
            }
        }
        return LoopManager(
            TaskRepository(racing), ConversationRepository(dao, database, scheduleMaintenance = failOnMaintenance), mockk(),
            cancelWork = { cancellations++ }, clock = { now }, executionGate = gate,
        )
    }

    private suspend fun current() = dao.getLoop(original.conversationId).first()

    private suspend fun defer(manager: LoopManager) =
        manager.deferAfterInfrastructureFailure(original.conversationId, original.nextFireAt, original)

    @Test fun exhaustedWorkerCannotReactivateImportedLoopDuringRead() = runTest {
        val manager = manager { dao.upsertLoop(restored) }
        assertFalse(defer(manager))
        assertEquals(restored, current())
    }

    @Test fun removingLoopWhileDeferralReadsDoesNotRecreateIt() = runTest {
        val manager = manager { dao.deleteLoop(original.conversationId) }
        assertFalse(defer(manager))
        assertEquals(null, current())
    }

    @Test fun oldWorkerCannotRetargetANewerFireTime() = runTest {
        val later = original.copy(nextFireAt = now + 1)
        val manager = manager(later)
        assertFalse(defer(manager))
        assertEquals(later, current())
    }

    @Test fun repeatedFireTimeDoesNotReuseAnotherRevision() = runTest {
        val restarted = original.copy(revision = 9)
        val manager = manager(restarted)
        assertFalse(defer(manager))
        assertEquals(restarted, current())
    }

    @Test fun stopDoesNotReplaceRestoredConfigOrCancelItsWork() = runTest {
        val manager = manager { dao.upsertLoop(restored) }
        manager.stopLoop(original.conversationId)
        assertEquals(restored, current())
        assertEquals(0, cancellations)
    }

    @Test fun startCannotActivateRestoredLoopDuringExclusiveImport() = runTest {
        val manager = manager(restored)
        gate.withExclusiveImport {
            val returned = CompletableDeferred<LoopManager.StartResult>()
            val start = launch {
                returned.complete(manager.startLoop(original.conversationId, original.intervalMs))
            }
            try {
                runCurrent()
                assertTrue(returned.isCompleted)
                assertTrue(returned.await() is LoopManager.StartResult.Invalid)
            } finally {
                start.cancel()
            }
        }
        assertEquals(restored, current())
    }

    @Test fun validDeferralAdvancesOnlyTheOwnedOccurrence() = runTest {
        val manager = manager()
        val before = checkNotNull(dao.getConversation(original.conversationId)).dataChangedAt
        assertTrue(defer(manager))
        assertEquals(original.copy(nextFireAt = now + original.intervalMs), current())
        assertTrue(checkNotNull(dao.getConversation(original.conversationId)).dataChangedAt > before)
    }

    @Test fun alreadyClaimedCycleCannotBeDeferredAgain() = runTest {
        val claimed = original.copy(cycleCount = original.cycleCount + 1)
        val manager = manager(claimed)
        assertFalse(defer(manager))
        assertEquals(claimed, current())
    }

    @Test fun clockChangeDuringTheReadRetainsTheRevisedOccurrence() = runTest {
        val revised = original.copy(nextFireAt = now + 100)
        val manager = manager { dao.upsertLoop(revised) }
        assertFalse(defer(manager))
        assertEquals(revised, current())
    }

    @Test fun earlyFailureNeedsARealAlarmOrAnObservedRow() = runTest {
        val manager = manager()
        assertFalse(manager.deferAfterInfrastructureFailure(original.conversationId, 0, null))
        assertTrue(manager.deferAfterInfrastructureFailure(original.conversationId, original.nextFireAt, null))
        assertEquals(original.copy(nextFireAt = now + original.intervalMs), current())
    }

    @Test fun legacyLoopIsBoundedOnDeferral() = runTest {
        val legacy = original.copy(maxCycles = null)
        val manager = manager(legacy)
        assertTrue(manager.deferAfterInfrastructureFailure(original.conversationId, 0, legacy))
        assertEquals(LoopPolicy.DEFAULT_MAX_CYCLES, current()?.maxCycles)
    }

    @Test fun stopThenRestartDoesNotAcceptThePreviousRepair() = runTest {
        val manager = manager()
        val before = checkNotNull(dao.getConversation(original.conversationId)).dataChangedAt
        assertEquals(LoopManager.StopResult.Stopped, manager.stopLoop(original.conversationId))
        val stopped = checkNotNull(current())
        assertEquals(original.copy(active = false, revision = 8), stopped)
        assertTrue(checkNotNull(dao.getConversation(original.conversationId)).dataChangedAt > before)
        val restarted = manager.startLoop(original.conversationId, original.intervalMs, prompt = "New")
        assertTrue(restarted is LoopManager.StartResult.Started)
        assertFalse(defer(manager))
        assertEquals("New", current()?.prompt)
        assertEquals(9L, current()?.revision)
    }

    @Test fun importWaitsForAnAlreadyGrantedStartThenLeavesLoopInactive() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val manager = manager(restored) {
            entered.complete(Unit)
            release.await()
        }
        val start = launch {
            assertTrue(manager.startLoop(original.conversationId, original.intervalMs) is LoopManager.StartResult.Started)
        }
        entered.await()
        val importing = launch { gate.withExclusiveImport { dao.upsertLoop(restored) } }
        try {
            runCurrent()
            assertFalse(importing.isCompleted)
        } finally {
            release.complete(Unit)
        }
        start.join()
        importing.join()
        assertEquals(restored, current())
    }

    @Test fun oldAlarmCannotNormalizeARestartedLoopWithTheSameDeadline() = runTest {
        val replacement = original.copy(revision = 9, maxCycles = 1)
        val manager = manager(replacement)
        val result = manager.executeByConversationId(
            original.conversationId, original.nextFireAt, LoopOccurrence(original),
        )
        assertEquals(replacement, current())
        assertTrue(result is LoopManager.ExecutionResult.Superseded)
    }

    @Test fun exhaustedBeforeReadingCannotDeferAnotherRevisionWithTheSameDeadline() = runTest {
        val replacement = original.copy(revision = 9)
        val manager = manager(replacement)
        val deferred = manager.deferAfterInfrastructureFailure(
            original.conversationId, original.nextFireAt, null, LoopOccurrence(original),
        )
        assertFalse(deferred)
        assertEquals(replacement, current())
    }

    @Test fun exhaustedBeforeReadingCannotDeferAnotherCycleWithTheSameDeadline() = runTest {
        val replacement = original.copy(cycleCount = 2)
        val manager = manager(replacement)
        val deferred = manager.deferAfterInfrastructureFailure(
            original.conversationId, original.nextFireAt, null, LoopOccurrence(original),
        )
        assertFalse(deferred)
        assertEquals(replacement, current())
    }
}
