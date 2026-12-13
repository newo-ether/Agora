package com.newoether.agora.api.openai

import com.newoether.agora.api.OpenAiResponseEnvelope
import com.newoether.agora.api.OpenAiResponseTool
import com.newoether.agora.api.StreamEvent
import com.newoether.agora.api.ToolDefinition
import com.newoether.agora.api.ToolFunction
import com.newoether.agora.api.ToolParameterChoice
import com.newoether.agora.api.ToolParameters
import com.newoether.agora.api.ToolProperty
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal class ResponsesToolSchemaTest : ResponsesEventFixture() {
    private val tap = ToolParameters(
        properties = mapOf(
            "node" to ToolProperty("integer", "index"),
            "x" to ToolProperty("number", "horizontal"),
            "y" to ToolProperty("number", "vertical"),
            "screenshot" to ToolProperty("boolean", "capture"),
        ),
        choice = ToolParameterChoice("target", listOf(setOf("node"), setOf("x", "y"))),
    )

    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject
    private fun tool(params: ToolParameters) = ToolDefinition(function = ToolFunction("phone_tap", "tap", params))

    @Test
    fun wireOffersOnlyOneCompleteTargetAndNullableCapture() {
        val raw = listOf(tool(tap)).toResponsesTools().single()
        val wire = Json.encodeToJsonElement(OpenAiResponseTool.serializer(), raw).jsonObject
        assertEquals(JsonPrimitive(true), wire["strict"])
        val root = wire.getValue("parameters").jsonObject
        val fields = root.getValue("properties").jsonObject
        assertEquals(setOf("target", "screenshot"), fields.keys)
        assertEquals(JsonPrimitive(false), root["additionalProperties"])
        assertEquals(fields.keys.map(::JsonPrimitive), root.getValue("required").jsonArray)
        val branches = fields.getValue("target").jsonObject.getValue("anyOf").jsonArray
        assertEquals(listOf(setOf("node"), setOf("x", "y")), branches.map {
            val keys = it.jsonObject.getValue("properties").jsonObject.keys
            assertEquals(keys.map(::JsonPrimitive), it.jsonObject.getValue("required").jsonArray)
            assertEquals(JsonPrimitive(false), it.jsonObject["additionalProperties"])
            keys
        })
        assertEquals(Json.parseToJsonElement("""["boolean","null"]"""), fields.getValue("screenshot").jsonObject["type"])
    }

    @Test
    fun executionNormalizesButReplayPreservesOriginalCall() {
        val router = OpenAiResponsesEventRouter(Json, listOf(tool(tap)))
        val raw = """{"target":{"x":0,"y":12.5},"screenshot":null}"""
        val item = responseCallItem("item_1", "call_1", "phone_tap", raw)
        router.route(responseEvent("response.output_item.added", 1, outputIndex = 0, item = item))
        router.route(responseEvent("response.output_item.done", 2, outputIndex = 0, item = item))
        val call = router.route(responseEvent(
            "response.completed", 3, response = OpenAiResponseEnvelope(status = "completed"),
        )).filterIsInstance<StreamEvent.ToolCallRequest>().single()
        assertEquals(obj("""{"x":0,"y":12.5}"""), obj(call.arguments))
        assertEquals(listOf(responseItem(item)), call.responseOutputItems)
        assertEquals(obj("""{"node":0,"screenshot":false}"""),
            tap.executionArguments(obj("""{"target":{"node":0},"screenshot":false}""")))
        assertEquals(obj("""{"x":0,"y":1}"""), tap.executionArguments(obj("""{"node":null,"x":0,"y":1}""")))
        for (bad in listOf("""{"node":0,"x":2,"y":3}""", """{"target":{"node":1,"x":2,"y":3}}""",
            """{"target":{"x":1}}""", """{"target":{"node":null}}""", """{"target":{"node":0},"x":2}""", "{}")) {
            assertNull(bad, tap.executionArguments(obj(bad)))
        }
    }

    @Test
    fun nullableFieldsInArrayElementsDoNotOverrideDefaults() {
        val question = ToolProperty("object", "item", properties = mapOf(
            "question" to ToolProperty("string", "text"),
            "allow_multiple" to ToolProperty("boolean", "multiple"),
        ), required = listOf("question"))
        val params = ToolParameters(properties = mapOf(
            "questions" to ToolProperty("array", "questions", items = question),
        ), required = listOf("questions"))
        val items = params.strictResponsesSchema()!!.getValue("properties").jsonObject
            .getValue("questions").jsonObject.getValue("items").jsonObject
        assertEquals(JsonPrimitive(false), items["additionalProperties"])
        assertEquals(Json.parseToJsonElement("""["question","allow_multiple"]"""), items["required"])
        assertEquals(obj("""{"questions":[{"question":"Q"}]}"""),
            params.executionArguments(obj("""{"questions":[{"question":"Q","allow_multiple":null}]}""")))
    }

    @Test
    fun externalOpenSchemasKeepNullsAndOptOutOfStrictNormalization() {
        val schema = obj("""{"type":"object","additionalProperties":true}""")
        val params = ToolParameters(properties = emptyMap(), schema = schema)
        val wire = listOf(tool(params)).toResponsesTools().single()
        assertEquals(false, wire.strict)
        assertEquals(schema, wire.parameters?.schema)
        val args = obj("""{"target":null}""")
        assertEquals(args, params.executionArguments(args))
    }
}
