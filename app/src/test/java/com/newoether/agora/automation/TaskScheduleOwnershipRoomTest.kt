package com.newoether.agora.automation

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.data.local.ChatDao
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.local.TaskEntity
import com.newoether.agora.data.repository.TaskRepository
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TaskScheduleOwnershipRoomTest {
    private lateinit var database: ChatDatabase
    private val dao get() = database.chatDao()
    private val task = TaskEntity(
        id = "task", name = "Report", prompt = "Write", modelId = "old:model",
        createdAt = 50, enabled = true, cronExpr = "0 9 * * *", nextRunAt = 123, lastRunAt = 10,
    )
    private var cancellations = 0

    @Before fun open() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), ChatDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After fun close() = database.close()

    /** Run an independent Room write after the manager reads its target, before it commits. */
    private suspend fun manager(scope: CoroutineScope, change: suspend () -> Unit): TaskManager {
        dao.upsertTask(task)
        val racing = object : ChatDao by dao {
            override suspend fun getTask(id: String): TaskEntity? {
                val snapshot = dao.getTask(id)
                change()
                return snapshot
            }
        }
        return TaskManager(
            TaskRepository(racing), mockk(), mockk(), scope,
            cancelScheduledExecution = { cancellations++ },
        )
    }

    @Test fun disablingPreservesAnIndependentProviderRename() = runTest {
        val manager = manager(backgroundScope) { dao.renameTaskProviderModelReferences("old", "new") }
        manager.setTaskEnabled(task, false)
        assertEquals(task.copy(modelId = "new:model", enabled = false, nextRunAt = 0), dao.getTask(task.id))
        assertEquals(1, cancellations)
    }

    @Test fun workerFinishPreservesAnIndependentProviderRename() = runTest {
        val manager = manager(backgroundScope) { dao.renameTaskProviderModelReferences("old", "new") }
        manager.finishScheduledRun(task.id, task.nextRunAt, task.createdAt)
        val fresh = checkNotNull(dao.getTask(task.id))
        assertEquals("new:model", fresh.modelId)
        assertTrue(checkNotNull(fresh.lastRunAt) > task.nextRunAt)
        assertTrue(fresh.nextRunAt > task.nextRunAt)
    }

    @Test fun replacementAtCommitDoesNotCancelTheNewTask() = runTest {
        val changed = task.copy(createdAt = 100)
        val manager = manager(backgroundScope) { dao.upsertTask(changed) }
        manager.setTaskEnabled(task, false)
        assertEquals(changed, dao.getTask(task.id))
        assertEquals(0, cancellations)
    }

    @Test fun changedOccurrenceAtCommitCannotBeDisabledByAnOldSwitch() = runTest {
        val changed = task.copy(cronExpr = "", runAt = Long.MAX_VALUE, nextRunAt = Long.MAX_VALUE)
        val manager = manager(backgroundScope) { dao.upsertTask(changed) }
        manager.setTaskEnabled(task, false)
        assertEquals(changed, dao.getTask(task.id))
        assertEquals(0, cancellations)
    }

    @Test fun alreadyDisabledAtCommitDoesNotCancelTwiceOrOverwriteProgress() = runTest {
        val changed = task.copy(enabled = false, nextRunAt = 0, lastRunAt = 64)
        val manager = manager(backgroundScope) { dao.upsertTask(changed) }
        manager.setTaskEnabled(task, false)
        assertEquals(changed, dao.getTask(task.id))
        assertEquals(0, cancellations)
    }

    @Test fun oneShotActivationAndRetirementUseNullableScheduleFields() = runTest {
        val inactive = task.copy(enabled = false, cronExpr = "", runAt = Long.MAX_VALUE, nextRunAt = 0)
        val manager = manager(backgroundScope) { }
        dao.upsertTask(inactive)
        manager.setTaskEnabled(inactive, true)
        val active = checkNotNull(dao.getTask(task.id))
        assertEquals(inactive.copy(enabled = true, nextRunAt = Long.MAX_VALUE), active)
        dao.upsertTask(active.copy(runAt = 123, nextRunAt = 123))
        manager.finishScheduledRun(task.id, 123, task.createdAt)
        val retired = checkNotNull(dao.getTask(task.id))
        assertFalse(retired.enabled)
        assertEquals(0L, retired.nextRunAt)
    }

    @Test fun independentClockChangeIsNotOverwrittenOnWorkerCompletion() = runTest {
        val manager = manager(backgroundScope) {
            assertTrue(TaskRepository(dao).updateTaskNextRunAtIfUnchanged(task, Long.MAX_VALUE))
        }
        manager.finishScheduledRun(task.id, task.nextRunAt, task.createdAt)
        assertEquals(task.copy(nextRunAt = Long.MAX_VALUE), dao.getTask(task.id))
    }

    @Test fun clockChangeCannotRescheduleAnotherCreationWithTheSameOccurrence() = runTest {
        val replacement = task.copy(createdAt = task.createdAt + 1, prompt = "Restored")
        dao.upsertTask(replacement)
        assertFalse(TaskRepository(dao).updateTaskNextRunAtIfUnchanged(task, Long.MAX_VALUE))
        assertEquals(replacement, dao.getTask(task.id))
    }

    @Test fun clockRepairCannotOverwriteAnotherOneShotOrReviveAnInactiveTask() = runTest {
        val missing = task.copy(cronExpr = "", runAt = 400, nextRunAt = 0)
        val replacement = missing.copy(runAt = 800)
        val repo = TaskRepository(dao)
        dao.upsertTask(replacement)
        assertFalse(repo.updateTaskNextRunAtIfUnchanged(missing, 400))
        assertEquals(replacement, dao.getTask(task.id))
        val disabled = replacement.copy(enabled = false)
        dao.upsertTask(disabled)
        assertFalse(repo.updateTaskNextRunAtIfUnchanged(disabled, 800))
        assertEquals(disabled, dao.getTask(task.id))
        dao.upsertTask(replacement)
        assertTrue(repo.updateTaskNextRunAtIfUnchanged(replacement, 800))
        assertEquals(replacement.copy(nextRunAt = 800), dao.getTask(task.id))
    }
}
