package com.newoether.agora.tool

import com.newoether.agora.data.local.ChatDao
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.model.RunEffectIdentity
import com.newoether.agora.viewmodel.GenerationContext
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoalToolProviderTest {
    private val dao = mockk<ChatDao>()
    private val repository = mockk<ConversationRepository> { every { chatDao } returns dao }
    private val provider = GoalToolProvider(repository)
    private val identity = RunEffectIdentity("c", 1L, "r", 2, "effect")
    private val context = GenerationContext(conversationId = "c", toolEffectIdentity = identity, goalEnabled = true)

    @Test fun goalsRespectTheOwnerPassAndPlanSwitch() = runTest {
        val raw = """{"objective":"Finish","status":"active"}"""
        assertTrue(provider.definitions(context.copy(disabledToolGroups = setOf("todo"))).isEmpty())
        assertTrue(provider.definitions(context.copy(goalEnabled = false)).isEmpty())
        coEvery { dao.getConversationGoal("c") } returns raw
        coEvery { dao.updateConversationGoal("c", raw, "r", 2, any()) } returns 1 andThen 0
        coEvery { dao.updateConversationGoal("c", null, "r", 2, any()) } returns 1
        assertEquals(raw, provider.execute("goal_read", "{}", context))
        assertEquals(raw, provider.execute("goal_update", raw, context))
        assertFalse(runCatching { provider.execute("goal_update", raw, context) }.isSuccess)
        assertEquals("null", provider.execute("goal_update", """{"objective":"","status":"clear"}""", context))
    }
}
