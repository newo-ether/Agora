package com.newoether.agora.viewmodel

import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.speech.StreamingTtsChunker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceChatSpeechQueueTest {

    private fun answer(
        id: String,
        text: String,
        status: MessageStatus = MessageStatus.SUCCESS,
    ) = ChatMessage(id = id, text = text, participant = Participant.MODEL, status = status)

    private fun userRow(id: String, text: String) =
        ChatMessage(id = id, text = text, participant = Participant.USER, status = MessageStatus.SUCCESS)

    private fun queue() = VoiceChatSpeechQueue(StreamingTtsChunker())

    private fun VoiceChatSpeechQueue.Update.spoken() = chunks.joinToString(" ")

    @Test
    fun insertedUserAndToolRowsNeitherSpeakNorResetTheChunker() {
        val speech = queue()
        speech.beginTurn(lastAssistantId = null)
        val reply = answer("m1", "第一条回复在这里。", MessageStatus.THINKING)
        assertTrue(speech.onUpdate(listOf(reply), loading = true).spoken().isNotEmpty())

        val withInsertions = listOf(
            reply,
            userRow("task-prompt", "定时任务提示"),
            ChatMessage(id = "tool_round1", text = "", participant = Participant.MODEL),
            ChatMessage(id = "result_round1", text = "工具输出内容", participant = Participant.USER),
        )
        val inert = speech.onUpdate(withInsertions, loading = true)
        assertEquals(emptyList<String>(), inert.chunks)
        assertFalse(inert.finishInput)

        val grown = withInsertions.map {
            if (it.id == "m1") it.copy(text = "第一条回复在这里。第二条接上来了。") else it
        }
        val next = speech.onUpdate(grown, loading = true)
        assertEquals("第二条接上来了。", next.spoken())
    }

    @Test
    fun readsTheNextAnswerOfTheSameTurnWithoutUserInput() {
        val speech = queue()
        speech.beginTurn(lastAssistantId = null)
        val first = answer("m1", "第一条回复在这里。")
        val firstPass = speech.onUpdate(listOf(first), loading = true)
        assertTrue(firstPass.spoken().isNotEmpty())
        assertFalse(firstPass.finishInput)

        val second = answer("m2", "第二条回复在这里。")
        val secondPass = speech.onUpdate(listOf(first, userRow("subagent", "子代理完成"), second), loading = true)
        assertEquals("第二条回复在这里。", secondPass.spoken())
        assertFalse(secondPass.finishInput)

        val ended = speech.onUpdate(listOf(first, userRow("subagent", "子代理完成"), second), loading = false)
        assertTrue(ended.finishInput)
    }

    @Test
    fun ignoresAnswersThatPredateTheTurn() {
        val speech = queue()
        val old = answer("m0", "上一轮的旧回答。", MessageStatus.SUCCESS)
        speech.beginTurn(lastAssistantId = "m0")
        val pass = speech.onUpdate(listOf(old), loading = false)
        assertEquals(emptyList<String>(), pass.chunks)
        assertFalse(pass.finishInput)
    }

    @Test
    fun finishesWhenGenerationEndsWithoutANewAnswer() {
        val speech = queue()
        speech.beginTurn(lastAssistantId = null)
        assertTrue(speech.onUpdate(emptyList(), loading = true).chunks.isEmpty())
        val ended = speech.onUpdate(emptyList(), loading = false)
        assertTrue(ended.finishInput)
    }

    @Test
    fun anErrorAnswerEndsReading() {
        val speech = queue()
        speech.beginTurn(lastAssistantId = null)
        val failed = answer("m1", "只说了半句。", MessageStatus.ERROR)
        assertTrue(speech.onUpdate(listOf(failed), loading = true).finishInput)
        assertFalse(speech.isReading)
    }

    @Test
    fun readsEverySettledAnswerRowInOnePass() {
        val speech = queue()
        speech.beginTurn(lastAssistantId = null)
        val rows = (1..12).map { answer("m$it", "第${it}条。") }
        val pass = speech.onUpdate(rows, loading = false)
        assertEquals(12, pass.spoken().split("条。").size - 1)
        assertTrue(pass.finishInput)
        assertTrue(pass.cleanlyFinished)
    }

    @Test
    fun bargeInStopsReadingButNotBeforeTheCutExcerptIsTaken() {
        val speech = queue()
        speech.beginTurn(lastAssistantId = null)
        speech.onUpdate(listOf(answer("m1", "第一句值得记住。")), loading = true)
        speech.stopReading()
        val late = speech.onUpdate(listOf(answer("m1", "第一句值得记住。后面还有。")), loading = false)
        assertEquals(emptyList<String>(), late.chunks)
    }
}
