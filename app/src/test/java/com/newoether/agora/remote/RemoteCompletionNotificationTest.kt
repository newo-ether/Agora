package com.newoether.agora.remote

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteCompletionNotificationTest {
    private val wire = Json { ignoreUnknownKeys = true }
    private val pending = RemoteSessionStatus("chat", "active", activeTurnId = "summary")

    @Test fun silentCompletionRetainsTheExactTurnAndDoesNotMuteTheNextReply() {
        val status = wire.decodeFromString<RemoteSessionStatus>(
            """{"id":"chat","status":"active","activeTurnId":"reply","completedTurnId":"summary","silentCompletion":true}""",
        )
        assertFalse(status.shouldNotifyCompletion(pending, showing = false))
        val next = reconcileRemoteSessionStatus(pending, status)
        assertEquals("summary", next.completedTurnId)
        assertEquals("reply", next.activeTurnId)
        assertTrue(next.hasUnreadTurn)
        val answer = wire.decodeFromString<RemoteSessionStatus>(
            """{"id":"chat","status":"idle","completedTurnId":"reply","silentCompletion":false}""",
        )
        assertTrue(answer.shouldNotifyCompletion(next, showing = false))
    }

    @Test fun silentIdleCompactCannotTriggerTheResponseChannel() {
        val idle = wire.decodeFromString<RemoteSessionStatus>(
            """{"id":"chat","status":"idle","completedTurnId":"summary","silentCompletion":true}""",
        )
        assertFalse(idle.shouldNotifyCompletion(pending, showing = false))
    }

    @Test fun unmarkedRepliesKeepTheLegacyVisibilityAndIdentityChecks() {
        val status = wire.decodeFromString<RemoteSessionStatus>(
            """{"id":"chat","status":"idle","completedTurnId":"summary"}""",
        )
        assertTrue(status.shouldNotifyCompletion(pending, showing = false))
        assertFalse(status.shouldNotifyCompletion(pending, showing = true))
        assertFalse(status.shouldNotifyCompletion(null, showing = false))
        assertFalse(status.shouldNotifyCompletion(pending.copy(id = "other"), showing = false))
        assertFalse(status.shouldNotifyCompletion(pending.copy(activeTurnId = "other"), false))
        assertFalse(status.copy(completedTurnId = null).shouldNotifyCompletion(pending, false))
        assertFalse(status.copy(requestId = "question").shouldNotifyCompletion(pending, false))
    }
}
