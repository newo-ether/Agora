package com.newoether.agora.ui.settings.datacontrol

import com.newoether.agora.data.ConversationDeletionTarget
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageDeletionTest {
    private val target = ConversationDeletionTarget("chat", 23L, "task", "parent", 42L)

    @Test
    fun rejectedRequestReturnsFailureWithoutWaitingForCallback() = runBlocking {
        var attempts = 0
        val result = deleteConversationAwait(target) { snapshot, _ ->
            assertSame(target, snapshot)
            attempts++
            false
        }
        assertEquals(1, attempts)
        assertFalse(result)
    }

    @Test
    fun acceptedRequestWaitsForCommitAndKeepsOriginalIdentity() = runBlocking {
        for (committed in listOf(true, false)) {
            lateinit var finish: (Boolean) -> Unit
            val pending = async(start = CoroutineStart.UNDISPATCHED) {
                deleteConversationAwait(target) { snapshot, callback ->
                    assertSame(target, snapshot)
                    finish = callback
                    true
                }
            }
            assertFalse(pending.isCompleted)
            finish(committed)
            assertEquals(committed, pending.await())
            finish(!committed)
            assertEquals(committed, pending.await())
        }
    }

    @Test
    fun leavingStorageIgnoresLateCompletion() = runBlocking {
        lateinit var finish: (Boolean) -> Unit
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            deleteConversationAwait(target) { _, callback ->
                finish = callback
                true
            }
        }
        pending.cancelAndJoin()
        finish(true)
        assertTrue(pending.isCancelled)
    }

    @Test
    fun synchronousFailureDoesNotResumeTwiceWhenRejected() = runBlocking {
        assertFalse(deleteConversationAwait(target) { _, callback ->
            callback(false)
            false
        })
    }
}
