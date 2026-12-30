package com.newoether.agora.automation

import com.newoether.agora.data.local.TaskEntity
import com.newoether.agora.data.repository.TaskRepository
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Manager tests capture the values sent to storage. TaskScheduleOwnershipRoomTest exercises
// the actual SQL conditions, including independent writes after the read.
internal fun TaskRepository.captureScheduleWrites(onWrite: (TaskEntity) -> Unit) {
    coEvery { updateTaskScheduleIfCurrent(any(), any(), any(), any()) } coAnswers {
        val task = firstArg<TaskEntity>()
        onWrite(task.copy(enabled = secondArg(), nextRunAt = thirdArg(), lastRunAt = arg<Long?>(3) ?: task.lastRunAt))
        true
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TaskScheduleOwnershipTest {
    private class Fixture(scope: CoroutineScope) {
        val scheduledAt = 123L
        val task = TaskEntity(
            id = "task", name = "Daily report", prompt = "Write",
            cronExpr = "0 9 * * *", nextRunAt = scheduledAt, enabled = true, createdAt = 42,
        )
        val restored = task.copy(name = "Imported", enabled = false, nextRunAt = 0, createdAt = 84)
        val gate = AutomationExecutionGate()
        private val repository = mockk<TaskRepository>()
        val manager = TaskManager(repository, mockk(), mockk(), scope, automationExecutionGate = gate)
        var saved: TaskEntity? = task
        var onRead: suspend () -> Unit = {}
        var writes = 0
        var writeFailure: Exception? = null

        init {
            coEvery { repository.getTask(task.id) } coAnswers {
                val snapshot = saved
                onRead()
                snapshot
            }
            repository.captureScheduleWrites { updated ->
                writeFailure?.let { throw it }
                writes++
                saved = updated
            }
        }

        suspend fun finish(expectedCreation: Long = task.createdAt) =
            manager.finishScheduledRun(task.id, scheduledAt, expectedCreation)
    }

    @Test fun delayedFinishCannotReenableAnImportedTask() = importDuringRead(restore = true)

    @Test fun delayedFinishCannotReinsertARemovedTask() = importDuringRead(restore = false)

    private fun importDuringRead(restore: Boolean) = runTest {
        val f = Fixture(backgroundScope)
        val release = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        f.onRead = {
            started.complete(Unit)
            release.await()
        }
        val finishing = launch { f.finish() }
        started.await()
        val imported = f.restored.takeIf { restore }
        val importing = launch { f.gate.withExclusiveImport { f.saved = imported } }
        try {
            runCurrent()
        } finally {
            release.complete(Unit)
        }
        finishing.join()
        importing.join()
        assertEquals(imported, f.saved)
    }

    @Test fun importBetweenExecutionAndScheduleFinishPreservesTheNewTask() = runTest {
        val f = Fixture(backgroundScope)
        f.saved = f.task.copy(enabled = false)
        var resolved: Long? = null
        val result = f.manager.executeById(f.task.id, "run", f.scheduledAt) { resolved = it }
        assertTrue(result is TaskManager.ExecutionResult.Skipped && result.advancesSchedule)
        f.gate.withExclusiveImport { f.saved = f.restored }
        f.finish(checkNotNull(resolved))
        assertEquals(f.restored, f.saved)
        assertEquals(0, f.writes)
    }

    @Test fun cancellationWhileImportOwnsTheGateCannotTouchTheTask() = runTest {
        val f = Fixture(backgroundScope)
        f.gate.withExclusiveImport {
            val finishing = launch { f.finish() }
            runCurrent()
            assertFalse(finishing.isCompleted)
            finishing.cancel()
        }
        runCurrent()
        assertEquals(0, f.writes)
    }

    @Test fun laterEditKeepsItsNextOccurrence() = runTest {
        val f = Fixture(backgroundScope)
        val later = f.task.copy(name = "Renamed", nextRunAt = System.currentTimeMillis() + 86_400_000)
        f.saved = later
        f.finish()
        val saved = checkNotNull(f.saved)
        assertEquals(later, saved.copy(lastRunAt = null))
        assertTrue(checkNotNull(saved.lastRunAt) > 0)
    }

    @Test fun elapsedOneShotIsRetired() = runTest {
        val f = Fixture(backgroundScope)
        f.saved = f.task.copy(cronExpr = "", runAt = f.scheduledAt)
        f.finish()
        val saved = checkNotNull(f.saved)
        assertFalse(saved.enabled)
        assertEquals(0L, saved.nextRunAt)
        assertTrue(checkNotNull(saved.lastRunAt) > 0)
    }

    @Test fun failureAfterResolutionStillBindsTheOriginalTask() = runTest {
        val f = Fixture(backgroundScope)
        f.saved = f.task.copy(prompt = "")
        var resolved: Long? = null
        val failure = IllegalStateException("cannot persist disabled task")
        f.writeFailure = failure
        val actual = runCatching {
            f.manager.executeById(f.task.id, "run", f.scheduledAt) { resolved = it }
        }
        assertEquals(failure, actual.exceptionOrNull())
        assertEquals(f.task.createdAt, resolved)
    }

    @Test fun missingTaskCannotSupplyAFinishIdentity() = runTest {
        val f = Fixture(backgroundScope)
        f.saved = null
        val result = f.manager.executeById(f.task.id, "run", f.scheduledAt) { error("unexpected owner") }
        assertTrue(result is TaskManager.ExecutionResult.Skipped && !result.advancesSchedule)
        assertEquals(0, f.writes)
    }

    @Test fun oldCronTriggerCannotResolveAReplacementWithTheSameNextRun() = runTest {
        val f = Fixture(this)
        f.saved = f.task.copy(createdAt = 84)
        var resolved: Long? = null
        val result = f.manager.executeById(f.task.id, "run", f.scheduledAt, f.task.createdAt) { resolved = it }
        assertEquals(null, resolved)
        assertTrue(result is TaskManager.ExecutionResult.Skipped && !result.advancesSchedule)
    }

    @Test fun oldCronTriggerCannotDisableAnIncompleteReplacement() = runTest {
        val f = Fixture(this)
        f.saved = f.task.copy(createdAt = 84, prompt = "")
        f.manager.executeById(f.task.id, "run", f.scheduledAt, f.task.createdAt)
        assertEquals(0, f.writes)
    }
}
