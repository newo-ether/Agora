package com.newoether.agora.automation

import com.newoether.agora.model.ConversationCommand
import com.newoether.agora.model.RunEffect
import com.newoether.agora.model.RunEffectIdentity
import com.newoether.agora.model.RunEndReason
import com.newoether.agora.model.RunStatus
import com.newoether.agora.viewmodel.ConversationGenerationState
import com.newoether.agora.viewmodel.QueuedSend
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationRuntimeAdmissionTest {
    @Test
    fun idleConversation_entersTheExactNormalAcceptedInputContract() = runBlocking {
        val state = ConversationGenerationState("conversation", reclaimQueuedAttachments = {})

        val decision = AutomationRuntimeAdmission.request(state, "run", "automation-send")

        val accepted = decision as AutomationRuntimeAdmission.Decision.Accepted
        assertSame(state, accepted.state)
        assertEquals("conversation", accepted.inputEffect.identity.conversationId)
        assertEquals("run", accepted.inputEffect.identity.runId)
        assertEquals("automation-send", accepted.inputEffect.identity.effectId)
        assertTrue(state.generating.value)
        assertTrue(state.inputPersisted(accepted.inputEffect.identity))
        assertEquals("run", state.currentRunId())
        assertTrue(
            finalizeBoundRun(state, accepted.inputEffect.identity.ownerToken, "run"),
        )
    }

    @Test
    fun activeConversation_returnsBusyWithoutChangingTheCurrentRun() = runBlocking {
        val state = ConversationGenerationState("conversation", reclaimQueuedAttachments = {})
        val token = state.acquireForSend()!!
        state.bindRun(token, "active-run")

        val decision = AutomationRuntimeAdmission.request(state, "new-run", "automation-send")

        assertSame(AutomationRuntimeAdmission.Decision.Busy, decision)
        assertEquals("active-run", state.currentRunId())
        assertTrue(finalizeBoundRun(state, token, "active-run"))
    }

    @Test
    fun uninstalledAutomationClaim_canBeAbandonedByItsExactEffectIdentity() = runBlocking {
        val state = ConversationGenerationState("conversation", reclaimQueuedAttachments = {})
        val accepted = AutomationRuntimeAdmission.request(state, "run", "automation-send")
            as AutomationRuntimeAdmission.Decision.Accepted

        assertTrue(state.commands.abandonSendLaunch(accepted.inputEffect.identity))
        assertFalse(state.generating.value)
        assertFalse(state.inputPersisted(accepted.inputEffect.identity))
    }

    @Test
    fun pendingGuidance_cannotBeLeapfroggedByAnIdleAutomationSend() = runBlocking {
        val state = ConversationGenerationState("conversation", reclaimQueuedAttachments = {})
        state.enqueueSend(
            QueuedSend(
                id = "guidance",
                text = "later",
                modelId = "OpenAI:model",
                attachments = emptyList(),
                runId = "origin-run",
            )
        )

        val decision = AutomationRuntimeAdmission.request(state, "new-run", "automation-send")

        assertSame(AutomationRuntimeAdmission.Decision.Busy, decision)
        assertFalse(state.generating.value)
        assertEquals(listOf("guidance"), state.queuedSends.value.map { it.id })
        state.dispose()
        Unit
    }

    @Test
    fun claimedBatchHasPriorityAndFailedLeaseReturnsOnceInOrder() = runBlocking {
        val state = ConversationGenerationState("conversation", reclaimQueuedAttachments = {})
        fun input(id: String) = QueuedSend(
            id = id, text = id, modelId = "OpenAI:model", attachments = emptyList(), runId = "origin",
        )
        state.enqueueSend(input("first"))
        val claimed = checkNotNull(state.claimQueuedSends())
        assertTrue(state.queuedSends.value.isEmpty())
        assertSame(AutomationRuntimeAdmission.Decision.Busy,
            AutomationRuntimeAdmission.request(state, "run", "automation"))
        state.enqueueSend(input("second"))
        assertTrue(state.settleGuidanceClaim(claimed.id, durable = false))
        assertFalse(state.settleGuidanceClaim(claimed.id, durable = false))
        assertEquals(listOf("first", "second"), state.queuedSends.value.map { it.id })
        val retried = checkNotNull(state.claimQueuedSends())
        assertTrue(state.settleGuidanceClaim(retried.id, durable = true))
        val accepted = AutomationRuntimeAdmission.request(state, "next", "effect")
            as AutomationRuntimeAdmission.Decision.Accepted
        assertTrue(state.commands.abandonSendLaunch(accepted.inputEffect.identity))
        state.dispose()
        Unit
    }

    @Test
    fun simultaneousManualAndAutomationAdmissionGrantOneDurableInput() = runBlocking {
        val state = ConversationGenerationState("conversation", reclaimQueuedAttachments = {})
        val start = CompletableDeferred<Unit>()
        val manual = async(Dispatchers.Default) {
            start.await()
            state.queueMutationMutex.withLock {
                state.commands.requestSend("manual", "input", directOnly = false, hasPendingGuidance = false)
                    .effects.single()
            }
        }
        val automation = async(Dispatchers.Default) {
            start.await()
            AutomationRuntimeAdmission.request(state, "automatic", "direct")
        }
        start.complete(Unit)
        val input = manual.await()
        val owner = when (val result = automation.await()) {
            AutomationRuntimeAdmission.Decision.Busy -> {
                assertTrue(input is RunEffect.PersistAcceptedInput)
                (input as RunEffect.PersistAcceptedInput).identity
            }
            is AutomationRuntimeAdmission.Decision.Accepted -> {
                assertTrue(input is RunEffect.AcceptGuidance)
                assertEquals(result.inputEffect.identity.runId, (input as RunEffect.AcceptGuidance).identity.runId)
                result.inputEffect.identity
            }
        }
        assertTrue(state.inputPersisted(owner))
        assertFalse(state.inputPersisted(owner))
        assertEquals(owner.runId, state.currentRunId())
        assertTrue(finalizeBoundRun(state, owner.ownerToken, owner.runId))
        state.dispose()
        Unit
    }

    @Test
    fun stopFencesUnboundEffectsAndKeepsBoundRunBusyUntilDurableSettlement() = runBlocking {
        val state = ConversationGenerationState("conversation", reclaimQueuedAttachments = {})
        suspend fun claim(id: String) = (AutomationRuntimeAdmission.request(state, id, "effect-$id")
            as AutomationRuntimeAdmission.Decision.Accepted).inputEffect.identity
        val before = claim("before")
        assertEquals(null, state.stop().finalizationEffect)
        val after = claim("after")
        assertFalse(state.inputPersisted(before))
        assertTrue(state.inputPersisted(after))
        val stop = checkNotNull(state.stop().finalizationEffect)
        assertEquals(after.runId, stop.identity.runId)
        assertSame(AutomationRuntimeAdmission.Decision.Busy,
            AutomationRuntimeAdmission.request(state, "too-early", "late"))
        assertEquals(ConversationGenerationState.StopFinalizationOutcome.SETTLED,
            state.finishStopFinalization(ConversationCommand.PersistenceSettled(stop.identity, success = true)))
        assertFalse(state.generating.value)
        state.dispose()
        Unit
    }

    private suspend fun finalizeBoundRun(
        state: ConversationGenerationState,
        ownerToken: Long,
        runId: String,
    ): Boolean {
        val identity = RunEffectIdentity(
            conversationId = "conversation",
            ownerToken = ownerToken,
            runId = runId,
            pass = 0,
            effectId = "finalize-$runId-0",
        )
        state.commands.requestRunFinalization(
            identity,
            RunStatus.COMPLETED,
            RunEndReason.MODEL_COMPLETED,
            markConversationUnread = true,
        )
        state.finishRunFinalization(identity, success = true)
        return state.endGeneration(ownerToken)
    }
}
