package com.newoether.agora.tool

import com.newoether.agora.automation.LoopManager
import com.newoether.agora.automation.TaskManager
import com.newoether.agora.data.SystemPromptEntry
import com.newoether.agora.data.local.LoopEntity
import com.newoether.agora.data.local.TaskEntity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AutomationToolProviderTest {
    private val taskManager = mockk<TaskManager>()
    private val loopManager = mockk<LoopManager>()
    private val provider = AutomationToolProvider(taskManager, loopManager)
    private val enabledContext = AutomationAccess(
        conversationId = "conversation-1",
        scope = AutomationScope.FULL,
    )

    @Test
    fun definitions_areFeatureGatedAndComplete() {
        assertTrue(provider.definitions(enabledContext.copy(scope = AutomationScope.NONE)).isEmpty())

        val definitions = provider.definitions(enabledContext)
        assertEquals(
            setOf("task_create", "task_list", "task_delete", "loop_start", "loop_status", "loop_stop"),
            definitions.map { it.function.name }.toSet(),
        )
        val create = definitions.single { it.function.name == "task_create" }.function
        assertEquals(listOf("name", "prompt", "cron"), create.parameters.required)
        assertFalse(create.description.contains("5-field"))
        assertTrue(create.parameters.properties.getValue("cron").description.contains("5-field"))

        val delete = definitions.single { it.function.name == "task_delete" }.function
        assertFalse(delete.description.contains("unique task name"))
        assertTrue(delete.parameters.properties.getValue("id_or_name").description.contains("unique task name"))

        val loop = definitions.single { it.function.name == "loop_start" }.function
        assertEquals(listOf("interval_seconds"), loop.parameters.required)
        assertFalse(loop.description.contains("interval_seconds"))
        assertFalse(loop.description.contains("max_cycles"))
        assertTrue(loop.parameters.properties.getValue("interval_seconds").description.contains("604800"))
        assertTrue(loop.parameters.properties.getValue("max_cycles").description.contains("100"))
    }

    @Test
    fun handles_onlyAutomationTools() {
        assertTrue(provider.handles("task_create"))
        assertTrue(provider.handles("task_list"))
        assertTrue(provider.handles("task_delete"))
        assertTrue(provider.handles("loop_start"))
        assertTrue(provider.handles("loop_status"))
        assertTrue(provider.handles("loop_stop"))
        assertFalse(provider.handles("web_search"))
    }

    @Test
    fun loopCycleCanOnlyInspectAndStopItsOwnTimer() = runTest {
        val cycle = enabledContext.copy(scope = AutomationScope.LOOP_ONLY)
        assertEquals(setOf("loop_status", "loop_stop"), provider.definitions(cycle).map { it.function.name }.toSet())
        for (name in listOf("task_list", "task_create", "task_delete", "loop_start", "start_loop")) {
            assertTrue(provider.execute(name, "{}", cycle).startsWith("Error:"))
        }
        for (name in listOf("loop_status", "loop_stop")) {
            assertTrue(provider.execute(name, """{"conversation_id":"other"}""", cycle).startsWith("Error:"))
            assertTrue(provider.execute(name, "{}", cycle.copy(conversationId = null)).startsWith("Error:"))
            val off = AutomationToolProvider(taskManager, loopManager) { false }
            assertTrue(off.execute(name, "{}", cycle).startsWith("Error:"))
        }
        coEvery { loopManager.stopLoop("conversation-1", true) } returns LoopManager.StopResult.Stopped
        assertEquals("stopped", provider.execute("loop_stop", "{}", cycle).json()["status"]?.jsonPrimitive?.content)
    }

    @Test
    fun statusDistinguishesMissingWaitingAndFinalCycle() = runTest {
        val id = "conversation-1"
        coEvery { loopManager.readStatus(id, false) } returns (null to false)
        assertEquals("""{"active":false,"running":false}""".json(), provider.execute("loop_status", "{}", enabledContext).json())
        val row = LoopEntity(conversationId = id, intervalMs = 30_000L, nextFireAt = 123456L,
            prompt = null, cycleCount = 1, maxCycles = 2, active = true)
        coEvery { loopManager.readStatus(id, false) } returns (row to false)
        val waiting = provider.execute("loop_status", "{}", enabledContext).json()
        assertEquals("123456", waiting["next_fire_at"].toString())
        assertEquals("Continue.", waiting["prompt"]?.jsonPrimitive?.content)
        coEvery { loopManager.readStatus(id, true) } returns (row.copy(active = false, cycleCount = 2) to true)
        val result = provider.execute("loop_status", "{}", enabledContext.copy(scope = AutomationScope.LOOP_ONLY)).json()
        assertEquals("""{"active":false,"running":true,"interval_seconds":30,"cycle_count":2,"max_cycles":2,"next_fire_at":null,"prompt":"Continue."}""".json(), result)
        coVerify(exactly = 0) { loopManager.stopLoop(any(), any()) }
    }

    @Test
    fun execute_rechecksFeatureGate() = runTest {
        val result = provider.execute(
            "task_create",
            """{"name":"Morning","prompt":"Summarize","cron":"0 9 * * *"}""",
            enabledContext.copy(scope = AutomationScope.NONE),
        )

        assertTrue(result.startsWith("Error:"))
        coVerify(exactly = 0) { taskManager.createTask(any(), any(), any(), any()) }
    }

    @Test
    fun execute_rechecksLiveFeatureGateAfterGenerationStarted() = runTest {
        val liveDisabled = AutomationToolProvider(taskManager, loopManager) { false }

        val result = liveDisabled.execute("task_list", "{}", enabledContext)

        assertTrue(result.startsWith("Error:"))
        coVerify(exactly = 0) { taskManager.listTasksSnapshot() }
    }

    @Test
    fun execute_malformedJsonReturnsError() = runTest {
        val result = provider.execute("task_list", "{", enabledContext)
        assertTrue(result.startsWith("Error:"))
    }

    @Test
    fun execute_doesNotSwallowCancellation() = runTest {
        coEvery { taskManager.listTasksSnapshot() } throws CancellationException("cancelled")

        try {
            provider.execute("task_list", "{}", enabledContext)
            fail("Expected CancellationException")
        } catch (_: CancellationException) {
            // Expected: cancellation must unwind the generation rather than become tool output.
        }
    }

    @Test
    fun createTask_validatesCronAndReturnsStructuredJson() = runTest {
        val task = task(id = "task-1", name = "Morning", prompt = "Summarize", cron = "0 9 * * *")
        coEvery { taskManager.createTask(any(), any(), any(), any()) } returns task

        val invalid = provider.execute(
            "task_create",
            """{"name":"Morning","prompt":"Summarize","cron":"not cron"}""",
            enabledContext,
        )
        assertTrue(invalid.startsWith("Error:"))
        coVerify(exactly = 0) { taskManager.createTask(any(), any(), any(), any()) }

        val result = provider.execute(
            "task_create",
            """{"name":"Morning","prompt":"Summarize","cron":"0 9 * * *"}""",
            enabledContext,
        )
        val json = result.json()
        assertEquals("task_create", json["type"]?.jsonPrimitive?.content)
        assertEquals("task-1", json["task"]?.jsonObject?.get("id")?.jsonPrimitive?.content)
        coVerify(exactly = 1) {
            taskManager.createTask("Morning", "Summarize", "0 9 * * *", null)
        }
    }

    @Test
    fun listTasks_returnsValidEscapedJson() = runTest {
        coEvery { taskManager.listTasksSnapshot() } returns listOf(
            task(id = "task-1", name = "Quote \"test\"", prompt = "Line 1\nLine 2"),
        )

        val json = provider.execute("task_list", "{}", enabledContext).json()
        val tasks = json["tasks"]!!.jsonArray
        assertEquals(1, tasks.size)
        assertEquals("Quote \"test\"", tasks[0].jsonObject["name"]?.jsonPrimitive?.content)
        assertEquals("Line 1\nLine 2", tasks[0].jsonObject["prompt"]?.jsonPrimitive?.content)
    }

    @Test
    fun deleteTask_handlesDeletedMissingAndAmbiguous() = runTest {
        val first = task(id = "task-1", name = "Daily")
        val second = task(id = "task-2", name = "Daily")
        coEvery { taskManager.deleteTaskByIdOrName("task-1") } returns
            TaskManager.DeleteResult.Deleted(first)
        coEvery { taskManager.deleteTaskByIdOrName("missing") } returns
            TaskManager.DeleteResult.NotFound
        coEvery { taskManager.deleteTaskByIdOrName("Daily") } returns
            TaskManager.DeleteResult.Ambiguous(listOf(first, second))

        val deleted = provider.execute(
            "task_delete", """{"id_or_name":"task-1"}""", enabledContext,
        ).json()
        assertEquals("true", deleted["deleted"]?.jsonPrimitive?.content)

        assertTrue(
            provider.execute("task_delete", """{"id_or_name":"missing"}""", enabledContext)
                .startsWith("Error:"),
        )
        val ambiguous = provider.execute(
            "task_delete", """{"id_or_name":"Daily"}""", enabledContext,
        )
        assertTrue(ambiguous.startsWith("Error:"))
        assertTrue(ambiguous.contains("task-1"))
        assertTrue(ambiguous.contains("task-2"))
    }

    @Test
    fun startLoop_appliesSafeDefaultAndReturnsJson() = runTest {
        val loop = LoopEntity(
            conversationId = "conversation-1",
            intervalMs = 60_000L,
            prompt = null,
            nextFireAt = 123_456L,
            maxCycles = 10,
        )
        coEvery {
            loopManager.startLoop("conversation-1", 60_000L, null, 10)
        } returns LoopManager.StartResult.Started(loop)

        val json = provider.execute(
            "loop_start", """{"interval_seconds":60,"prompt":"  "}""", enabledContext,
        ).json()
        assertEquals("started", json["status"]?.jsonPrimitive?.content)
        assertEquals("10", json["loop"]?.jsonObject?.get("max_cycles")?.jsonPrimitive?.content)
        coVerify(exactly = 1) {
            loopManager.startLoop("conversation-1", 60_000L, null, 10)
        }
    }

    @Test
    fun startLoop_rejectsUnsafeRangesWithoutCallingManager() = runTest {
        val shortInterval = provider.execute(
            "loop_start", """{"interval_seconds":5}""", enabledContext,
        )
        val tooManyCycles = provider.execute(
            "loop_start", """{"interval_seconds":60,"max_cycles":101}""", enabledContext,
        )

        assertTrue(shortInterval.startsWith("Error:"))
        assertTrue(tooManyCycles.startsWith("Error:"))
        coVerify(exactly = 0) { loopManager.startLoop(any(), any(), any(), any()) }
    }

    @Test
    fun startLoop_reportsConflictAndMissingConversation() = runTest {
        val existing = LoopEntity(
            conversationId = "conversation-1",
            intervalMs = 60_000L,
            nextFireAt = 123L,
            maxCycles = 10,
        )
        coEvery {
            loopManager.startLoop("conversation-1", 60_000L, null, 10)
        } returns LoopManager.StartResult.Conflict(existing)

        val conflict = provider.execute(
            "loop_start", """{"interval_seconds":60}""", enabledContext,
        )
        assertTrue(conflict.startsWith("Error:"))

        val missingContext = provider.execute(
            "loop_start",
            """{"interval_seconds":60}""",
            enabledContext.copy(conversationId = null),
        )
        assertTrue(missingContext.startsWith("Error:"))
    }

    @Test
    fun stopLoop_isIdempotentForAlreadyStopped() = runTest {
        coEvery { loopManager.stopLoop("conversation-1") } returns
            LoopManager.StopResult.AlreadyStopped

        val json = provider.execute("loop_stop", "{}", enabledContext).json()
        assertEquals("already_stopped", json["status"]?.jsonPrimitive?.content)
        assertEquals("conversation-1", json["conversation_id"]?.jsonPrimitive?.content)
    }

    @Test
    fun stopLoop_notFoundReturnsError() = runTest {
        coEvery { loopManager.stopLoop("conversation-1") } returns LoopManager.StopResult.NotFound

        val result = provider.execute("loop_stop", "{}", enabledContext)
        assertTrue(result.startsWith("Error:"))
    }

    @Test
    fun createTask_offersOptionalSystemPromptParameter() {
        val createTask = provider.definitions(enabledContext)
            .single { it.function.name == "task_create" }

        assertTrue(createTask.function.parameters.properties.containsKey("system_prompt"))
        assertFalse(createTask.function.parameters.required.contains("system_prompt"))
    }

    @Test
    fun createTask_resolvesSavedSystemPromptByTitleAndFailsClosedWhenMissing() = runTest {
        val prompts = listOf(
            SystemPromptEntry(id = "prompt-1", title = "Research"),
            SystemPromptEntry(id = "prompt-2", title = "Ops"),
        )
        val withPrompts = AutomationToolProvider(taskManager, loopManager, { prompts })
        coEvery { taskManager.createTask(any(), any(), any(), any(), any()) } returns
            task(id = "task-1", name = "Morning").copy(systemPromptId = "prompt-1")

        val json = withPrompts.execute(
            "task_create",
            """{"name":"Morning","prompt":"Summarize","cron":"0 9 * * *","system_prompt":"research"}""",
            enabledContext,
        ).json()
        assertEquals(
            "prompt-1",
            json["task"]?.jsonObject?.get("system_prompt_id")?.jsonPrimitive?.content,
        )
        coVerify(exactly = 1) {
            taskManager.createTask("Morning", "Summarize", "0 9 * * *", null, "prompt-1")
        }

        val missing = withPrompts.execute(
            "task_create",
            """{"name":"Morning","prompt":"Summarize","cron":"0 9 * * *","system_prompt":"Unknown"}""",
            enabledContext,
        )
        assertTrue(missing.startsWith("Error:"))
        // The unresolved prompt must not reach the manager as a silent app-default fallback.
        coVerify(exactly = 1) { taskManager.createTask(any(), any(), any(), any(), any()) }
    }

    private fun task(
        id: String,
        name: String,
        prompt: String = "Prompt",
        cron: String = "0 9 * * *",
    ) = TaskEntity(
        id = id,
        name = name,
        prompt = prompt,
        cronExpr = cron,
        nextRunAt = 1_000L,
    )

    private fun String.json() = Json.parseToJsonElement(this).jsonObject
}
