package com.newoether.agora.speech

import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.TextToSpeechConfig
import com.newoether.agora.data.TtsProtocols
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CloudTtsProtocolTest {
    private fun config(
        protocol: String,
        baseUrl: String,
        model: String,
        voice: String = "",
        language: String = "",
        speed: Float = 1.0f,
    ) = TextToSpeechConfig(
        name = "test",
        type = SpeechEngineType.CLOUD,
        protocol = protocol,
        baseUrl = baseUrl,
        model = model,
        apiKey = "sk-test",
        voice = voice,
        language = language,
        speed = speed,
    )

    private fun Request.jsonBody() =
        Json.parseToJsonElement(Buffer().also { body!!.writeTo(it) }.readUtf8()).jsonObject

    @Test
    fun openAiBuildsPcmRequestAndOmitsDefaultSpeed() {
        val reqDefault = CloudTtsProtocol.buildRequest(
            config(TtsProtocols.OPENAI, "https://api.openai.com/v1/", "gpt-4o-mini-tts", "marin", speed = 1.0f),
            "Hello world",
        )
        assertEquals("https://api.openai.com/v1/audio/speech", reqDefault.url.toString())
        assertEquals("Bearer sk-test", reqDefault.header("Authorization"))
        val jsonDefault = reqDefault.jsonBody()
        assertEquals("gpt-4o-mini-tts", jsonDefault["model"]!!.jsonPrimitive.content)
        assertEquals("marin", jsonDefault["voice"]!!.jsonPrimitive.content)
        assertEquals("pcm", jsonDefault["response_format"]!!.jsonPrimitive.content)
        assertFalse("speed" in jsonDefault)

        val reqFast = CloudTtsProtocol.buildRequest(
            config(TtsProtocols.OPENAI, "http://127.0.0.1:8000/v1", "tts-1", speed = 1.5f).copy(apiKey = ""),
            "Fast",
        )
        assertNull(reqFast.header("Authorization"))
        assertEquals(1.5, reqFast.jsonBody()["speed"]!!.jsonPrimitive.double, 0.001)
    }

    @Test
    fun gemini38UsesInteractionsSse() {
        val req = CloudTtsProtocol.buildRequest(
            config(TtsProtocols.GEMINI, "https://generativelanguage.googleapis.com/v1beta", "gemini-3.8-flash-tts", "Puck"),
            "Testing",
        )
        assertEquals("https://generativelanguage.googleapis.com/v1beta/interactions", req.url.toString())
        assertEquals("sk-test", req.header("x-goog-api-key"))
        val body = req.jsonBody()
        assertEquals("gemini-3.8-flash-tts", body["model"]!!.jsonPrimitive.content)
        assertTrue(body["stream"]!!.jsonPrimitive.boolean)
        assertEquals("audio/l16", body["response_format"]!!.jsonObject["mime_type"]!!.jsonPrimitive.content)
        val speechVoice = body["generation_config"]!!.jsonObject["speech_config"]!!.jsonArray[0].jsonObject["voice"]!!.jsonPrimitive.content
        assertEquals("Puck", speechVoice)
    }

    @Test
    fun gemini25UsesGenerateContent() {
        val req = CloudTtsProtocol.buildRequest(
            config(TtsProtocols.GEMINI, "https://generativelanguage.googleapis.com/v1beta/", "gemini-2.5-pro-preview-tts", "Kore"),
            "Legacy",
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-pro-preview-tts:generateContent",
            req.url.toString(),
        )
        assertEquals("sk-test", req.header("x-goog-api-key"))
    }

    @Test
    fun deepSeekBuildsToolsTtsRequest() {
        val req = CloudTtsProtocol.buildRequest(
            config(TtsProtocols.DEEPSEEK, "https://api.deepseek.com/v1", "deepseek-tts", "tide"),
            "你好",
        )
        assertEquals("https://api.deepseek.com/v1/tools/tts", req.url.toString())
        val body = req.jsonBody()
        assertEquals("tide", body["voice_id"]!!.jsonPrimitive.content)
        assertEquals("pcm", body["format"]!!.jsonPrimitive.content)
        assertTrue(body["filter_markdown"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun dashScopeMapsLanguageAndEnablesSse() {
        val req = CloudTtsProtocol.buildRequest(
            config(TtsProtocols.DASHSCOPE, "https://dashscope-intl.aliyuncs.com/api/v1", "qwen3-tts-flash", "Cherry", language = "zh-CN"),
            "测试",
        )
        assertEquals(
            "https://dashscope-intl.aliyuncs.com/api/v1/services/aigc/multimodal-generation/generation",
            req.url.toString(),
        )
        assertEquals("enable", req.header("X-DashScope-SSE"))
        val input = req.jsonBody()["input"]!!.jsonObject
        assertEquals("Chinese", input["language_type"]!!.jsonPrimitive.content)
        assertEquals("Cherry", input["voice"]!!.jsonPrimitive.content)
    }

    @Test
    fun elevenLabsUsesXiApiKeyAndPcm24k() {
        val req = CloudTtsProtocol.buildRequest(
            config(TtsProtocols.ELEVENLABS, "https://api.elevenlabs.io/v1", "eleven_flash_v2_5", "voice123", speed = 1.25f),
            "Hi",
        )
        assertEquals("https://api.elevenlabs.io/v1/text-to-speech/voice123/stream?output_format=pcm_24000", req.url.toString())
        assertEquals("sk-test", req.header("xi-api-key"))
        val body = req.jsonBody()
        assertEquals("eleven_flash_v2_5", body["model_id"]!!.jsonPrimitive.content)
        assertEquals(1.25, body["voice_settings"]!!.jsonObject["speed"]!!.jsonPrimitive.double, 0.001)
    }

    @Test
    fun parsersExtractGeminiAndDashScopePayloads() {
        assertEquals(
            "AQID",
            CloudTtsProtocol.parseGeminiInteractionEvent("""{"delta":{"type":"audio","data":"AQID"}}"""),
        )
        assertNull(
            CloudTtsProtocol.parseGeminiInteractionEvent("""{"delta":{"type":"text","text":"ignored"}}"""),
        )
        assertEquals(
            "BAUG",
            CloudTtsProtocol.parseGeminiGenerateContentAudio(
                """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/L16;rate=24000","data":"BAUG"}}]}}]}""",
            ),
        )
        val (chunk, url) = CloudTtsProtocol.parseDashScopeEvent(
            """{"output":{"audio":{"data":"BwgJ","url":"https://example.com/a.wav"}}}""",
        )
        assertEquals("BwgJ", chunk)
        assertEquals("https://example.com/a.wav", url)
    }

    @Test
    fun blankBaseUrlThrows() {
        try {
            CloudTtsProtocol.buildRequest(config(TtsProtocols.OPENAI, " ", "tts-1"), "hi")
            fail("expected TtsException")
        } catch (_: TtsException) {
        }
    }
}
