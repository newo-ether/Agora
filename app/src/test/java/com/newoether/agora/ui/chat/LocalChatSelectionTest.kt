package com.newoether.agora.ui.chat

import com.newoether.agora.model.ChatConversation
import com.newoether.agora.viewmodel.ConversationContextProjection
import com.newoether.agora.viewmodel.NEW_CHAT_WORKSPACE_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalChatSelectionTest {
    private val selected = LocalChatSelection(
        id = "chat", current = ChatConversation("chat", "Test", selectedBranchesJson = "branch"),
        loaded = "chat", isNew = false, newEntry = 42L, switching = false, transitioningToNew = false,
    )

    @Test fun newWorkspaceWinsWhileTheOldSelectionIsStillLeaving() {
        assertEquals("chat", selected.draftOwner)
        assertEquals(NEW_CHAT_WORKSPACE_ID, selected.copy(isNew = true).draftOwner)
        assertEquals(NEW_CHAT_WORKSPACE_ID, selected.copy(id = null).draftOwner)
        assertEquals("chat", selected.copy(loaded = "old", switching = true).draftOwner)
    }

    @Test fun rolloutRequiresAFinishedProjectionOfTheSelectedBranch() {
        val result = ConversationContextProjection("chat", "branch", completed = true)
        assertTrue(selected.accepts(result))
        assertFalse(selected.accepts(result.copy(conversationId = "old")))
        assertFalse(selected.accepts(result.copy(selectedBranchesJson = "other")))
        assertFalse(selected.accepts(result.copy(loading = true)))
        assertFalse(selected.accepts(result.copy(completed = false)))
        assertFalse(selected.accepts(result.copy(failed = true)))
    }
}
