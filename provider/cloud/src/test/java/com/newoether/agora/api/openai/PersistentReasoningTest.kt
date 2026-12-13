package com.newoether.agora.api.openai

import com.newoether.agora.api.OpenAiContentPart
import com.newoether.agora.api.OpenAiMessage
import com.newoether.agora.api.OpenAiResponsesRequest
import com.newoether.agora.api.ProviderConfig
import com.newoether.agora.api.util.resolvedThinking
import com.newoether.agora.model.ThinkingProviderFamily
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PersistentReasoningTest {
    private val astra = ProviderConfig(apiKey = "", modelId = "gpt-6.3-astra", thinkingLevel = "persistent")
    private val family = ThinkingProviderFamily.OPENAI
    private val user = OpenAiMessage("user", listOf(OpenAiContentPart(type = "text", text = "Check it")))
    private val json = Json { encodeDefaults = true; explicitNulls = false }
    private fun obj(text: String) = json.parseToJsonElement(text).jsonObject

    @Test
    fun responsesAndAccountUseDeadlineClockAndNoFixedEffort() {
        val request = buildOpenAiResponsesRequest(astra, listOf(user), "OpenAI", family)
        for (variant in listOf(request, chatGptResponsesRequest(request))) {
            variant.requireValidWireFormat("OpenAI")
            val wire = json.encodeToJsonElement(OpenAiResponsesRequest.serializer(), variant).jsonObject
            val reasoning = wire.getValue("reasoning").jsonObject
            assertEquals(obj("""{"persistent":{"deadline":"24h"}}"""), reasoning["experimental"])
            assertFalse(reasoning.containsKey("effort"))
            assertFalse(wire.containsKey("reasoning_effort"))
            assertFalse(wire.containsKey("service_tier"))
            assertEquals(false, variant.store)
            assertEquals(listOf("reasoning.encrypted_content"), variant.include)
            assertEquals("clock", variant.tools?.single()?.type)
        }
    }

    @Test
    fun fixedEffortsAndOtherEndpointsCannotAccidentallyRequestPersistent() {
        assertFalse("persistent" in astra.resolvedThinking(family).capability.supportedEfforts)
        assertFalse("persistent" in astra.resolvedThinking(ThinkingProviderFamily.OPENAI_COMPATIBLE, true).capability.supportedEfforts)
        for (cfg in listOf(astra.copy(modelId = "gpt-6.2-astra"), astra.copy(thinkingEnabled = false),
            astra.copy(thinkingLevel = "max"))) {
            val request = buildOpenAiResponsesRequest(cfg, listOf(user), "OpenAI", family)
            assertNull(request.reasoning?.experimental)
            assertNull(request.tools)
            assertFalse(request.reasoning?.effort == "persistent")
        }
    }

    @Test
    fun nativeTimingAndPhaseSurviveLocalToolContinuation() {
        val items = listOf(
            obj("""{"type":"reasoning_deadline","id":"rd_1","deadline":"2026-12-08T14:00:00Z","reason":"activated"}"""),
            obj("""{"type":"current_time_reminder","id":"ctr_1","current_time":"2026-12-07T14:20:00Z"}"""),
            obj("""{"type":"clock_call","id":"cc_1","call_id":"call_1"}"""),
            obj("""{"type":"clock_call_output","id":"cco_1","call_id":"call_1","output":"2026-12-07T14:20:00Z"}"""),
            obj("""{"type":"message","role":"assistant","phase":"commentary","content":[{"type":"output_text","text":"ok"}]}"""),
            obj("""{"type":"function_call","name":"check","call_id":"call_2","arguments":"{}"}"""),
        )
        val assistant = OpenAiMessage("assistant", listOf(OpenAiContentPart(type = "text", text = "ok")),
            responseOutputItems = items, responseOutputItemProvider = "OpenAI", responseOutputItemModel = astra.modelId)
        val result = OpenAiMessage("tool", user.content, toolCallId = "call_2")
        val request = buildOpenAiResponsesRequest(astra, listOf(user, assistant, result), "OpenAI", family)
        assertEquals(items, request.input.drop(1).dropLast(1))
        assertEquals(JsonPrimitive("function_call_output"), request.input.last()["type"])
        request.requireValidWireFormat("OpenAI")
        chatGptResponsesRequest(request).requireValidWireFormat("ChatGPT Account")
    }
}
