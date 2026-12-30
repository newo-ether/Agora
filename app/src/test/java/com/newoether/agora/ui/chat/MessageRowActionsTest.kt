package com.newoether.agora.ui.chat

import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessagePermissions
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.model.RunMessagePresentation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageRowActionsTest {
    private val row = ChatMessage(id = "terminal", text = "hydrated", participant = Participant.MODEL)
    private val targets = RunMessagePresentation(
        branchAnchorParentId = "parent", branchAnchorMessageId = "root", deleteTargetMessageId = "root",
    )

    @Test
    fun localSwitchUsesAnchorWhileSharingUsesVisibleId() {
        val routed = mutableListOf<String>()
        val local = MessageCommands.Local(
            switch = { parent, id, direction -> routed.add("$parent:$id:$direction") },
            share = { routed.add(it) },
            recompact = { routed.add("compact:$it") },
        )
        val actions = MessageRowActions(row, targets, local)
        assertNull(actions.permissions)
        actions.switch(1)
        actions.share()
        actions.recompact()
        MessageRowActions(row, RunMessagePresentation(), local).switch(-1)
        assertEquals(listOf("parent:root:1", "terminal", "compact:terminal"), routed)
        assertEquals("root", actions.requestDeletion().targetMessageId)
    }

    @Test
    fun remoteUsesVisibleIdForSwitchAndHydratedPayloadForSharing() {
        val routed = mutableListOf<String>()
        val grant = MessagePermissions(revision = "one", regenerate = true)
        val binding = ExternalMessageActions(
            permissions = { grant },
            edit = { _, _ -> false },
            switch = { id, direction -> routed.add("$id:$direction") },
            share = { assertSame(row, it); routed.add(it.text) },
            regenerate = { routed.add("regenerate:$it") },
            fork = {},
            delete = { _, _ -> error("Whole-conversation deletion cannot use a Remote row") },
        )
        val actions = MessageRowActions(row, targets, MessageCommands.Remote(binding)) {
            error("A page does not describe Remote deletion scope")
        }
        assertSame(grant, actions.permissions)
        actions.switch(-1)
        actions.share()
        actions.recompact()
        assertEquals(listOf("terminal:-1", "hydrated", "regenerate:terminal"), routed)
        val request = actions.requestDeletion()
        assertFalse(request.deletesConversation)
        assertFalse(actions.delete(request.copy(deletesConversation = true)) {})
    }

    @Test
    fun outgoingRemoteFrameCannotFallBackToLocalMutations() = runBlocking {
        val history = MessageRowActions(row, targets, MessageCommands.Remote(null))
        assertSame(MessagePermissions.HistoryOnly, history.permissions)
        assertFalse(history.edit(row.id, "new text"))
        assertFalse(history.regenerate(row.id))
        assertFalse(history.delete(history.requestDeletion()) {})
    }

    @Test
    fun singleFlightEditCanRetryAndLateSuccessCannotCloseReopenedEditor() = runBlocking {
        val editor = MessageEditor(this)
        editor.start(row.id)
        val slow = CompletableDeferred<Boolean>()
        var attempts = 0
        repeat(2) { editor.submit(row.id, "first") { _, _ -> attempts++; slow.await() } }
        yield()
        assertEquals(1, attempts)
        assertEquals(row.id, editor.pendingId)
        editor.cancel()
        editor.start(row.id)
        slow.complete(true)
        yield()
        assertNull(editor.pendingId)
        assertEquals(row.id, editor.editingId)
        editor.submit(row.id, "retry") { _, _ -> throw CancellationException() }
        yield()
        assertNull(editor.pendingId)
        assertEquals(row.id, editor.editingId)
        editor.submit(row.id, "retry") { _, _ -> false }
        yield()
        assertEquals(row.id, editor.editingId)
        editor.submit(row.id, "accepted") { _, _ -> true }
        yield()
        assertNull(editor.editingId)
    }

    @Test
    fun streamingAndPreviewAreRestrictedToTheRightStatusAndRow() {
        val preview = MutableStateFlow("summary")
        val marker = row.copy(id = "compact_boundary")
        for (status in MessageStatus.entries) {
            val current = marker.copy(status = status)
            val run = MessageRun(streamingMessage = current, isCompacting = true, compactPreview = preview)
            val active = status in setOf(MessageStatus.SENDING, MessageStatus.THINKING)
            assertEquals(active || status in setOf(MessageStatus.TOOL_CALLING, MessageStatus.TRANSCRIBING), run.streaming(current))
            assertFalse(run.streaming(current.copy(participant = Participant.USER)))
            assertFalse(run.streaming(current.copy(id = "queued")))
            assertSame(if (active) preview else null, run.preview(current))
            assertNull(run.preview(row.copy(status = status)))
            assertFalse(run.compactActionsEnabled)
        }
        assertTrue(MessageRun().compactActionsEnabled)
    }
}
