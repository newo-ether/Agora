package com.newoether.agora.api.openai

import com.newoether.agora.api.OpenAiResponseTool
import com.newoether.agora.api.OpenAiResponsesRequest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ChatGptProviderTest {
    private fun obj(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun deepSeekSearchPreservesClientTools() {
        val body = obj("""{"tools":[{"type":"function"}]}""").withDeepSeekSearch()
        assertEquals(obj("""{"tools":[{"type":"function"},{"type":"deepseek_web_search"}]}"""), body)
    }

    @Test
    fun accountUsesCodexFastWireNameAndPreservesDisabledOrExplicitTiers() {
        val req = OpenAiResponsesRequest(model = "gpt-6.3-astra", input = emptyList())
        for (tier in listOf(null, "auto", "default", "flex", "fast", "priority", "ultrafast")) {
            val adapted = chatGptResponsesRequest(req.copy(serviceTier = tier))
            val body = Json.encodeToString(OpenAiResponsesRequest.serializer(), adapted)
            val wire = obj(body)["service_tier"]
            if (tier == null) assertNull(wire)
            else assertEquals(JsonPrimitive(if (tier == "fast") "priority" else tier), wire)
        }
    }

    @Test
    fun requestBecomesStatelessAndDropsUnsupportedFields() {
        val request = OpenAiResponsesRequest(
            model = "gpt-5",
            promptCacheKey = "conversation",
            input = listOf(
                obj("""{"type":"message","role":"system","content":[{"type":"input_text","text":"Be brief."}]}"""),
                obj("""{"type":"message","role":"user","id":"msg_1","content":[{"type":"input_text","text":"hi"}]}"""),
                obj("""{"type":"reasoning","id":"rs_1","summary":[]}"""),
                obj("""{"type":"reasoning","id":"rs_2","encrypted_content":"abc","summary":[]}"""),
                obj("""{"type":"function_call","id":"fc_1","call_id":"c1","name":"search","arguments":"{}"}"""),
            ),
            tools = listOf(OpenAiResponseTool(name = "search"), OpenAiResponseTool(type = "web_search")),
            temperature = 0.5f,
            serviceTier = "priority",
        )
        val out = chatGptResponsesRequest(request)

        assertEquals("Be brief.", out.instructions)
        assertEquals(false, out.store)
        assertEquals(listOf("reasoning.encrypted_content"), out.include)
        assertEquals("conversation", out.promptCacheKey)
        assertNull(out.temperature)
        assertEquals("priority", out.serviceTier)
        assertEquals(listOf("message", "reasoning", "function_call"), out.input.map { (it["type"] as JsonPrimitive).content })
        out.input.forEach { assertFalse(it.containsKey("id")) }
        assertEquals(JsonPrimitive(CHATGPT_TOOL_NAMESPACE), out.input.last()["namespace"])

        val tools = out.tools!!
        assertEquals(listOf("namespace", "web_search"), tools.map { it.type })
        assertEquals(listOf("search"), tools.first().tools!!.map { it.name })
    }

    @Test
    fun reusableGuidanceKeepsContentOrderExactlyOnceOnModelsWithInstructionSuffix() {
        val system = obj(
            """{"type":"message","role":"system","content":[
                {"type":"input_text","text":"a"},
                {"type":"input_text","text":"b"}
            ]}""",
        )
        val user = obj("""{"type":"message","role":"user","content":[{"type":"input_text","text":"question"}]}""")
        val request = OpenAiResponsesRequest(model = "gpt-6.1-sol", input = listOf(system, user))
        for (model in listOf("gpt-6.1-sol", "gpt-6-2026-01-01")) {
            val legacy = chatGptResponsesRequest(request.copy(model = model))
            assertEquals("a\nb", legacy.instructions)
            assertEquals(listOf(user), legacy.input)
        }
        for (model in listOf("gpt-6.2-sol", "gpt-6.2-astra-2026-10-01", "gpt-6.3-astra")) {
            val out = chatGptResponsesRequest(request.copy(model = model))
            out.requireValidWireFormat("ChatGPT Account")
            assertNull(out.instructions)
            assertEquals(listOf(JsonObject(system + ("role" to JsonPrimitive("developer"))), user), out.input)
        }
    }

    @Test
    fun statelessContinuationKeepsBothHostedSearchIdsAlongsideLocalToolOutput() {
        val searches = listOf(
            obj("""{"type":"web_search_call","id":"ws_1","status":"completed","action":{"type":"search","query":"one"}}"""),
            obj("""{"type":"web_search_call","id":"ws_2","status":"completed","encrypted_content":"opaque","action":{"type":"open_page","url":"https://example.com"}}"""),
        )
        val req = OpenAiResponsesRequest(
            model = "gpt-6.3-astra",
            input = listOf(
                obj("""{"type":"message","role":"user","content":[{"type":"input_text","text":"inspect"}]}"""),
                obj("""{"type":"reasoning","id":"rs_old","summary":[],"encrypted_content":"abc"}"""),
                *searches.toTypedArray(),
                obj("""{"type":"function_call","id":"fc_1","call_id":"c1","name":"todo","arguments":"{}"}"""),
                obj("""{"type":"function_call_output","call_id":"c1","output":"ok"}"""),
            ),
        )
        val out = chatGptResponsesRequest(req)
        out.requireValidWireFormat("ChatGPT Account")
        assertEquals(searches, out.input.subList(2, 4))
        assertFalse(out.input[1].containsKey("id"))
        assertEquals(JsonPrimitive(CHATGPT_TOOL_NAMESPACE), out.input[4]["namespace"])
        assertEquals(JsonPrimitive("c1"), out.input.last()["call_id"])
    }

    @Test
    fun legacySearchWithoutIdentityDoesNotBlockNextTurnOrRelaxOtherOpaqueChecks() {
        val user = obj("""{"type":"message","role":"user","content":[{"type":"input_text","text":"continue"}]}""")
        val raw = OpenAiResponsesRequest(
            model = "gpt-6.3-astra",
            input = listOf(obj("""{"type":"web_search_call","id":""}"""), user),
        )
        val out = chatGptResponsesRequest(raw)
        out.requireValidWireFormat("ChatGPT Account")
        assertEquals(listOf(user), out.input)
        val invalid = raw.copy(input = listOf(obj("""{"type":"unknown_call"}"""), user))
        val error = runCatching { invalid.requireValidWireFormat("ChatGPT Account") }.exceptionOrNull()
        assertEquals(true, error?.message?.contains("opaque item id is blank"))
    }

    @Test
    fun requestWithoutToolsHasNoToolList() {
        val out = chatGptResponsesRequest(OpenAiResponsesRequest(model = "gpt-5", input = emptyList()))
        assertNull(out.tools)
        assertNull(out.instructions)
    }

    @Test
    fun modelListKeepsOnlyListedSlugs() {
        val root = obj(
            """{"models":[{"slug":"gpt-5","visibility":"list"},{"slug":"internal","visibility":"hide"},{"slug":"gpt-5-mini"},{"slug":"gpt-5"}]}""",
        )
        assertEquals(listOf("gpt-5", "gpt-5-mini"), parseChatGptModels(root))
    }
}
