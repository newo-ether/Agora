package com.newoether.agora.webui

import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.SyncLifecycle
import com.newoether.agora.data.local.SyncRoot
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.sync.ChatSyncChange
import com.newoether.agora.sync.PeerSyncService
import com.newoether.agora.sync.PeerSyncState
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebConversationSyncTest {
    private val open = MutableStateFlow(WebUiChatSession.OpenTarget("open", 1, false))
    private val session = mockk<WebUiChatSession> {
        every { openTarget } returns open
    }
    private val row = ChatEntity("drawer", "Title", createdAt = 45)
    private var chat: ChatEntity? = row
    private var visible = true
    private var binding: SyncRoot? = null
    private var mode = "active"
    private val repository = mockk<ConversationRepository> {
        coEvery { getConversation(any()) } answers { chat }
        coEvery { isHiddenBySync(any()) } answers { !visible }
        every { database } returns mockk {
            every { syncHistoryDao() } returns mockk {
                coEvery { local(any()) } answers { binding }
                coEvery { state(any()) } answers {
                    binding?.let { SyncLifecycle(it.root, it.pair, it.conversationId, mode, null) }
                }
            }
        }
    }
    private var pair: String? = "confirmed"
    private val service = MutableStateFlow(PeerSyncState(enabled = true, paired = true))
    private var generation = 0L
    private val statuses = MutableStateFlow(mapOf("drawer" to "Waiting for desktop"))
    private val changes = mutableListOf<ChatSyncChange>()
    private var beforeAdmission: () -> Unit = {}
    private var fail = false
    private val peer = mockk<PeerSyncService> {
        every { pairId } answers { pair }
        every { state } returns service
        every { audience } returns "Desktop"
        every { pauseGeneration } answers { generation }
        every { chatStatuses } returns statuses
        every { lastConfirmed } returns MutableStateFlow(mapOf("drawer" to 12345L))
        coEvery { changeChatSync("drawer", any(), any(), any()) } coAnswers {
            // Simulate a competing local action before acquisition of the native grants mutex.
            beforeAdmission()
            check(arg<suspend () -> Boolean>(3)())
            if (fail) error("private/path")
            val action = arg<ChatSyncChange>(1)
            changes += action
            when (action) {
                ChatSyncChange.START -> {
                    mode = "active"
                    binding = SyncRoot("grant", "confirmed", "drawer")
                }
                ChatSyncChange.STOP -> binding = null
                else -> Unit
            }
        }
    }

    private var connected = true
    private fun socket(id: String = "socket") = WebConversationSync(id, session, repository, { peer }) { connected }
    private val sync = socket()
    private var action = 0L
    private fun command(value: String, token: String? = null) = WebSyncCommand(
        type = "conversation_sync", value = value, requestId = token, connectionId = "socket",
        seq = 1, conversationId = "drawer", actionId = ++action,
    )
    private suspend fun inspect() = checkNotNull(sync.handle(command("inspect")))

    @Test fun onlyPairedVisibleUserRootsAreEligible() = runTest {
        for (candidate in listOf(null, row.copy(taskId = "task"), row.copy(origin = "loop"),
            row.copy(parentConversationId = "other"))) {
            chat = candidate
            assertFalse(inspect().available)
        }
        chat = row
        visible = false
        assertFalse(inspect().available)
        visible = true
        pair = null
        assertFalse(inspect().available)
        pair = "changed"
        binding = SyncRoot("root", "confirmed", "drawer")
        assertFalse(inspect().available)
        pair = "confirmed"
        mode = "trash"
        assertFalse(inspect().available)
        assertTrue(changes.isEmpty())
    }

    @Test fun oneShotTokensCannotCrossTargetsOrConnections() = runTest {
        val obsolete = inspect()
        inspect()
        assertFalse(sync.handle(command("start", obsolete.requestId))!!.success)
        val request = command("start", inspect().requestId)
        assertNull(sync.handle(request.copy(connectionId = "stale")))
        assertNull(sync.handle(request.copy(actionId = 0)))
        assertNull(sync.handle(request.copy(seq = 2)))
        assertFalse(socket("new").handle(request.copy(connectionId = "new"))!!.success)
        assertFalse(sync.handle(request.copy(conversationId = "open"))!!.success)
        assertFalse(sync.handle(request)!!.success)
        assertTrue(changes.isEmpty())
    }

    @Test fun pairGrantAndRowAreCheckedAgainAfterWaitingForAdmission() = runTest {
        binding = SyncRoot("grant", "confirmed", "drawer")
        val original = binding
        val races = listOf<() -> Unit>(
            { pair = "replaced" }, { generation++ }, { binding = null },
            { binding = original!!.copy(root = "regranted") }, { mode = "paused" },
            { chat = row.copy(createdAt = 46) }, { visible = false }, { chat = row.copy(origin = "task") },
        )
        for (race in races) {
            pair = "confirmed"
            binding = original
            mode = "active"
            chat = row
            visible = true
            beforeAdmission = race
            val request = command("stop", inspect().requestId)
            assertFalse(sync.handle(request)!!.success)
        }
        assertTrue(changes.isEmpty())
    }

    @Test fun staleOpenOrDisconnectedWhileAwaitingTheLockCannotStart() = runTest {
        beforeAdmission = { connected = false }
        assertNull(sync.handle(command("start", inspect().requestId)))
        connected = true
        beforeAdmission = { open.value = WebUiChatSession.OpenTarget("different", 1, true) }
        assertNull(sync.handle(command("start", inspect().requestId)))
        assertTrue(changes.isEmpty())
    }

    @Test fun retryRequiresAnActiveRetryableGrantAndStopRemainsAvailableWhenPaused() = runTest {
        val initial = inspect()
        assertNull(initial.lastConfirmed)
        assertFalse(initial.canRetry)
        assertFalse(sync.handle(command("retry", initial.requestId))!!.success)
        binding = SyncRoot("root", "confirmed", "drawer")
        mode = "paused"
        val paused = inspect()
        assertTrue(paused.shared && paused.paused)
        assertFalse(paused.canRetry)
        val resumed = sync.handle(command("start", paused.requestId))!!
        assertEquals(12345L, resumed.lastConfirmed)
        assertEquals("offline", resumed.status)
        assertTrue(resumed.canRetry)
        assertTrue(sync.handle(command("retry", resumed.requestId))!!.success)
        statuses.value = mapOf("drawer" to "Synced")
        assertFalse(sync.handle(command("retry", inspect().requestId))!!.success)
        service.value = service.value.copy(enabled = false)
        assertTrue(sync.handle(command("stop", inspect().requestId))!!.success)
        assertFalse(sync.handle(command("start", inspect().requestId))!!.success)
        assertEquals(listOf(ChatSyncChange.START, ChatSyncChange.RETRY, ChatSyncChange.STOP), changes)
    }

    @Test fun failedMutationConsumesOfferAndNeverReturnsExceptionData() = runTest {
        val request = command("start", inspect().requestId)
        fail = true
        val failure = sync.handle(request)!!
        assertFalse(failure.success)
        assertEquals("", failure.requestId)
        assertFalse(failure.toString().contains("private/path"))
        fail = false
        assertFalse(sync.handle(request)!!.success)
        assertTrue(changes.isEmpty())
    }

    @Test(expected = CancellationException::class)
    fun cancellationIsNotTranslatedIntoAReply() = runTest {
        beforeAdmission = { throw CancellationException() }
        sync.handle(command("start", inspect().requestId))
    }
}
