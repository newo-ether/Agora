package com.newoether.agora

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MainPreviewSessionTest {
    @Test
    fun staleWindowCannotCloseOrNavigateReplacementEvenWithIdenticalUrls() {
        val session = MainPreviewSession()
        val urls = listOf("first", "second")
        session.open(urls, 0, false)
        val previous = requireNotNull(session.target)
        session.open(urls, 0, true)
        val current = requireNotNull(session.target)
        session.navigate(previous, 1)
        session.close(previous) { error("Old window cleared new content") }
        assertEquals(current, session.target)
        assertTrue(session.pdfPreviewFromDialog)
        session.navigate(current, 1)
        assertEquals(current.copy(index = 1), session.target)
        var cleared = 0
        session.close(current) { cleared++ }
        session.close(current) { cleared++ }
        assertEquals(1, cleared)
        assertNull(session.target)
        assertFalse(session.pdfPreviewFromDialog)
    }

    @Test
    fun openingAndClosingWindowsPreservesComposerSelectionUntilExplicitReset() {
        val session = MainPreviewSession()
        session.pdfViewerSelection = setOf(1, 2)
        session.open(listOf("first"), 0, true)
        session.toggle(1)
        session.toggle(3)
        session.clear()
        assertEquals(setOf(2, 3), session.pdfViewerSelection)
        assertNull(session.target)
        assertFalse(session.pdfPreviewFromDialog)
    }
}
