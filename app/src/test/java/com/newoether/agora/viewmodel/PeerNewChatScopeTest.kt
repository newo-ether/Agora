package com.newoether.agora.viewmodel

import com.newoether.agora.data.local.NewChatPersistEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PeerNewChatScopeTest {
    private val desktop = DraftAudience("a", "Desktop A")
    private val local = DraftAudience(null)

    @Test
    fun draftsFreezeAudienceAndNeverSwitchToAReplacementPeer() {
        val choice = DraftSyncChoice()
        assertNull(choice.display(local, null, ""))
        assertTrue(choice.display(desktop, "a", desktop.device)!!.enabled)
        choice.freeze(desktop)
        choice.freeze(local)
        val paused = choice.display(local, null, desktop.device)!!
        assertTrue(paused.review)
        assertFalse(paused.available)
        val replaced = choice.display(DraftAudience("b", "Desktop B"), "b", "Desktop B")!!
        assertTrue(replaced.review)
        assertEquals("Desktop A", replaced.device)
        assertFalse(choice.display(local, "a", desktop.device)!!.review)
    }

    @Test
    fun persistedScopeOnlyRestoresForTheSameDraftAndRequiresReviewAfterPause() {
        val draft = NewChatPersistEntity(draftText = "first", draftAttachments = "[]")
        val digest = checkNotNull(draft.draftFingerprint())
        val marker = "$digest:4:original"
        assertEquals(local, restoredAudience(digest, null))
        assertEquals(local, restoredAudience(checkNotNull(draft.copy(draftText = "second").draftFingerprint()), marker))
        assertEquals(local, restoredAudience(checkNotNull(draft.copy(draftAttachments = null).draftFingerprint()), marker))
        assertNull(NewChatPersistEntity().draftFingerprint())
        val choice = DraftSyncChoice()
        choice.freeze(restoredAudience(digest, marker))
        assertFalse(choice.display(local, "original", "Desktop", 4)!!.review)
        assertTrue(choice.display(local, "replaced", "Other", 4)!!.review)
        assertTrue(choice.display(local, "original", "Desktop", 5)!!.review)
    }

    @Test
    fun localOverrideSurvivesDefaultChangesUntilAccepted() {
        val choice = DraftSyncChoice()
        choice.override(local)
        assertFalse(choice.display(desktop, "a", desktop.device)!!.enabled)
        choice.override(null)
        assertTrue(choice.display(desktop, "a", desktop.device)!!.enabled)
        choice.freeze(local)
        assertFalse(choice.display(desktop, "a", desktop.device)!!.enabled)
    }
}
