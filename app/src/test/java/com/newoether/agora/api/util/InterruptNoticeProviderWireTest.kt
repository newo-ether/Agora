package com.newoether.agora.api.util

import com.newoether.agora.api.LlmProvider
import com.newoether.agora.api.ProviderConfig
import com.newoether.agora.api.anthropic.AnthropicProvider
import com.newoether.agora.api.captureProviderRequest
import com.newoether.agora.api.gemini.GeminiProvider
import com.newoether.agora.api.openai.CustomOpenAiProvider
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.viewmodel.InterruptedToolRounds
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wire-level proof that the user-side interrupt notice survives every provider's local request
 * validator: the annotation appears exactly once per projected history, always on a user turn,
 * and an interrupted tool round keeps its synthesized result pair ahead of the notice.
 */
class InterruptNoticeProviderWireTest {
    @Test
    fun toolRoundInterruptionWithPartialAnswerPassesEveryProviderWireValidator() {
        val history = listOf(
            user("u0", "read a.txt"),
            toolRow("call-a"),
            resultRow("call-a", InterruptedToolRounds.STOPPED_RESULT),
            stoppedAssistant("stopped-model", "partial answer"),
            user("u1", "continue"),
        )
        val projected = projectGenerationStatusesForApi(history) { it }

        // The interrupted tool round keeps its synthesized result pair; the notice trails the
        // partial answer and precedes the next user turn.
        assertEquals(
            listOf(
                "u0", "tool_call-a", "result_call-a", "stopped-model",
                "api_interrupt_notice_stopped-model", "u1",
            ),
            projected.map { it.id },
        )
        assertEquals("partial answer", projected[3].text)

        for (target in wireTargets()) {
            val body = captureProviderRequest(
                provider = target.provider,
                messages = prepareMessages(projected, contextTokenBudget = 32_768),
                config = target.config,
            )
            assertEquals("${target.label}: annotation count", 1, countAnnotations(body))
            assertAnnotationRidesOnUserTurns(target, body)
        }
    }

    @Test
    fun trailingNoticeWithoutAnyPartialAnswerPassesEveryProviderWireValidator() {
        val history = listOf(
            user("u0", "hello"),
            stoppedAssistant("stopped-model", ""),
        )
        val projected = projectGenerationStatusesForApi(history) { it }

        // A terminal row without visible text never leaves a blank assistant turn behind.
        assertEquals(listOf("u0", "api_interrupt_notice_stopped-model"), projected.map { it.id })

        for (target in wireTargets()) {
            val body = captureProviderRequest(
                provider = target.provider,
                messages = prepareMessages(projected, contextTokenBudget = 32_768),
                config = target.config,
            )
            assertEquals("${target.label}: annotation count", 1, countAnnotations(body))
            assertAnnotationRidesOnUserTurns(target, body)
        }
    }

    private data class WireTarget(
        val label: String,
        val provider: LlmProvider,
        val config: ProviderConfig,
        val turnsKey: String,
    )

    private fun wireTargets(): List<WireTarget> = listOf(
        WireTarget(
            label = "openai-chat",
            provider = CustomOpenAiProvider("provider", "https://example.test/v1"),
            config = ProviderConfig(apiKey = "key", modelId = "gpt-test", thinkingEnabled = false),
            turnsKey = "messages",
        ),
        WireTarget(
            label = "openai-responses",
            provider = CustomOpenAiProvider("provider", "https://example.test/v1"),
            config = ProviderConfig(
                apiKey = "key",
                modelId = "gpt-test",
                thinkingEnabled = false,
                responsesApiEnabled = true,
            ),
            turnsKey = "input",
        ),
        WireTarget(
            label = "anthropic",
            provider = AnthropicProvider(),
            config = ProviderConfig(
                apiKey = "key",
                modelId = "claude-sonnet-5",
                thinkingEnabled = false,
            ),
            turnsKey = "messages",
        ),
        WireTarget(
            label = "gemini",
            provider = GeminiProvider(),
            config = ProviderConfig(
                apiKey = "key",
                modelId = "gemini-2.5-pro",
                thinkingEnabled = false,
            ),
            turnsKey = "contents",
        ),
    )

    private fun countAnnotations(body: JsonObject): Int =
        Regex(Regex.escape("<generation_interrupted")).findAll(body.toString()).count()

    private fun assertAnnotationRidesOnUserTurns(target: WireTarget, body: JsonObject) {
        val turns = body.getValue(target.turnsKey).jsonArray
        val tagged = turns.filter { it.toString().contains("<generation_interrupted") }
        assertTrue("${target.label}: expected a tagged turn", tagged.isNotEmpty())
        tagged.forEach { turn ->
            assertEquals(
                "${target.label}: annotation must ride on a user turn",
                "user",
                turn.jsonObject["role"]?.jsonPrimitive?.content,
            )
        }
    }

    private fun user(id: String, text: String) = ChatMessage(
        id = id,
        text = text,
        participant = Participant.USER,
        status = MessageStatus.SUCCESS,
    )

    private fun toolRow(callId: String) = ChatMessage(
        id = "tool_$callId",
        text = "",
        participant = Participant.MODEL,
        status = MessageStatus.SUCCESS,
        segments = listOf(
            MessageSegment(
                type = "tool",
                toolName = "shell",
                toolArgs = """{"command":"echo ok"}""",
                toolCallId = callId,
            ),
        ),
    )

    private fun resultRow(callId: String, result: String) = ChatMessage(
        id = "result_$callId",
        text = result,
        participant = Participant.USER,
        status = MessageStatus.SUCCESS,
        segments = listOf(
            MessageSegment(
                type = "tool",
                toolName = "shell",
                toolArgs = "{}",
                toolResult = result,
                toolCallId = callId,
            ),
        ),
    )

    private fun stoppedAssistant(id: String, text: String) = ChatMessage(
        id = id,
        text = text,
        status = MessageStatus.STOPPED,
        participant = Participant.MODEL,
    )
}