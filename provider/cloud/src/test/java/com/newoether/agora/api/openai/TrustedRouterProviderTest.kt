package com.newoether.agora.api.openai

import android.content.Context
import android.content.pm.ApplicationInfo
import com.newoether.agora.api.ProviderConfig
import com.newoether.agora.api.StreamEvent
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.Participant
import com.newoether.agora.util.CloudDebugLog as DebugLog
import com.sun.net.httpserver.HttpServer
import io.mockk.every
import io.mockk.mockk
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TrustedRouterProviderTest {
    private class Request(val uri: String, val title: String?, val referer: String?, val body: String)

    private val requests = CopyOnWriteArrayList<Request>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val baseUrl = "http://127.0.0.1:${server.address.port}/v1"

    @Before
    fun start() {
        val context = mockk<Context>()
        every { context.applicationInfo } returns ApplicationInfo().apply { flags = 0 }
        DebugLog.forceEnabled = false
        DebugLog.init(context)
        server.createContext("/") { exchange ->
            requests += Request(
                uri = exchange.requestURI.toString(),
                title = exchange.requestHeaders.getFirst("X-Title"),
                referer = exchange.requestHeaders.getFirst("HTTP-Referer"),
                body = exchange.requestBody.bufferedReader().use { it.readText() },
            )
            val response = (if (exchange.requestURI.path.endsWith("/models")) MODELS else COMPLETION).toByteArray()
            exchange.sendResponseHeaders(200, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.start()
    }

    @After
    fun stop() = server.stop(0)

    @Test
    fun modelSyncRequestsTextModelsOnly() {
        val models = runBlocking { TrustedRouterProvider().fetchModels(apiKey = "", baseUrl = baseUrl) }

        assertEquals(listOf("anthropic/claude-sonnet-5.5", "deepseek/deepseek-v4-flash"), models)
        assertEquals("/v1/models?output_modalities=text", requests.single().uri)
    }

    @Test
    fun chatNamesTheAppAndSendsReasoningEffort() {
        send(thinkingEnabled = true)

        val request = requests.single()
        assertEquals("/v1/chat/completions", request.uri)
        assertEquals("Agora", request.title)
        assertEquals("https://github.com/newo-ether/Agora", request.referer)
        val body = Json.parseToJsonElement(request.body).jsonObject
        assertEquals("medium", body["reasoning_effort"]!!.jsonPrimitive.content)
        assertFalse(body.containsKey("reasoning"))
    }

    @Test
    fun disabledThinkingSendsNone() {
        send(thinkingEnabled = false)

        val body = Json.parseToJsonElement(requests.single().body).jsonObject
        assertEquals("none", body["reasoning_effort"]!!.jsonPrimitive.content)
    }

    private fun send(thinkingEnabled: Boolean) {
        val config = ProviderConfig(
            apiKey = "",
            modelId = "vendor/test-model",
            baseUrl = baseUrl,
            thinkingEnabled = thinkingEnabled,
            thinkingLevel = "medium",
        )
        val events = runBlocking {
            TrustedRouterProvider()
                .generateResponse(listOf(ChatMessage(text = "hello", participant = Participant.USER)), config)
                .toList()
        }
        assertTrue(events.none { it is StreamEvent.Error })
    }

    private companion object {
        const val MODELS =
            """{"data":[
                {"id":"deepseek/deepseek-v4-flash","name":"DeepSeek V4 Flash","created":0,"context_length":1048576,
                 "architecture":{"modality":"text->text","output_modalities":["text"]},
                 "pricing":{"prompt":"0.00000009495","completion":"0.0000001899"}},
                {"id":"anthropic/claude-sonnet-5.5","name":"Claude Sonnet 5.5","created":0,
                 "architecture":{"modality":"text+image->text","output_modalities":["text"]}}
            ]}"""
        const val COMPLETION =
            "data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"
    }
}
