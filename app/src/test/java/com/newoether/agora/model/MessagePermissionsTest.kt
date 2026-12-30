package com.newoether.agora.model

import org.junit.Assert.*
import org.junit.Test

class MessagePermissionsTest {
    private val user = ChatMessage(id = "user", text = "question", participant = Participant.USER)
    private val root = ChatMessage(id = "root", text = "start", participant = Participant.MODEL,
        parentId = user.id, runId = "run", timestamp = 1)
    private val tail = root.copy(id = "tail", parentId = root.id, text = "", timestamp = 2)
    private val visible = listOf(user, root, tail)
    private val local = RunUiProjection.project(visible, visible + root.copy(id = "next", runId = "other"))

    @Test fun hydratedCopyKeepsLocalGenerationRootAndIndependentUserControls() {
        val answer = tail.copy(text = "hydrated").presentActions(local[tail.id], null, false)
        assertTrue(answer.showActions)
        assertEquals("hydrated", answer.copyText)
        assertEquals(root.id, answer.deleteTargetMessageId)
        assertEquals(root.id, answer.branchAnchorMessageId)
        assertEquals(user.id, answer.branchAnchorParentId)
        assertEquals(2, answer.totalBranches)
        assertFalse(root.presentActions(local[root.id], null, false).showActions)
        assertFalse(user.presentActions(local[user.id], null, false).showBranchSelector)
        assertNull(local.getValue(tail.id).copyText)
    }

    @Test fun externalPositionReplacesLocalSiblingsAndSelectionRemovesControls() {
        val position = MessagePermissions(branchIndex = 2, branchCount = 4, pending = true, agoraDesktop = true)
        val answer = tail.presentActions(local[tail.id], position, false)
        assertEquals(2, answer.branchIndex)
        assertEquals(4, answer.totalBranches)
        assertTrue(answer.showBranchSelector)
        assertNull(answer.branchAnchorParentId)
        assertEquals(tail.id, answer.branchAnchorMessageId)
        assertEquals(tail.id, answer.deleteTargetMessageId)
        assertEquals(RunMessagePresentation(), tail.presentActions(local[tail.id], position, true))
        assertEquals(RunMessagePresentation(), user.presentActions(local[user.id], null, true))
    }

    @Test fun historyOnlyKeepsUserCopyWithoutLocalMutationsOrBranchInference() {
        val history = MessagePermissions.HistoryOnly
        val answer = tail.presentActions(local[tail.id], history, false)
        val question = user.presentActions(local[user.id], history, false)
        assertFalse(answer.showBranchSelector)
        assertFalse(answer.showActions)
        assertTrue(question.showActions)
        assertEquals(user.text, question.copyText)
        assertFalse(history.edit || history.delete || history.regenerate || history.fork)
    }
}
