package com.newoether.agora.remote

import com.newoether.agora.ui.chat.message.isImageGenerationSegment
import org.junit.Assert.*
import org.junit.Test

class RemotePresentationParityTest {
    private val reply = """<send_user_message_question_reply>[{"questionItemId":"[\"request_user_input_async\",\"call_a\",0]","question":"Release?","answer":"2.3.6"}]</send_user_message_question_reply>"""
    private val message = RemoteMessage("m", "turn", null, "user", reply, null)

    @Test fun joinedQuestionReplyUsesChatSourceAndReadableText() {
        val result = projectRemoteMessages(listOf(
            message.copy(text = reply.take(50), textContinues = true),
            message.copy(id = "part", nativeId = "m", text = reply.drop(50), textOffset = 50),
        )).single()
        assertEquals("Release?\n2.3.6", result.text)
        assertEquals("2.3.6", result.source!!.askUser.single().answer)
        val skip = projectRemoteMessages(listOf(message.copy(text = reply.replace("2.3.6", "")))).single()
        assertNull(skip.source!!.askUser.single().answer)
    }

    @Test fun codexAnswerMarkupIsOnlyRecognizedOnCodex() {
        for (source in RemoteSource.entries) {
            val row = projectRemoteMessages(listOf(message), adapterId = source.id).single()
            assertEquals(source.id, source.family == "codex", !row.source?.askUser.isNullOrEmpty())
        }
        val legacy = projectRemoteMessages(listOf(message), adapterId = RemoteAdapter.LEGACY_DESKTOP).single()
        assertEquals("2.3.6", legacy.source!!.askUser.single().answer)
        val unknown = projectRemoteMessages(listOf(message), adapterId = "codex-other").single()
        assertNull(unknown.source)
        assertEquals(reply, unknown.text)
    }

    @Test fun malformedOrQuotedPayloadStaysVerbatim() {
        for (raw in listOf(reply.replace("call_a", ""), reply.replace("[{", "{"), "example: $reply")) {
            val result = projectRemoteMessages(listOf(message.copy(text = raw))).single()
            assertNull(result.source)
            assertEquals(raw, result.text)
        }
        assertNull(projectRemoteMessages(listOf(message.copy(role = "assistant"))).single().source)
    }

    @Test fun onlyNativeGenerationUsesGeneratedImageCard() {
        val record = message.copy(role = "assistant", text = "",
            activity = RemoteActivity("tool", "imageGeneration", state = "succeeded"))
        val segment = projectRemoteMessages(listOf(record)).single().segments!!.single()
        assertTrue(segment.isImageGenerationSegment())
        assertFalse(segment.copy(toolName = "imageView").isImageGenerationSegment())
        assertFalse(segment.copy(toolName = "image_generate").isImageGenerationSegment())
    }
}
