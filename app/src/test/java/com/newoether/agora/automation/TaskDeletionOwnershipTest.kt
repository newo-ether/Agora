package com.newoether.agora.automation

import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.TaskEntity
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.TaskRepository
import com.newoether.agora.model.ChatConversation
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TaskDeletionOwnershipTest {
    private class Fixture(scope: CoroutineScope) {
        val original = TaskEntity("task", "Report", "Write", cronExpr = "", nextRunAt = 0, createdAt = 100)
        var saved: TaskEntity? = original
        var execution: ChatEntity? = ChatEntity("run", "Report", taskId = original.id, origin = "task")
        val tasks = mockk<TaskRepository>()
        val conversations = mockk<ConversationRepository>()
        val engine = mockk<TaskExecutionEngine>()
        val coordinator = ConversationExecutionCoordinator()
        val gate = AutomationExecutionGate()
        val events = mutableListOf<String>()
        var onCancelWork: suspend () -> Unit = {}
        var onStopLoop: suspend () -> Unit = {}

        init {
            coEvery { tasks.getAllTasksSnapshot() } coAnswers { listOfNotNull(saved) }
            coEvery { tasks.getTask(original.id) } coAnswers { saved }
            coEvery { tasks.deleteTask(original.id) } coAnswers {
                events.add("task")
                saved = null
            }
            coEvery { tasks.upsertTask(any()) } coAnswers { saved = firstArg() }
            every { conversations.getExecutionsForTask(original.id) } answers {
                events.add("snapshot")
                flowOf(listOf(ChatConversation("run", "Report", taskId = original.id, origin = "task")))
            }
            coEvery { conversations.getConversation("run") } coAnswers { execution }
            coEvery { conversations.deleteConversation("run") } coAnswers {
                events.add("conversation")
                execution = null
            }
        }

        val manager = TaskManager(
            tasks, conversations, engine, scope,
            cancelScheduledExecution = { onCancelWork() },
            cancelConversationLoop = {
                events.add("loop")
                onStopLoop()
            },
            conversationExecutionCoordinator = coordinator,
            automationExecutionGate = gate,
        )
    }

    @Test
    fun onlyTheStillOwnedExecutionIsStoppedAndDeleted() = runTest {
        val f = Fixture(backgroundScope)
        assertEquals(TaskManager.DeleteResult.Deleted(f.original), f.manager.deleteTaskByIdOrName("Report"))
        assertEquals(listOf("snapshot", "loop", "conversation", "task"), f.events)
    }

    @Test
    fun detachedExecutionWhileWaitingForConversationLockSurvives() = changedOwnership(null)

    @Test
    fun executionReassignedWhileWaitingForConversationLockSurvives() = changedOwnership("other")

    private fun changedOwnership(newOwner: String?) = runTest {
        val f = Fixture(backgroundScope)
        val replacement = checkNotNull(f.execution).copy(taskId = newOwner, title = "Replacement")
        f.coordinator.withConversationLock("run") {
            launch { f.manager.deleteTask(f.original) }
            runCurrent()
            assertEquals(listOf("snapshot"), f.events)
            f.execution = replacement
        }
        runCurrent()
        assertEquals(listOf("snapshot", "task"), f.events)
        assertEquals(replacement, f.execution)
    }

    @Test
    fun vanishedExecutionDoesNotBlockDeletionOfTask() = runTest {
        val f = Fixture(backgroundScope)
        f.execution = null
        f.manager.deleteTask(f.original)
        assertEquals(listOf("snapshot", "task"), f.events)
    }

    @Test
    fun nameBasedDeletionDoesNotDeleteRenamedTaskAfterWorkCancellation() = runTest {
        val f = Fixture(backgroundScope)
        f.onCancelWork = { f.saved = f.original.copy(name = "Revised") }
        assertEquals(TaskManager.DeleteResult.NotFound, f.manager.deleteTaskByIdOrName("Report"))
        assertTrue(f.events.isEmpty())
    }

    @Test
    fun replacementTaskWithSameIdAfterWorkCancellationIsPreserved() = runTest {
        val f = Fixture(backgroundScope)
        val replacement = f.original.copy(createdAt = 200)
        f.onCancelWork = { f.saved = replacement }
        f.manager.deleteTask(f.original)
        assertEquals(replacement, f.saved)
        assertTrue(f.events.isEmpty())
    }

    @Test
    fun unchangedTaskIdStillPermitsRenameAndSchedulingProgress() = runTest {
        val f = Fixture(backgroundScope)
        val renamed = f.original.copy(name = "Revised", lastRunAt = 1234)
        f.onCancelWork = { f.saved = renamed }
        assertEquals(TaskManager.DeleteResult.Deleted(renamed), f.manager.deleteTaskByIdOrName(f.original.id))
    }

    @Test
    fun importingCannotReplaceGraphBetweenLoopStopAndDeletion() = runTest {
        val f = Fixture(backgroundScope)
        val release = CompletableDeferred<Unit>()
        f.onStopLoop = { release.await() }
        val deletion = launch { f.manager.deleteTask(f.original) }
        runCurrent()
        assertEquals(listOf("snapshot", "loop"), f.events)
        val importing = async { f.gate.withExclusiveImport { f.events.add("import") } }
        try {
            runCurrent()
            assertFalse(importing.isCompleted)
        } finally {
            release.complete(Unit)
        }
        deletion.join()
        importing.await()
        assertEquals(listOf("snapshot", "loop", "conversation", "task", "import"), f.events)
    }

    @Test
    fun cancellingManualRunBeforeItStartsDoesNotLeakReservation() = runTest {
        val f = Fixture(backgroundScope)
        f.manager.runNow(f.original)
        assertTrue(f.original.id in f.manager.runningTaskIds.value)
        f.manager.deleteTask(f.original)
        runCurrent()
        assertTrue(f.manager.runningTaskIds.value.isEmpty())
        coVerify(exactly = 0) { f.tasks.upsertTask(any()) }
    }

    @Test
    fun queuedListRunDoesNotResurrectDeletedTask() = staleListRun(null)

    @Test
    fun queuedListRunDoesNotOverwriteReplacementTask() = staleListRun(200)

    private fun staleListRun(replacementCreation: Long?) = runTest {
        val f = Fixture(backgroundScope)
        coEvery { f.conversations.recoverConversationRuntime(any(), any()) } returns 0
        coEvery { f.conversations.getConversation(any()) } returns null
        coEvery { f.conversations.upsertConversation(any()) } returns Unit
        coEvery { f.engine.runOnceWithAutomationGuardsHeld(any(), any(), any(), any(), any(), any(), any()) } returns
            TaskExecutionEngine.Result.Busy()
        f.manager.runNow(f.original)
        val replacement = replacementCreation?.let { f.original.copy(createdAt = it, name = "Other") }
        f.saved = replacement
        runCurrent()
        assertEquals(replacement, f.saved)
        coVerify(exactly = 0) { f.tasks.upsertTask(any()) }
        coVerify(exactly = 0) { f.conversations.upsertConversation(any()) }
        assertTrue(f.manager.runningTaskIds.value.isEmpty())
    }

    @Test
    fun importingWhileAGatedToolNeedsTheSameTaskCannotTrapUiDeletion() = runTest {
        val f = Fixture(backgroundScope)
        val issueToolCommand = CompletableDeferred<Unit>()
        val toolOutcome = CompletableDeferred<Throwable?>()
        val existing = launch {
            f.gate.withExecution {
                issueToolCommand.await()
                toolOutcome.complete(runCatching { f.manager.deleteTaskByIdOrName("Report") }.exceptionOrNull())
            }
        }
        runCurrent()
        val releaseImport = CompletableDeferred<Unit>()
        val importing = launch {
            f.gate.withExclusiveImport {
                f.events.add("import")
                releaseImport.await()
            }
        }
        runCurrent()
        val ui = launch { f.manager.deleteTask(f.original) }
        try {
            runCurrent()
            assertTrue(f.events.isEmpty())
            assertFalse(ui.isCompleted)
            issueToolCommand.complete(Unit)
            runCurrent()
            assertTrue("An import waiter must not retain the task lock", toolOutcome.isCompleted)
            assertTrue(toolOutcome.await() is IllegalStateException)
            assertTrue(existing.isCompleted)
            assertEquals(listOf("import"), f.events)
            releaseImport.complete(Unit)
            runCurrent()
            assertTrue(ui.isCompleted)
            assertEquals(listOf("import", "snapshot", "loop", "conversation", "task"), f.events)
        } finally {
            existing.cancel()
            ui.cancel()
            importing.cancel()
        }
    }

    @Test
    fun cancelledTaskDeletionCannotResumeAfterImport() = runTest {
        val f = Fixture(backgroundScope)
        f.gate.withExclusiveImport {
            val deletion = launch { f.manager.deleteTask(f.original) }
            runCurrent()
            assertFalse(deletion.isCompleted)
            deletion.cancel()
        }
        runCurrent()
        assertEquals(f.original, f.saved)
        assertTrue(f.events.isEmpty())
    }

    @Test
    fun cancelledWorkerCancellationDoesNotContinueIntoDeletion() = runTest {
        val f = Fixture(backgroundScope)
        f.onCancelWork = { throw CancellationException("cancelled") }
        val deletion = launch { f.manager.deleteTask(f.original) }
        runCurrent()
        assertTrue(deletion.isCancelled)
        assertTrue(f.events.isEmpty())
    }

    @Test
    fun staleDialogCannotCancelOrDeleteAReplacementTask() = runTest {
        val f = Fixture(backgroundScope)
        val shown = f.original
        val imported = shown.copy(createdAt = 200)
        f.saved = imported
        var cancellations = 0
        f.onCancelWork = { cancellations++ }
        f.manager.deleteTask(shown)
        assertEquals(0, cancellations)
        assertEquals(imported, f.saved)
        assertTrue(f.events.isEmpty())
    }

    @Test
    fun scheduleProgressDoesNotInvalidateTheConfirmedTask() = runTest {
        val f = Fixture(backgroundScope)
        f.saved = f.original.copy(lastRunAt = 200)
        f.manager.deleteTask(f.original)
        assertEquals(listOf("snapshot", "loop", "conversation", "task"), f.events)
    }
}
