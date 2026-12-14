package com.newoether.agora.ui.chat

import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.MessageStatus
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

    @Test fun terminalLabelsAndLegacyErrorsNeverBecomeProviderBubbles() {
        val stopped = ChatMessage(
            text = "", modelName = "custom-provider-123", participant = Participant.MODEL,
            status = MessageStatus.STOPPED,
        )
        val error = stopped.copy(status = MessageStatus.ERROR)
        assertNull(stopped.navigationPreview(""))
        assertNull(stopped.copy(segments = listOf(MessageSegment("thought", "thinking"))).navigationPreview(""))
        assertNull(error.navigationPreview(""))
        assertNull(error.copy(text = "Request failed").navigationPreview(""))
        assertNull(error.copy(segments = listOf(MessageSegment("error", "Request failed"))).navigationPreview(""))
        assertNull(error.copy(participant = Participant.ERROR, text = "Offline").navigationPreview(""))
    }

    @Test fun terminalHydrationKeepsOnlyRealAnswersAndDoesNotFilterUserText() {
        val stub = ChatMessage(text = "", participant = Participant.MODEL, status = MessageStatus.STOPPED)
        assertNull(stub.navigationPreview(""))
        assertEquals("Part one", stub.copy(text = "Part\none").navigationPreview(""))
        val failure = MessageSegment("error", "Connection lost")
        val error = stub.copy(status = MessageStatus.ERROR, segments = listOf(failure))
        assertEquals("Partial", error.copy(text = "Partial").navigationPreview(""))
        assertEquals("From segment", error.copy(
            segments = listOf(MessageSegment("answer", "From segment"), failure),
        ).navigationPreview(""))
        assertEquals("Generation stopped", stub.copy(
            participant = Participant.USER, text = "Generation stopped",
        ).navigationPreview(""))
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
