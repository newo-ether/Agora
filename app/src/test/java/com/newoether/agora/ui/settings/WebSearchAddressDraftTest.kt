package com.newoether.agora.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSearchAddressDraftTest {
    private val writes = mutableListOf<Pair<String, String>>()
    private val draft = WebSearchAddressDraft("initial")
    private fun save() = draft.save { before, after -> writes += before to after }
    private fun type(value: String) = draft.input.edit { replace(0, length, value) }

    @Test fun openingAndAnExternalClearDoNotCauseAWrite() {
        save()
        draft.accept("")
        assertEquals("", draft.input.text.toString())
        save()
        assertTrue(writes.isEmpty())
    }

    @Test fun anEarlierReceiptKeepsTheCurrentCursorAndAnUnsentEdit() {
        type("one")
        save()
        type("two")
        val selection = draft.input.selection
        draft.accept("one")
        assertEquals("two", draft.input.text.toString())
        assertEquals(selection, draft.input.selection)
        save()
        assertEquals(listOf("initial" to "one", "one" to "two"), writes)
    }

    @Test fun disposalFlushesOnceAndCoalescedReceiptsDoNotReplayAnEarlierAddress() {
        type("first")
        save()
        type("last")
        save()
        save()
        draft.accept("last")
        draft.accept("first")
        assertEquals("first", draft.input.text.toString())
        save()
        assertEquals(listOf("initial" to "first", "first" to "last"), writes)
    }

    @Test fun aReplacementAddressWinsDuringTheDebounceWindow() {
        type("pending")
        draft.accept("restored")
        save()
        assertTrue(writes.isEmpty())
        assertEquals("restored", draft.input.text.toString())
    }
}
