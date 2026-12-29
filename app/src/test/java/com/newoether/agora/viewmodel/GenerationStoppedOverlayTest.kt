package com.newoether.agora.viewmodel

import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationStoppedOverlayTest {

    @Test
    fun delayedStopDisplayCannotClearASuccessorOrLeakIntoItsUnboundStop() = runBlocking {
        val state = ConversationGenerationState("conversation", reclaimQueuedAttachments = {})
        try {
            val first = state.acquireForSend()!!
            val firstTarget = requireNotNull(state.generationSnapshot.value.stopTarget)
            val firstStreams = state.streamScope
            state.bindRun(first, "first-run", pass = 2)
            val message = ChatMessage(
                id = "model", runId = "first-run", text = "partial",
                participant = Participant.MODEL, status = MessageStatus.SENDING,
            )
            state.streamUpdate(first, message)
            val firstCompletion = state.stop(firstTarget.ownerToken).completion(success = true)
            assertEquals(MessageStatus.STOPPED, state.streamingMessage.value?.status)

            // Simulate a synchronous queue claim before the original display callback resumes.
            var next: Long? = null
            state.onQueueDrainRequested = { next = it.acquireForSend() }
            assertEquals(
                ConversationGenerationState.StopFinalizationOutcome.SETTLED,
                state.finishStopFinalization(firstCompletion),
            )
            state.onQueueDrainRequested = null
            val second = requireNotNull(next)
            val secondTarget = requireNotNull(state.generationSnapshot.value.stopTarget)
            assertTrue(secondTarget.requestId != firstTarget.requestId)
            assertNull(state.generationSnapshot.value.streamingMessage)
            state.bindRun(second, "second-run", pass = 3)
            state.streamUpdate(second, message.copy(id = "second-model", runId = "second-run"))
            var cancels = 0
            state.streamScope.register(GenerationCancelHandle { cancels++ })
            firstStreams.cancelAll()
            assertNull(state.stop(firstTarget.ownerToken).finalizationEffect)
            assertEquals(0, cancels)
            val secondCompletion = state.stop(secondTarget.ownerToken).completion(success = true)
            assertEquals(1, cancels)
            state.clearStoppedOverlay(firstCompletion.identity)
            val stopped = state.generationSnapshot.value
            assertEquals("second-run", stopped.streamingMessage?.runId)
            assertEquals(MessageStatus.STOPPED, stopped.streamingMessage?.status)
            assertEquals(secondTarget, stopped.stopTarget)

            state.finishStopFinalization(secondCompletion)
            state.acquireForSend()!!
            assertNull(state.streamingMessage.value)
            assertNull(state.stop().stoppedMessage)
            state.clearStoppedOverlay(secondCompletion.identity)
            assertNull(state.generationSnapshot.value.streamingMessage)
        } finally {
            state.dispose()
        }
    }

    @Test
    fun successfulStopDisplayClearsItsOwnOverlayOnlyAfterCommit() = runBlocking {
        val state = ConversationGenerationState("conversation", reclaimQueuedAttachments = {})
        try {
            val token = state.acquireForSend()!!
            state.bindRun(token, "first-run", pass = 2)
            state.streamUpdate(token, ChatMessage(
                id = "model", runId = "first-run", text = "partial",
                participant = Participant.MODEL, status = MessageStatus.SENDING,
            ))
            val completion = state.stop().completion(success = true)
            state.finishStopFinalization(completion)
            assertEquals(MessageStatus.STOPPED, state.generationSnapshot.value.streamingMessage?.status)
            state.clearStoppedOverlay(completion.identity)
            assertNull(state.generationSnapshot.value.streamingMessage)
        } finally {
            state.dispose()
        }
    }
}
