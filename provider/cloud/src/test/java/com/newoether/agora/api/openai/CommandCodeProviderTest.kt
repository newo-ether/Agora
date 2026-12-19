package com.newoether.agora.api.openai

import com.newoether.agora.model.ModelConstants as Constants
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class CommandCodeProviderTest {
    private fun obj(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun providerUsesCommandCodeEndpointAndName() {
        val provider = CommandCodeProvider()
        assertEquals(Constants.PROVIDER_COMMAND_CODE, provider.name)
        assertEquals("https://api.commandcode.ai/provider/v1", provider.defaultBaseUrl)
    }

    @Test
    fun sessionHeaderIsSentAsCommandCodeSessionId() {
        assertEquals(
            mapOf("CommandCode-Session-Id" to "conversation-1"),
            commandCodeSessionHeaders("conversation-1"),
        )
    }

    @Test
    fun invalidSessionIdsAreOmitted() {
        assertEquals(emptyMap<String, String>(), commandCodeSessionHeaders(null))
        assertEquals(emptyMap<String, String>(), commandCodeSessionHeaders(""))
        assertEquals(emptyMap<String, String>(), commandCodeSessionHeaders("bad\nheader"))
        assertEquals(emptyMap<String, String>(), commandCodeSessionHeaders("x".repeat(257)))
    }

    @Test
    fun modelListKeepsOnlyChatCompletionsModels() {
        val root = obj(
            """
            {"data":[
              {"id":"gpt-6-astra","supported_endpoints":["/chat/completions","/responses"]},
              {"id":"claude-sonnet-5","supported_endpoints":["/messages"]},
              {"id":"deepseek/deepseek-v4-flash","supported_endpoints":["/chat/completions"]},
              {"id":"legacy-model"}
            ]}
            """.trimIndent(),
        )
        assertEquals(
            listOf("deepseek/deepseek-v4-flash", "gpt-6-astra", "legacy-model"),
            parseCommandCodeModels(root),
        )
    }
}
