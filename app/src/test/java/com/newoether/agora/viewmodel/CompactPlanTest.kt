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
        every { goalEnabled } returns MutableStateFlow(true)
        every { planAfterCompact } returns MutableStateFlow(true)
    }
    every { memoryManager.catalog() } returns "memory catalog"
}

class CompactPlanTest {
    private val plan = ConversationPlan(listOf(ConversationTodoItem("todo")), PlanGoal("</conversation_plan>", "active"))
    private val context = GenerationContext(planAfterCompact = true, plan = plan, goalEnabled = true)
    private fun summary(id: String) = ChatMessage(
        id = ModelConstants.COMPACT_MSG_PREFIX + id, text = id, participant = Participant.MODEL,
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
        assertSame(path, context.copy(disabledToolGroups = setOf("todo")).withCompactPlan(path))
        assertSame(path, context.copy(plan = ConversationPlan()).withCompactPlan(path))
        assertNull(context.withCompactPlan(path.takeLast(1)).single().compactPlan)
        assertFalse(context.copy(goalEnabled = false).withCompactPlan(path)[1].compactPlan!!.contains("goal"))
        assertFalse(context.copy(todoEnabled = false).withCompactPlan(path)[1].compactPlan!!.contains("todos"))
    }
}
