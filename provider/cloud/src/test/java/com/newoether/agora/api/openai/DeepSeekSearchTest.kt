package com.newoether.agora.api.openai

import com.newoether.agora.api.OAuthTokenSource
import com.newoether.agora.api.StreamEvent
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.Participant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepSeekSearchTest : OpenAiSseTestFixture() {
    private val account = DeepSeekAccountProvider(object : OAuthTokenSource {
        override val signedIn = true
        override suspend fun accessToken() = "fixture"
        override suspend fun onUnauthorized() = false
    })
    private val providers = listOf(DeepSeekProvider(), account)
    private val action = """{"index":0,"id":"s1","type":"deepseek_web_search","kind":"search","action":{"type":"search","queries":["test"]}}"""
    private val result = """{"index":0,"id":"s1","status":"completed","sources":[{"url":"https://example.com/","title":"Title"}]}"""
    private val complete = action.dropLast(1) + "," + result.substringAfter(""""s1",""")
    private val steps = """[{"index":0,"reasoning_content":"step","calls":[$complete]}]"""
    private val annotations = """[{"type":"url_citation","url_citation":{"start_index":1,"end_index":3,"title":"Title","url":"https://example.com/"}}]"""

    private fun request(
        provider: BaseOpenAiProvider,
        thinking: Boolean,
        local: Boolean = true,
        enabled: Boolean = true,
        model: String = "deepseek-flash",
        history: List<ChatMessage> = messages(),
        events: (List<StreamEvent>) -> Unit = {},
    ): JsonObject {
        lateinit var body: JsonObject
        withServer(
            terminalGraceMillis = 200L,
            providerFactory = { provider },
            response = { socket, _ ->
                socket.writeSse("""{"choices":[{"index":0,"delta":{"reasoning_content":"step"}}]}""")
                socket.writeSse("""{"choices":[{"index":0,"server_tool_event":{"type":"step_reasoning_done","step":0}}]}""")
                socket.writeSse("""{"choices":[{"index":0,"server_tool_event":{"type":"call_started","call":$action}}]}""")
                socket.writeSse("""{"choices":[{"index":0,"server_tool_event":{"type":"call_completed","call":$result}}]}""")
                socket.writeSse("""{"choices":[{"index":0,"delta":{"reasoning_content":"tail","content":"😀OK"}}]}""")
                socket.writeSse("""{"choices":[{"index":0,"delta":{"server_tool_calls":$steps,"annotations":$annotations},"finish_reason":"stop"}]}""")
            },
        ) { client, config, server ->
            val base = if (local) config.withTools() else config
            val output = collect(client, base.copy(
                apiKey = "key", modelId = model, thinkingEnabled = thinking, openAiWebSearchEnabled = enabled,
            ), messages = history)
            assertTrue(output.toString(), output.none { it is StreamEvent.Error })
            events(output)
            body = Json.parseToJsonElement(server.requests.single().body).jsonObject
        }
        return body
    }

    private fun JsonObject.tools() = getValue("tools").jsonArray.map { it.jsonObject.getValue("type").jsonPrimitive.content }

    @Test
    fun mixedToolsRequireThinkingAndFlashForBothTransports() {
        for (provider in providers) {
            val off = request(provider, thinking = false)
            assertEquals(listOf("function"), off.tools())
            assertEquals("disabled", off.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
            assertEquals(listOf("deepseek_web_search"), request(provider, thinking = false, local = false).tools())
            assertEquals(listOf("function"), request(provider, thinking = true, model = "deepseek-chat").tools())
            assertEquals(listOf("function"), request(provider, thinking = true, enabled = false) { events ->
                assertTrue(events.none { it is StreamEvent.HostedToolCallUpdate })
            }.tools())
        }
    }

    @Test
    fun finalSnapshotAloneRestoresFailuresAndKeepsOpaqueStateOffTheCard() {
        val error = """{"index":1,"id":"s2","type":"deepseek_web_search","action":{"type":"open_page","url":"https://example.com/"},"status":"failed","error":{"code":"unavailable"}}"""
        val finalSteps = """[{"index":0,"reasoning_content":"private-step","calls":[$complete,$error]}]"""
        withServer(terminalGraceMillis = 200L, providerFactory = { account }, response = { socket, _ ->
            socket.writeSse("""{"choices":[{"index":0,"delta":{"content":"done","server_tool_calls":$finalSteps},"finish_reason":"stop"}]}""")
        }) { provider, config, _ ->
            val events = collect(provider, config.copy(
                modelId = "deepseek-flash", thinkingEnabled = true, openAiWebSearchEnabled = true,
            ))
            val cards = events.filterIsInstance<StreamEvent.HostedToolCallUpdate>()
            assertEquals(listOf(false, true), cards.map { it.isError })
            assertTrue(cards.last().result.orEmpty().contains("unavailable"))
            assertTrue(cards.none { it.result.orEmpty().contains("private-step") })
            assertEquals(1, cards.sumOf { it.responseOutputItems.size })
        }
    }

    @Test
    fun mixedSearchPublishesHostedCardsAndScopedReplayWithUnicodeCitations() {
        for (provider in providers) {
            var saved = emptyList<JsonObject>()
            val body = request(provider, thinking = true) { events ->
                val updates = events.filterIsInstance<StreamEvent.HostedToolCallUpdate>()
                assertEquals(listOf("deepseek:s1"), updates.map { it.streamKey }.distinct())
                assertEquals(null, updates.first().result)
                assertTrue(updates.last().result.orEmpty().contains("https://example.com/"))
                assertTrue(updates.last().arguments.contains("test"))
                assertFalse(updates.last().result.orEmpty().contains("reasoning_content"))
                assertTrue(events.none { it is StreamEvent.ToolCallRequest || it is StreamEvent.ToolCallsRequest })
                val citation = events.filterIsInstance<StreamEvent.CitationUpdate>().single().citation
                assertEquals("OK", citation.anchors.single().citedText)
                saved = updates.last().responseOutputItems
            }
            assertEquals(listOf("function", "deepseek_web_search"), body.tools())
            val history = messages() + listOf(ChatMessage(
                participant = Participant.MODEL, modelName = "deepseek-flash", text = "answer",
                segments = listOf(MessageSegment(
                    type = "tool", toolName = "deepseek_search", responseOutputItems = saved,
                    responseOutputItemProvider = provider.name,
                ), MessageSegment(type = "answer", content = "answer")),
            )) + messages()
            val replay = request(provider, true, history = history).getValue("messages").jsonArray
                .map { it.jsonObject }.single { it.getValue("role").jsonPrimitive.content == "assistant" }
            assertEquals(replay.toString(), Json.parseToJsonElement(steps), replay["server_tool_calls"])
            assertEquals("tail", replay.getValue("reasoning_content").jsonPrimitive.content)
            val other = providers.first { it != provider }
            assertFalse(request(other, true, history = history).toString().contains("server_tool_calls"))
        }
    }
}
