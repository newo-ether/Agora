package com.newoether.agora.automation

import com.newoether.agora.data.local.TaskEntity
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.TaskRepository
import com.newoether.agora.ui.tasks.TaskEditorSessionViewModel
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

@OptIn(ExperimentalCoroutinesApi::class)
class TaskWriteOwnershipTest {
    private class Fixture(scope: CoroutineScope) {
        val shown = TaskEntity(
            id = "task", name = "Daily", prompt = "Summarize",
            cronExpr = "", runAt = Long.MAX_VALUE, nextRunAt = 0L, enabled = false, createdAt = 20,
        )
        var saved: TaskEntity? = shown
        var writes = 0
        var cancellations = 0
        var runs = 0
        var beforeRead: suspend () -> Unit = {}
        val gate = AutomationExecutionGate()
        private val tasks = mockk<TaskRepository>()
        private val conversations = mockk<ConversationRepository>()
        private val engine = mockk<TaskExecutionEngine>()
        val manager = TaskManager(
            tasks, conversations, engine, scope,
            cancelScheduledExecution = { cancellations++ },
            automationExecutionGate = gate,
        )

        init {
            coEvery { tasks.getTask(any()) } coAnswers {
                val current = saved?.takeIf { it.id == firstArg<String>() }
                beforeRead()
                current
            }
            tasks.captureScheduleWrites { updated ->
                writes++
                saved = updated
            }
            coEvery { tasks.upsertTask(any()) } coAnswers {
                writes++
                saved = firstArg()
            }
            coEvery { conversations.recoverConversationRuntime(any(), any()) } returns 0
            coEvery { conversations.getConversation(any()) } returns null
            coEvery { conversations.upsertConversation(any()) } returns Unit
            coEvery { engine.runOnceWithAutomationGuardsHeld(any(), any(), any(), any(), any(), any(), any()) } coAnswers {
                runs++
                TaskExecutionEngine.Result.Busy()
            }
        }

        suspend fun toggle(row: TaskEntity = shown, enabled: Boolean = true) {
            manager.setTaskEnabled(row, enabled)
        }

        suspend fun save(draft: TaskEntity, isNew: Boolean = false) {
            manager.saveTask(draft, isNew = isNew)
        }

        fun runEditor(draft: TaskEntity, isNew: Boolean = false) {
            manager.runNow(draft, preservePersistedEnabled = false, isNew = isNew)
        }
    }

    @Test fun switchChangesOnlyEnabledAndDerivedNextOccurrence() = runTest {
        val f = Fixture(backgroundScope)
        val edited = f.shown.copy(
            name = "Updated", prompt = "Compose", modelId = "custom:model", systemPromptId = "new",
            lastRunAt = 200, runAt = Long.MAX_VALUE - 1,
        )
        f.saved = edited
        f.toggle()
        assertEquals(edited.copy(enabled = true, nextRunAt = checkNotNull(edited.runAt)), f.saved)
    }

    @Test fun repeatedDisableOnlyCancelsAndWritesOnce() = runTest {
        val f = Fixture(backgroundScope)
        val shown = f.shown.copy(enabled = true, nextRunAt = Long.MAX_VALUE)
        f.saved = shown
        repeat(2) { f.toggle(shown, enabled = false) }
        assertEquals(f.shown, f.saved)
        assertEquals(1, f.cancellations)
        assertEquals(1, f.writes)
    }

    @Test fun deletedTaskCannotBeRecreatedByItsOldSwitch() = runTest {
        val f = Fixture(backgroundScope)
        f.saved = null
        f.toggle()
        assertEquals(0, f.writes)
    }

    @Test fun restoredTaskCannotBeEnabledByAnObsoleteCard() = runTest {
        val f = Fixture(backgroundScope)
        val restored = f.shown.copy(createdAt = 123)
        f.saved = restored
        f.toggle()
        assertEquals(restored, f.saved)
        assertEquals(0, f.writes)
    }

    @Test fun anImportCannotInterleaveWithSwitchCommit() = runTest {
        val f = Fixture(backgroundScope)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        f.beforeRead = {
            entered.complete(Unit)
            release.await()
        }
        val toggle = launch { f.toggle() }
        entered.await()
        val restored = f.shown.copy(createdAt = 123)
        val importing = launch { f.gate.withExclusiveImport { f.saved = restored } }
        try {
            runCurrent()
        } finally {
            release.complete(Unit)
        }
        toggle.join()
        importing.join()
        assertEquals(restored, f.saved)
    }

