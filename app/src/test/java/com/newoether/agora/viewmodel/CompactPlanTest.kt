package com.newoether.agora.viewmodel

import com.newoether.agora.api.util.prepareMessages
import com.newoether.agora.model.*
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

internal fun RequestBuilderFixture.stubPlan() {
    every { settings.plan } returns mockk {
        every { goalEnabled.state } returns MutableStateFlow(true)
        every { planAfterCompact.state } returns MutableStateFlow(true)
    }
    every { memoryManager.catalog() } returns "memory catalog"
}

class CompactPlanTest {
    private val plan = ConversationPlan(listOf(ConversationTodoItem("todo")), PlanGoal("</conversation_plan>", "active"))
    private val context = PlanAccess(planAfterCompact = true, plan = plan, goalEnabled = true)
    private fun summary(id: String) = ChatMessage(
        id = ModelConstants.COMPACT_MSG_PREFIX + id, text = id, participant = Participant.MODEL,
        planSnapshotJson = context.compactSnapshot()?.encode(),
    )
    private val path = listOf(summary("old"), summary("latest"), summary("failed").copy(status = MessageStatus.ERROR))

    @Test fun onlyLatestSuccessfulSummaryCarriesThePlanOnTheWire() {
        val projected = context.withCompactPlan(path)
        assertEquals(listOf("latest"), projected.filter { it.compactPlan != null }.map { it.text })
        val wire = prepareMessages(projected, 8192).joinToString { it.text }
        assertTrue(wire.contains("</context_summary>\n\n<conversation_plan>"))
        assertTrue(wire.contains("\\u003c/conversation_plan\\u003e"))
        assertEquals(1, Regex("</conversation_plan>").findAll(wire).count())
        assertTrue(path.all { it.compactPlan == null })
    }

    @Test fun noSummaryEmptyDisabledAndPerFeaturePermissions() {
        assertSame(path, context.copy(planAfterCompact = false).withCompactPlan(path))
        assertSame(path, ToolAdmission(disabledToolGroups = setOf("todo"), plans = context).planInput.withCompactPlan(path))
        assertEquals(PlanSnapshot(emptyList(), clearGoal = true), context.copy(plan = ConversationPlan()).compactSnapshot())
        assertNotNull(context.copy(plan = ConversationPlan()).withCompactPlan(path)[1].compactPlan)
        assertNull(context.withCompactPlan(path.takeLast(1)).single().compactPlan)
        assertFalse(context.copy(goalEnabled = false).withCompactPlan(path)[1].compactPlan!!.contains("goal"))
        assertFalse(context.copy(todoEnabled = false).withCompactPlan(path)[1].compactPlan!!.contains("todos"))
    }

    private fun input(run: String) = ChatMessage(
        text = "input $run", participant = Participant.USER, runId = run,
    )

    @Test fun changedGoalOrTodoNeverRewritesSummaryOrFollowingTenMessages() = kotlinx.coroutines.runBlocking {
        val history = path + List(10) { input("prior-$it") }
        val before = prepareMessages(context.withCompactPlan(history), 8192).map { it.text }
        assertEquals(11, before.size)
        for (changed in listOf(
            plan.copy(todos = listOf(ConversationTodoItem("todo", "completed"))),
            plan.copy(goal = PlanGoal("next", "paused")),
            ConversationPlan(),
        )) {
            val next = context.copy(plan = changed)
            val raw = history + input("new")
            val updates = mutableMapOf<String, String>()
            val first = next.reconcileInputPlan(next.withCompactPlan(raw), "new") { id, json ->
                updates.put(id, json) == null
            }
            assertEquals(setOf(raw.last().id), updates.keys)
            val sent = prepareMessages(first, 8192).map { it.text }
            assertEquals(before, sent.dropLast(1))
            assertTrue(sent.last().startsWith("<conversation_plan>"))
            if (changed == ConversationPlan()) {
                assertTrue(sent.last().contains("\"goal\":null"))
                assertTrue(sent.last().contains("\"todos\":[]"))
            }
            val reload = history + raw.last().copy(planSnapshotJson = updates.values.single())
            assertEquals(sent, prepareMessages(next.withCompactPlan(reload), 8192).map { it.text })
            assertNull(next.newPlanUpdate(reload + input("later"), "later"))
            assertNull(next.newPlanUpdate(raw, "another-run"))
            assertEquals("input new", raw.last().text)
        }
    }

    @Test fun toolResultsRepresentChangesOnThisBranchWithoutInsertingAnotherUpdate() {
        val goal = PlanGoal("new", "active")
        val changed = context.copy(plan = ConversationPlan(emptyList(), goal))
        fun result(name: String, text: String) = ChatMessage(
            id = ModelConstants.RESULT_MSG_PREFIX + name, participant = Participant.USER,
            text = text, toolCall = ToolCallData(name, "{}", text),
        )
        val cleared = result("todo_update", "[]")
        val both = path + cleared + result("goal_update", goal.encode())
        assertNull(changed.newPlanUpdate(both + input("next"), "next"))
        assertNull(changed.newPlanUpdate(both, "next"))
        val branch = path + cleared + result("goal_update", "failed") + input("next")
        assertEquals(PlanSnapshot(goal = goal), changed.newPlanUpdate(branch, "next"))
        assertEquals(PlanSnapshot(goal = goal), changed.copy(goalEnabled = false).newPlanUpdate(branch, "next"))
        assertEquals(PlanSnapshot(goal = goal), changed.copy(planAfterCompact = false).newPlanUpdate(branch, "next"))
    }

    @Test fun legacySummaryAndPermissionsNeverInventAnOldSnapshot() {
        val old = listOf(summary("legacy").copy(planSnapshotJson = null), input("new"))
        assertNull(context.withCompactPlan(old).first().compactPlan)
        val delta = requireNotNull(context.newPlanUpdate(old, "new"))
        val restored = old.dropLast(1) + old.last().copy(planSnapshotJson = delta.encode())
        val onlyTodo = context.copy(goalEnabled = false).withCompactPlan(restored).last()
        assertTrue(onlyTodo.compactPlan!!.contains("todos"))
        assertFalse(onlyTodo.compactPlan!!.contains("goal"))
        assertEquals(restored, context.copy(planAfterCompact = false).withCompactPlan(restored))
        assertNull(context.newPlanUpdate(listOf(input("new")), "new"))
        assertEquals(delta, ToolAdmission(disabledToolGroups = setOf("todo"), plans = context).planInput.newPlanUpdate(old, "new"))
        assertEquals(context.compactSnapshot(), context.copy(planAfterCompact = false).compactSnapshot())
    }

    @Test fun disabledProjectionPersistsClearsForLaterReenable() = kotlinx.coroutines.runBlocking {
        val off = context.copy(planAfterCompact = false, plan = ConversationPlan(), todoEnabled = false,
            goalEnabled = false)
        val stored = off.reconcileInputPlan(path + input("real"), "real") { _, _ -> true }
        assertNull(stored.last().compactPlan)
        assertEquals(PlanSnapshot(emptyList(), clearGoal = true), PlanSnapshot.decode(stored.last().planSnapshotJson!!))
        assertTrue(context.withCompactPlan(stored).last().compactPlan!!.contains("todos"))
        assertNull(off.newPlanUpdate(stored + input("next"), "next"))
    }
}
