package com.newoether.agora.viewmodel

import com.newoether.agora.tool.AutomationScope
import com.newoether.agora.util.Constants
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ScheduledRemoteAdmissionTest {
    @Test fun schedulingKeepsThePhoneGrantWithoutUnlockingOtherTools() = runTest {
        var revision: String? = "scope"
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false, remoteRevision = { revision })
        suspend fun capture(automatic: Boolean, phone: Boolean = false) = fixture.builder.captureAdmissionSnapshot(
            "conversation", "run", fixture.modelId, automationCaller = automatic, fromPhone = phone,
        )
        assertNull(capture(false).context.actions.remoteRevision)
        assertEquals("scope", capture(false, true).context.actions.remoteRevision)
        for (kind in listOf("task", "loop")) {
            val snapshot = capture(true)
            val fg = scopeScheduledTurn(snapshot, kind)
            val bg = snapshot.context.actions.forAutomation(kind)
            assertEquals("scope", fg.context.actions.remoteRevision)
            assertEquals(fg.context.actions, bg)
            assertTrue(bg.phone.automationCaller)
            assertEquals(if (kind == "loop") AutomationScope.LOOP_ONLY else AutomationScope.NONE, bg.automationScope)
            assertNull(fg.context.forConversation(null, true).actions.remoteRevision)
            assertNull(fg.context.withoutTools().actions.remoteRevision)
            assertNull(ChildAdmission(fg.context, fg.transcription).applyTo(snapshot).context.actions.remoteRevision)
            assertNull(fg.automaticCompact.generationContext.actions.remoteRevision)
        }
        revision = null
        assertNull(capture(true).context.actions.remoteRevision)
    }

    @Test fun coldStartWaitsForScopeAndPreservedCompactMatchesTheTurn() = runTest {
        val ready = CompletableDeferred<String>()
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false, compactPreserveSystemPrompt = true,
            remoteRevision = { ready.await() })
        val pending = async {
            fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId, automationCaller = true)
        }
        testScheduler.runCurrent()
        assertFalse(pending.isCompleted)
        ready.complete("loaded")
        val snapshot = scopeScheduledTurn(pending.await(), "loop")
        assertEquals("loaded", snapshot.context.actions.remoteRevision)
        assertEquals("loaded", snapshot.automaticCompact.generationContext.actions.remoteRevision)
    }

    @Test fun minimalModeDoesNotLoadRemote() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_LOCAL, true, remoteRevision = { error("not requested") })
        val snapshot = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId, automationCaller = true)
        assertNull(snapshot.context.actions.remoteRevision)
    }
}
