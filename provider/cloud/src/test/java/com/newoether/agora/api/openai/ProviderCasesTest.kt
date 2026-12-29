package com.newoether.agora.api.openai

import com.newoether.agora.api.OAuthTokenSource
import com.newoether.agora.api.StreamEvent
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.Participant
import com.newoether.agora.model.ToolCallData
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderCasesTest : OpenAiSseTestFixture() {
    private val vectors = Json.parseToJsonElement(
        requireNotNull(javaClass.getResourceAsStream("/provider-cases-v1.json"))
            .bufferedReader().use { it.readText() },
    ).jsonObject
    private val session = vectors.text("session")
    private val prompt = vectors.text("prompt")
    private val tokenSource = object : OAuthTokenSource {
        override val signedIn = true
        override suspend fun accessToken() = "synthetic"
        override suspend fun onUnauthorized() = false
    }

    @Test
    fun everySharedCaseCompilesStreamsAndSettlesOnce() {
        assertEquals(1, vectors.getValue("version").jsonPrimitive.int)
        val cases = vectors.getValue("cases").jsonArray.map { it.jsonObject }
        assertEquals(
            listOf(
                "account.instructions", "account.prefix", "chat.off", "chat.older", "chat.route", "chat.tail",
                "relay.off", "relay.route", "relay.tool", "responses.dual", "responses.legacy", "responses.zero",
            ),
            cases.map { it.text("id") }.sorted(),
        )
        val streams = vectors.getValue("streams").jsonObject
        assertEquals(streams.keys, cases.map { it.text("stream") }.toSet())
        for (case in cases) verify(case, streams.getValue(case.text("stream")).jsonObject)
    }

    private fun verify(case: JsonObject, stream: JsonObject) {
        val id = case.text("id")
        val model = case.text("model")
        val protocol = case.text("protocol")
        val account = case.text("provider") == "account"
        val tool = case.getValue("tool").jsonPrimitive.boolean
        val key = session.takeIf { case.getValue("cache").jsonPrimitive.boolean }
        val path = when (protocol) {
            "responses" -> "responses"
            "chat" -> "chat/completions"
            else -> error(protocol)
        }
        withServer(
            terminalGraceMillis = 1000L,
            responsesApiEnabled = protocol == "responses",
            providerFactory = { baseUrl ->
                when (case.text("provider")) {
                    "account" -> ChatGptProvider(tokenSource)
                    "relay" -> CustomOpenAiProvider("Relay", baseUrl)
                    "openai" -> OpenAiProvider()
                    else -> error(id)
                }
            },
            response = { socket, _ ->
                for (frame in stream.getValue("frames").jsonArray) {
                    socket.writeSse(if (frame is JsonPrimitive) frame.content else frame.toString())
                }
            },
        ) { provider, config, server ->
            val request = config.copy(
                modelId = model, systemPrompt = prompt, promptCacheKey = key, sessionId = session,
            )
            val events = collect(provider, request, messages = if (tool) toolHistory() else messages())
            assertFalse(id, events.any { it is StreamEvent.Error || it is StreamEvent.Retrying })
            val captured = server.requests.single()
            assertEquals(id, "POST /v1/$path HTTP/1.1", captured.requestLine)
            assertEquals(id, session.takeIf { account }, captured.sessionId)
            val body = Json.parseToJsonElement(captured.body).jsonObject
            assertEquals(id, model, body.text("model"))
            assertEquals(id, key, body["prompt_cache_key"]?.jsonPrimitive?.content)
            val items = body.getValue(if (protocol == "responses") "input" else "messages")
                .jsonArray.map { it.jsonObject }
            val role = case.text("role")
            val instructions = role == "instructions"
            assertEquals(id, prompt.takeIf { instructions }, body["instructions"]?.jsonPrimitive?.content)
            assertEquals(id, if (instructions) "user" else role, items.first().text("role"))
            assertEquals(id, if (instructions) listOf("hello") else listOf(prompt, "hello"),
                items.mapNotNull { it["content"] }.map { content ->
                    if (content is JsonArray) content.single().jsonObject.text("text") else content.jsonPrimitive.content
                })
            if (tool) {
                val pair = items.takeLast(2)
                assertEquals(id, listOf("function_call", "function_call_output"), pair.map { it.text("type") })
                assertTrue(id, pair.all { it.text("call_id") == "call_1" })
                assertEquals(id, "done", pair.last().text("output"))
            }
            val expected = stream.getValue("expected").jsonObject
            assertEquals(id, expected.text("text"), events.filterIsInstance<StreamEvent.TextChunk>().single().text)
            val usage = events.filterIsInstance<StreamEvent.UsageUpdate>().single().usage
            assertEquals(id, expected.count("input"), usage.inputTokenCount)
            assertEquals(id, expected.count("cached"), usage.cachedInputTokenCount)
            assertEquals(id, expected.count("written"), usage.cacheWriteInputTokenCount)
            assertEquals(id, expected.count("uncached"), usage.uncachedInputTokenCount)
            assertEquals(id, expected.count("output"), usage.outputTokenCount)
            assertEquals(id, expected.count("total"), usage.totalTokenCount)
        }
    }

    private fun toolHistory(): List<ChatMessage> {
        val call = ToolCallData("read", "{}", "", toolCallId = "call_1")
        return messages() + listOf(
            ChatMessage("tool_call", text = "", participant = Participant.MODEL, toolCall = call),
            ChatMessage("result_call", text = "done", participant = Participant.USER, toolCall = call.copy(result = "done")),
        )
    }

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content
    private fun JsonObject.count(name: String) = getValue(name).jsonPrimitive.int
}
