package com.newoether.agora.remote

import org.junit.Assert.*
import org.junit.Test

class RemoteSendAvailabilityTest {
    private val state = RemoteState(queued = listOf(RemoteQueuedMessage("item", "client", "draft")))

    @Test fun queueReleasesImmediatelyButCannotStopWithoutLiveTurn() {
        val attempt = RemoteAttempt("client", "draft", RemoteDelivery.QUEUED)
        val released = state.sendAvailability(true, attempt, null, false)
        assertFalse(released.submitting)
        assertTrue(released.showStop)
        assertFalse(released.actionable)
        assertFalse(state.sendAvailability(true, attempt, null, true).showStop)
        assertFalse(state.sendAvailability(true, attempt.copy(delivery = RemoteDelivery.DELIVERED), "client", false).submitting)
    }

    @Test fun directDeliveryWaitsForItsOwnFrame() {
        for (delivery in listOf(RemoteDelivery.SUBMITTING, RemoteDelivery.ACCEPTED, RemoteDelivery.DELIVERED)) {
            val attempt = RemoteAttempt("client", "draft", delivery)
            val send = state.sendAvailability(true, attempt, "older", true)
            assertTrue(send.submitting)
            assertFalse(send.actionable)
            assertFalse(send.voiceCanSend)
        }
    }
}
