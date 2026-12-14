package com.newoether.agora.ui.chat

import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.Participant
import com.newoether.agora.ui.chat.message.readingBlocks
import org.junit.Assert.*
import org.junit.Test

class MessageNavigationTest {
    @Test fun highlightStartsAtRequestAndSurvivesArrivalUntilCleared() {
        val nav = MessageNavigation()
        nav.destination = "next"
        assertEquals("next", nav.flash)
        nav.settledFlash = "next"
        nav.destination = null
        assertEquals("next", nav.flash)
        nav.reset()
        assertNull(nav.flash)
    }

    @Test fun arrowsSkipAssistantRowsAndStopAtBounds() {
        val messages = listOf(Participant.USER, Participant.MODEL, Participant.MODEL, Participant.USER)
            .mapIndexed { i, role -> ChatMessage(id = i.toString(), text = "same", participant = role) }
        assertNull(messages.adjacentUser(0, -1))
        assertEquals("3", messages.adjacentUser(0, 1)?.id)
        assertEquals("0", messages.adjacentUser(2, -1)?.id)
        assertEquals("0", messages.adjacentUser(3, -1)?.id)
        assertNull(messages.adjacentUser(3, 1))
        assertNull(messages.adjacentUser(-1, 1))
    }

    @Test fun readerPreservesOffsetsAndDoesNotSplitEmojiOrCrLf() {
        val text = "a".repeat(479) + "😀" + "\r\n".repeat(4000) + "字".repeat(70000)
        val parts = readingBlocks(text)
        assertEquals(text, parts.joinToString("") { text.substring(it) })
        assertTrue(parts.none { text[it.first].isLowSurrogate() || text[it.last] == '\r' })
        assertTrue(parts.all { it.last - it.first < 482 })
        assertTrue(readingBlocks("a".repeat(1500), 471..514).any { 471 in it && 514 in it })
    }
}