    @Test fun editorNeverAdoptsAnotherCreationAsItsDraftSource() {
        val f = TaskEntity("task", "Original", "Write", cronExpr = "", createdAt = 1, nextRunAt = 0)
        val editor = TaskEditorSessionViewModel()
        editor.open(f, isNew = false)
        editor.updatePrompt("Draft")
        val other = f.copy(createdAt = 2, prompt = "Imported")
        assertFalse(editor.current(other)?.createdAt == other.createdAt)
    }

    @Test fun explicitEditKeepsConcurrentExecutionClock() = runTest {
        val f = Fixture(backgroundScope)
        f.saved = f.shown.copy(lastRunAt = 555)
        f.save(f.shown.copy(prompt = "New prompt"))
        assertEquals(f.shown.copy(prompt = "New prompt", lastRunAt = 555), f.saved)
    }

    @Test fun obsoleteEditorCannotSaveOrRunAfterDeletion() = runTest {
        val f = Fixture(backgroundScope)
        f.saved = null
        f.save(f.shown)
        f.runEditor(f.shown)
        runCurrent()
        assertEquals(0, f.writes)
        assertEquals(0, f.cancellations)
        assertEquals(0, f.runs)
    }

    @Test fun existingDraftCannotOverwriteReplacementDuringSaveOrRun() = runTest {
        val f = Fixture(backgroundScope)
        val replacement = f.shown.copy(createdAt = 321)
        f.saved = replacement
        f.save(f.shown)
        f.runEditor(f.shown)
        runCurrent()
        assertEquals(replacement, f.saved)
        assertEquals(0, f.runs)
    }

    @Test fun newEditorCanSaveRunAndContinueEditing() = runTest {
        val f = Fixture(backgroundScope)
        f.saved = null
        f.save(f.shown.copy(prompt = "  Summarize  "), isNew = true)
        assertEquals(f.shown, f.saved)
        val draft = f.shown.copy(prompt = "Revised")
        f.runEditor(draft)
        runCurrent()
        assertEquals(1, f.runs)
        assertEquals(draft.prompt, f.saved?.prompt)
        f.save(draft.copy(name = "Final"))
        assertEquals("Final", f.saved?.name)
    }

    @Test fun runNowOnANewDraftCreatesOnceAndReleasesReservation() = runTest {
        val f = Fixture(backgroundScope)
        f.saved = null
        repeat(2) { f.runEditor(f.shown, isNew = true) }
        runCurrent()
        assertEquals(1, f.runs)
        assertEquals(f.shown.createdAt, f.saved?.createdAt)
        assertTrue(f.manager.runningTaskIds.value.isEmpty())
    }

    @Test fun toolCanStillCreateANewTask() = runTest {
        val f = Fixture(backgroundScope)
        f.saved = null
        val created = f.manager.createTask("Report", "Write", "", null)
        assertEquals(created, f.saved)
    }

    @Test fun firstPersistedRunKeepsTheDraftButEndsCreationAuthority() = runTest {
        val f = Fixture(backgroundScope)
        val editor = TaskEditorSessionViewModel()
        editor.open(f.shown, isNew = true)
        editor.updatePrompt("Still editing")
        editor.observePersisted(f.shown.copy(createdAt = 999))
        assertTrue(editor.isNew)
        editor.observePersisted(f.shown.copy(lastRunAt = 700))
        assertFalse(editor.isNew)
        assertEquals("Still editing", editor.current(f.shown)?.prompt)
        f.saved = null
        f.save(checkNotNull(editor.current()), isNew = editor.isNew)
        assertEquals(0, f.writes)
    }

    @Test fun replacementOpensWithItsOwnFieldsAfterStaleEditorCloses() = runTest {
        val f = Fixture(backgroundScope)
        val editor = TaskEditorSessionViewModel()
        editor.open(f.shown, isNew = false)
        editor.updatePrompt("Draft")
        val restored = f.shown.copy(prompt = "Restored", createdAt = 987)
        assertFalse(editor.owns(restored))
        editor.open(restored, isNew = false)
        assertTrue(editor.owns(restored))
        assertEquals("Restored", editor.prompt)
    }

    @Test fun maintenanceDoesNotTrapToolCreation() = runTest {
        val f = Fixture(backgroundScope)
        val failure = CompletableDeferred<Throwable?>()
        f.gate.withExclusiveImport {
            val job = launch {
                failure.complete(runCatching { f.manager.createTask("New", "Write", "", null) }.exceptionOrNull())
            }
            try {
                runCurrent()
                assertTrue(failure.isCompleted)
                assertTrue(failure.await() is IllegalStateException)
                assertEquals(0, f.writes)
            } finally {
                job.cancel()
            }
        }
    }
}
