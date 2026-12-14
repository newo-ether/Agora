package com.newoether.agora.api.util

import android.content.Context
import com.newoether.agora.R
import com.newoether.agora.model.AttachmentMeta
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.MessageSource
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.model.ToolCallData
import com.newoether.agora.model.TokenUsage
import com.newoether.agora.viewmodel.applyMessageTemplatesToMessages
import com.newoether.agora.viewmodel.normalizePersistedGenerationErrorText
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationStatusMessagesTest {
    @Test
    fun standaloneError_keepsThePartialAnswerOnAssistantAndMovesTheAnnotationToTheUserNotice() {
        val rawError = """{"balance":0.57,"error":{"message":"raw provider failure"}}"""
        val displayedError = "Raw provider failure"
        val context = mockk<Context>()
        val error = ChatMessage(
            id = "error",
            text = "partial answer",
            images = listOf("/private/image.png"),
            thoughts = "private reasoning",
            thoughtTitle = "Thinking",
            tokenCount = 42,
            tokenUsage = TokenUsage(totalTokenCount = 42, outputTokenCount = 42),
            status = MessageStatus.ERROR,
            participant = Participant.MODEL,
            thoughtTimeMs = 100,
            modelName = "model",
            toolCall = ToolCallData("tool", "{}", "result"),
            segments = listOf(
                MessageSegment(type = "answer", content = "partial answer"),
                MessageSegment(type = "error", content = rawError),
            ),
            attachmentMeta = AttachmentMeta(),
            retryText = "retry",
        )

        val projected = projectGenerationStatusesForApi(listOf(error)) { raw ->
            normalizePersistedGenerationErrorText(context, raw)
        }

        assertEquals(2, projected.size)
        val assistant = projected[0]
        assertEquals("error", assistant.id)
        assertEquals(Participant.MODEL, assistant.participant)
        assertEquals(MessageStatus.SUCCESS, assistant.status)
        assertEquals("partial answer", assistant.text)
        assertFalse(assistant.text.contains("<generation_interrupted"))
        assertTrue(assistant.images.isEmpty())
        assertEquals(null, assistant.thoughts)
        assertEquals(null, assistant.toolCall)
        assertEquals(null, assistant.segments)
        assertEquals(null, assistant.attachmentMeta)
        assertEquals(null, assistant.tokenUsage)

        val notice = projected[1]
        assertEquals("api_interrupt_notice_error", notice.id)
        assertEquals(Participant.USER, notice.participant)
        assertEquals(MessageStatus.SUCCESS, notice.status)
        assertEquals(
            "<generation_interrupted reason=\"error\">\n$displayedError\n</generation_interrupted>",
            notice.text,
        )
        assertFalse(notice.text.contains(rawError))
        assertEquals(1, Regex(Regex.escape(displayedError)).findAll(notice.text).count())
    }

    @Test
    fun multiSentenceVisibleError_travelsOnTheNoticeWhenNoPartialAnswerExists() {
        val visibleError =
            "Server_error [server_error]: An error occurred while processing your request. " +
                "You can retry your request, or contact the help center if the error persists. " +
                "Please include the request ID test-request-id in your message."
        val context = mockk<Context>()
        val error = ChatMessage(
            id = "error",
            text = "",
            status = MessageStatus.ERROR,
            participant = Participant.MODEL,
            segments = listOf(MessageSegment(type = "error", content = visibleError)),
        )

        val projected = projectGenerationStatusesForApi(listOf(error)) { raw ->
            normalizePersistedGenerationErrorText(context, raw)
        }

        assertEquals(1, projected.size)
        val notice = projected.single()
        assertEquals(Participant.USER, notice.participant)
        assertEquals(
            "<generation_interrupted reason=\"error\">\n$visibleError\n</generation_interrupted>",
            notice.text,
        )
        assertEquals(1, Regex(Regex.escape(visibleError)).findAll(notice.text).count())
    }

    @Test
    fun legacyNetworkWrapper_usesTheSameLocalizedGrayErrorText() {
        val context = mockk<Context>()
        val localized = "Connection closed."
        every { context.getString(R.string.generation_error_connection_closed) } returns localized
        val rawError = "Network error (0): connection closed"
        val error = ChatMessage(
            id = "error",
            text = "",
            status = MessageStatus.ERROR,
            participant = Participant.MODEL,
            segments = listOf(MessageSegment(type = "error", content = rawError)),
        )

        val projected = projectGenerationStatusesForApi(listOf(error)) { raw ->
            normalizePersistedGenerationErrorText(context, raw)
        }

        val notice = projected.single()
        assertTrue(notice.text.endsWith("$localized\n</generation_interrupted>"))
        assertFalse(notice.text.contains(rawError))
    }

    @Test
    fun malformedAndAlreadyFormattedErrors_preserveTheGrayFormatterResult() {
        val context = mockk<Context>()
        val details = listOf(
            "  {bad  " to "{bad",
            "INSUFFICIENT_BALANCE [billing_error]: Balance too low" to
                "INSUFFICIENT_BALANCE [billing_error]: Balance too low",
        )

        details.forEachIndexed { index, (raw, displayed) ->
            val projected = projectGenerationStatusesForApi(
                listOf(
                    ChatMessage(
                        id = "error-$index",
                        text = "",
                        status = MessageStatus.ERROR,
                        participant = Participant.MODEL,
                        segments = listOf(MessageSegment(type = "error", content = raw)),
                    ),
                ),
            ) { detail ->
                normalizePersistedGenerationErrorText(context, detail)
            }.single()

            assertTrue(projected.text.endsWith("$displayed\n</generation_interrupted>"))
        }
    }

    @Test
    fun stoppedStatus_keepsThePartialAnswerOnAssistantAndInsertsTheNoticeBeforeTheNextUser() {
        val stopped = ChatMessage(
            id = "stopped",
            text = "partial answer",
            status = MessageStatus.STOPPED,
            participant = Participant.MODEL,
        )
        val followUp = ChatMessage(
            id = "follow-up",
            text = "continue",
            participant = Participant.USER,
        )

        val projected = projectGenerationStatusesForApi(listOf(stopped, followUp)) { it }

        assertEquals(3, projected.size)
        assertEquals("stopped", projected[0].id)
        assertEquals(Participant.MODEL, projected[0].participant)
        assertEquals(MessageStatus.SUCCESS, projected[0].status)
        assertEquals("partial answer", projected[0].text)
        assertFalse(projected[0].text.contains("<generation_interrupted"))
        assertEquals("api_interrupt_notice_stopped", projected[1].id)
        assertEquals(Participant.USER, projected[1].participant)
        assertEquals("<generation_interrupted reason=\"stopped\" />", projected[1].text)
        assertSame(followUp, projected[2])
    }

    @Test
    fun emptyStoppedTurn_isDroppedAndOnlyTheNoticeRemains() {
        val stopped = ChatMessage(
            id = "stopped",
            text = "",
            status = MessageStatus.STOPPED,
            participant = Participant.MODEL,
        )

        val projected = projectGenerationStatusesForApi(listOf(stopped)) { it }

        assertEquals(1, projected.size)
        assertEquals("api_interrupt_notice_stopped", projected.single().id)
        assertEquals(Participant.USER, projected.single().participant)
        assertEquals("<generation_interrupted reason=\"stopped\" />", projected.single().text)
    }

    @Test
    fun legacyErrorParticipant_dropsTheRowAndCarriesTheStoredDetailOnTheNotice() {
        val projected = projectGenerationStatusesForApi(
            listOf(
                ChatMessage(
                    id = "legacy-error",
                    text = "legacy failure",
                    status = MessageStatus.SUCCESS,
                    participant = Participant.ERROR,
                ),
            ),
        ) { it }

        assertEquals(1, projected.size)
        assertEquals("api_interrupt_notice_legacy-error", projected.single().id)
        assertEquals(Participant.USER, projected.single().participant)
        assertEquals(
            "<generation_interrupted reason=\"error\">\nlegacy failure\n</generation_interrupted>",
            projected.single().text,
        )
    }

    @Test
    fun consecutiveTerminalRows_mergeIntoOneNoticeInTimeOrder() {
        val stoppedA = ChatMessage(
            id = "stopped-a",
            text = "first",
            status = MessageStatus.STOPPED,
            participant = Participant.MODEL,
        )
        val errorB = ChatMessage(
            id = "error-b",
            text = "",
            status = MessageStatus.ERROR,
            participant = Participant.MODEL,
            segments = listOf(MessageSegment(type = "error", content = "raw b")),
        )
        val followUp = ChatMessage(
            id = "follow-up",
            text = "continue",
            participant = Participant.USER,
        )

        val projected = projectGenerationStatusesForApi(
            listOf(stoppedA, errorB, followUp),
        ) { "display:$it" }

        assertEquals(3, projected.size)
        assertEquals("first", projected[0].text)
        val notice = projected[1]
        assertEquals("api_interrupt_notice_stopped-a", notice.id)
        assertEquals(stoppedA.timestamp, notice.timestamp)
        assertEquals(
            "<generation_interrupted reason=\"stopped\" />\n\n" +
                "<generation_interrupted reason=\"error\">\ndisplay:raw b\n</generation_interrupted>",
            notice.text,
        )
        assertSame(followUp, projected[2])
    }

    @Test
    fun terminalRowWithoutFollowingUser_appendsTheNoticeAtTheEnd() {
        val user = ChatMessage(id = "user", text = "question", participant = Participant.USER)
        val stopped = ChatMessage(
            id = "stopped",
            text = "partial",
            status = MessageStatus.STOPPED,
            participant = Participant.MODEL,
        )

        val projected = projectGenerationStatusesForApi(listOf(user, stopped)) { it }

        assertEquals(3, projected.size)
        assertSame(user, projected[0])
        assertEquals("partial", projected[1].text)
        assertEquals("api_interrupt_notice_stopped", projected[2].id)
        assertEquals("<generation_interrupted reason=\"stopped\" />", projected[2].text)
    }

    @Test
    fun automaticUserRowWithSource_stillReceivesTheNoticeBeforeIt() {
        val stopped = ChatMessage(
            id = "stopped",
            text = "partial",
            status = MessageStatus.STOPPED,
            participant = Participant.MODEL,
        )
        val taskPrompt = ChatMessage(
            id = "task-prompt",
            text = "task prompt",
            participant = Participant.USER,
            source = MessageSource.TASK,
        )

        val projected = projectGenerationStatusesForApi(listOf(stopped, taskPrompt)) { it }

        assertEquals(3, projected.size)
        assertEquals("api_interrupt_notice_stopped", projected[1].id)
        assertSame(taskPrompt, projected[2])
    }

    @Test
    fun noticeIsNeverTemplatedWhileOrdinaryUserTurnsAre() {
        val stopped = ChatMessage(
            id = "stopped",
            text = "partial",
            status = MessageStatus.STOPPED,
            participant = Participant.MODEL,
        )
        val followUp = ChatMessage(
            id = "follow-up",
            text = "continue",
            participant = Participant.USER,
        )
        val projected = projectGenerationStatusesForApi(listOf(stopped, followUp)) { it }

        val templated = applyMessageTemplatesToMessages(
            messages = projected,
            userPrepend = "<user>\n",
            userPostpend = "\n</user>",
        )

        assertEquals("partial", templated[0].text)
        assertEquals("<generation_interrupted reason=\"stopped\" />", templated[1].text)
        assertEquals("<user>\ncontinue\n</user>", templated[2].text)
    }

    @Test
    fun terminalProjection_isIdempotentAndFormatsOnce() {
        val rawError = """{"error":{"message":"once"}}"""
        val displayedError = "Once"
        var formatterCalls = 0
        val formatter: (String) -> String = {
            formatterCalls += 1
            displayedError
        }
        val error = ChatMessage(
            id = "error",
            text = "",
            status = MessageStatus.ERROR,
            participant = Participant.MODEL,
            segments = listOf(MessageSegment(type = "error", content = rawError)),
        )

        val once = projectGenerationStatusesForApi(listOf(error), formatter)
        val twice = projectGenerationStatusesForApi(once, formatter)

        assertSame(once, twice)
        assertEquals(1, formatterCalls)
        val notice = twice.single()
        assertEquals(1, Regex(Regex.escape(displayedError)).findAll(notice.text).count())
        assertFalse(notice.text.contains(rawError))
        assertEquals(
            1,
            Regex(Regex.escape("<generation_interrupted reason=\"error\">"))
                .findAll(notice.text)
                .count(),
        )
    }

    @Test
    fun toolProtocolStatus_isNeverRewritten() {
        val tool = ChatMessage(
            id = "tool_call",
            text = "",
            status = MessageStatus.ERROR,
            participant = Participant.MODEL,
        )

        val projected = projectGenerationStatusesForApi(listOf(tool)) { it }

        assertSame(tool, projected.single())
        assertFalse(projected.single().text.contains("<generation_interrupted"))
    }

    @Test
    fun successfulMessages_areReturnedUnchanged() {
        val success = ChatMessage(
            id = "success",
            text = "answer",
            status = MessageStatus.SUCCESS,
            participant = Participant.MODEL,
        )
        val messages = listOf(success)

        assertSame(messages, projectGenerationStatusesForApi(messages) { it })
    }
}