package com.newoether.agora.speech

import android.util.Base64
import com.newoether.agora.api.HttpClient
import com.newoether.agora.data.TextToSpeechConfig
import com.newoether.agora.data.TtsProtocols
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** A TTS failure whose message is safe to show to the user (no keys, bounded length). */
class TtsException(message: String) : IOException(message)

/**
 * Pure request builders and SSE/JSON payload parsers for cloud TTS protocols so wire formats can
 * be unit-tested without network I/O.
 */
internal object CloudTtsProtocol {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    /** Returns true when a Gemini model uses the v1beta Interactions API rather than generateContent. */
    fun isGeminiInteractionsModel(model: String): Boolean =
        model.startsWith("gemini-3.8", ignoreCase = true) || model.startsWith("models/gemini-3.8", ignoreCase = true)

    fun buildRequest(config: TextToSpeechConfig, text: String): Request {
        val base = config.baseUrl.trim().trimEnd('/')
        if (base.isBlank()) throw TtsException("Base URL is empty")
        val key = config.apiKey.trim()
        val model = config.model.trim()
        val voice = config.voice.trim()
        val speed = config.speed.coerceIn(0.5f, 2.0f)
        return when (config.protocol) {
            TtsProtocols.GEMINI -> geminiRequest(base, key, model, voice, text)
            TtsProtocols.DEEPSEEK -> deepSeekRequest(base, key, voice, text)
            TtsProtocols.DASHSCOPE -> dashScopeRequest(base, key, model, voice, config.language, text)
            TtsProtocols.ELEVENLABS -> elevenLabsRequest(base, key, model, voice, speed, text)
            else -> openAiRequest(base, key, model, voice, speed, text)
        }
    }

    private fun openAiRequest(
        base: String,
        key: String,
        model: String,
        voice: String,
        speed: Float,
        text: String,
    ): Request {
        val payload = buildJsonObject {
            put("model", model)
            put("input", text)
            put("voice", voice.ifBlank { "alloy" })
            put("response_format", "pcm")
            if (speed != 1.0f) put("speed", speed.toDouble())
        }
        return Request.Builder().url("$base/audio/speech")
            .post(payload.toString().toRequestBody(jsonType))
            .apply { if (key.isNotEmpty()) header("Authorization", "Bearer $key") }
            .build()
    }

    private fun deepSeekRequest(
        base: String,
        key: String,
        voice: String,
        text: String,
    ): Request {
        val payload = buildJsonObject {
            put("text", text)
            put("voice_id", voice.ifBlank { "stella" })
            put("format", "pcm")
            put("filter_markdown", true)
        }
        return Request.Builder().url("$base/tools/tts")
            .post(payload.toString().toRequestBody(jsonType))
            .apply { if (key.isNotEmpty()) header("Authorization", "Bearer $key") }
            .build()
    }

    private fun geminiRequest(
        base: String,
        key: String,
        model: String,
        voice: String,
        text: String,
    ): Request {
        val resolvedVoice = voice.ifBlank { "Kore" }
        val cleanModel = model.removePrefix("models/")
        if (isGeminiInteractionsModel(cleanModel)) {
            val payload = buildJsonObject {
                put("model", cleanModel)
                put("input", buildJsonArray {
                    add(buildJsonObject {
                        put("type", "user_input")
                        put("content", buildJsonArray {
                            add(buildJsonObject {
                                put("type", "text")
                                put("text", text)
                            })
                        })
                    })
                })
                put("response_format", buildJsonObject {
                    put("type", "audio")
                    put("mime_type", "audio/l16")
                    put("sample_rate", 24_000)
                })
                put("generation_config", buildJsonObject {
                    put("speech_config", buildJsonArray {
                        add(buildJsonObject { put("voice", resolvedVoice) })
                    })
                })
                put("stream", true)
            }
            return Request.Builder().url("$base/interactions")
                .post(payload.toString().toRequestBody(jsonType))
                .header("x-goog-api-key", key)
                .build()
        }
        val payload = buildJsonObject {
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", text) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("responseModalities", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("AUDIO")) })
                put("speechConfig", buildJsonObject {
                    put("voiceConfig", buildJsonObject {
                        put("prebuiltVoiceConfig", buildJsonObject {
                            put("voiceName", resolvedVoice)
                        })
                    })
                })
            })
        }
        return Request.Builder().url("$base/models/$cleanModel:generateContent")
            .post(payload.toString().toRequestBody(jsonType))
            .header("x-goog-api-key", key)
            .build()
    }

    private fun dashScopeRequest(
        base: String,
        key: String,
        model: String,
        voice: String,
        language: String,
        text: String,
    ): Request {
        val payload = buildJsonObject {
            put("model", model.ifBlank { "qwen3-tts-flash" })
            put("input", buildJsonObject {
                put("text", text)
                put("voice", voice.ifBlank { "Cherry" })
                put("language_type", DashScopeTtsLanguages.toLanguageType(language))
            })
        }
        return Request.Builder().url("$base/services/aigc/multimodal-generation/generation")
            .post(payload.toString().toRequestBody(jsonType))
            .header("Authorization", "Bearer $key")
            .header("X-DashScope-SSE", "enable")
            .build()
    }

    private fun elevenLabsRequest(
        base: String,
        key: String,
        model: String,
        voice: String,
        speed: Float,
        text: String,
    ): Request {
        val voiceId = voice.ifBlank { "JBFqnCBsd6RMkjVDRZzb" }
        val payload = buildJsonObject {
            put("text", text)
            put("model_id", model.ifBlank { "eleven_flash_v2_5" })
            if (speed != 1.0f) {
                put("voice_settings", buildJsonObject { put("speed", speed.toDouble()) })
            }
        }
        return Request.Builder().url("$base/text-to-speech/$voiceId/stream?output_format=pcm_24000")
            .post(payload.toString().toRequestBody(jsonType))
            .header("xi-api-key", key)
            .build()
    }

    /** Extracts base64 audio payload from a Gemini Interactions SSE JSON line, or null if unrelated. */
    fun parseGeminiInteractionEvent(dataJson: String): String? {
        val root = runCatching { json.parseToJsonElement(dataJson) as? JsonObject }.getOrNull() ?: return null
        val delta = root["delta"] as? JsonObject
        if (delta != null && delta["type"]?.jsonPrimitive?.contentOrNull == "audio") {
            return delta["data"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        }
        // Fallback for non-streaming unary response shape: steps[].content[].data
        val steps = root["steps"] as? JsonArray ?: return null
        for (step in steps) {
            val contents = (step as? JsonObject)?.get("content") as? JsonArray ?: continue
            for (item in contents) {
                val obj = item as? JsonObject ?: continue
                if (obj["type"]?.jsonPrimitive?.contentOrNull == "audio") {
                    val data = obj["data"]?.jsonPrimitive?.contentOrNull
                    if (!data.isNullOrBlank()) return data
                }
            }
        }
        return null
    }

    /** Extracts base64 audio payload from a Gemini generateContent JSON response. */
    fun parseGeminiGenerateContentAudio(body: String): String? {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val candidates = root["candidates"] as? JsonArray ?: return null
        for (cand in candidates) {
            val parts = ((cand as? JsonObject)?.get("content") as? JsonObject)
                ?.get("parts") as? JsonArray ?: continue
            for (part in parts) {
                val inline = ((part as? JsonObject)?.get("inlineData")
                    ?: (part as? JsonObject)?.get("inline_data")) as? JsonObject ?: continue
                val data = inline["data"]?.jsonPrimitive?.contentOrNull
                if (!data.isNullOrBlank()) return data
            }
        }
        return null
    }

    /** Extracts either base64 PCM chunk (`first`) or audio URL (`second`) from a DashScope SSE event. */
    fun parseDashScopeEvent(dataJson: String): Pair<String?, String?> {
        val root = runCatching { json.parseToJsonElement(dataJson) as? JsonObject }.getOrNull()
            ?: return null to null
        val audio = ((root["output"] as? JsonObject)?.get("audio") as? JsonObject)
            ?: return null to null
        val base64 = audio["data"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val url = audio["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        return base64 to url
    }

    fun isEmptyFragment(code: Int, message: String): Boolean =
        code in setOf(400, 422, 500) &&
            message.contains("text produced no synthesizable fragments", ignoreCase = true)

    fun errorMessage(code: Int, body: String): String =
        CloudSpeechProtocol.errorMessage(code, body)
}

/** Streams synthesized audio from a cloud TTS API directly into [PcmAudioPlayer]. */
internal object CloudTtsClient {
    private val client = HttpClient.client.newBuilder()
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .build()

    suspend fun speak(
        config: TextToSpeechConfig,
        chunks: List<String>,
        player: TtsAudioSink,
        aborted: AtomicBoolean,
        onFirstAudio: () -> Unit,
    ) = withContext(Dispatchers.IO) {
        val started = AtomicBoolean(false)
        fun markStarted() {
            if (started.compareAndSet(false, true)) onFirstAudio()
        }

        for (chunk in chunks) {
            currentCoroutineContext().ensureActive()
            if (aborted.get()) break
            val request = CloudTtsProtocol.buildRequest(config, chunk)
            val call = client.newCall(request)
            // A hang-up cancels the worker while it is blocked inside execute()/read(), where
            // cooperative cancellation cannot run. Cancelling the call closes the socket instead of
            // leaving the SSE stream open until the 90 s read timeout.
            val cancelOnAbort = currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        val errBody = response.body?.string().orEmpty()
                        val message = CloudTtsProtocol.errorMessage(response.code, errBody)
                        // Some providers reject an individual unsupported fragment even
                        // when it contains letters. Leave later chunks and the player alive.
                        if (CloudTtsProtocol.isEmptyFragment(response.code, message)) return@use
                        throw TtsException(message)
                    }
                    val body = response.body ?: throw TtsException("Empty TTS response")
                    val contentType = response.header("Content-Type").orEmpty().lowercase()
                    when (config.protocol) {
                        TtsProtocols.GEMINI -> handleGeminiResponse(
                            config = config,
                            contentType = contentType,
                            stream = body.byteStream(),
                            player = player,
                            aborted = aborted,
                            markStarted = ::markStarted,
                        )
                        TtsProtocols.DASHSCOPE -> handleDashScopeResponse(
                            stream = body.byteStream(),
                            player = player,
                            aborted = aborted,
                            markStarted = ::markStarted,
                        )
                        else -> handleBinaryAudioResponse(
                            contentType = contentType,
                            stream = body.byteStream(),
                            player = player,
                            aborted = aborted,
                            markStarted = ::markStarted,
                        )
                    }
                }
            } finally {
                cancelOnAbort?.dispose()
                if (aborted.get()) call.cancel()
            }
        }
    }

    private suspend fun handleBinaryAudioResponse(
        contentType: String,
        stream: InputStream,
        player: TtsAudioSink,
        aborted: AtomicBoolean,
        markStarted: () -> Unit,
    ) {
        val isEncodedContainer = contentType.contains("mpeg") || contentType.contains("mp3") ||
            contentType.contains("ogg") || contentType.contains("opus") ||
            contentType.contains("aac") || contentType.contains("mp4") || contentType.contains("flac")
        if (isEncodedContainer) {
            val bytes = stream.readBytes()
            if (aborted.get() || bytes.isEmpty()) return
            val ext = when {
                contentType.contains("ogg") || contentType.contains("opus") -> "ogg"
                contentType.contains("aac") || contentType.contains("mp4") -> "m4a"
                contentType.contains("flac") -> "flac"
                else -> "mp3"
            }
            markStarted()
            player.playEncodedAudio(bytes, ext)
            return
        }

        var sampleRate = 24_000
        var headerChecked = false
        var carryByte: Byte? = null
        val buffer = ByteArray(8192)
        while (currentCoroutineContext().isActive && !aborted.get()) {
            val read = stream.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            var start = 0
            if (!headerChecked) {
                headerChecked = true
                val wav = PcmAudioPlayer.parseWavHeader(buffer.copyOf(read))
                if (wav != null) {
                    start = wav.first.coerceAtMost(read)
                    sampleRate = wav.second
                }
            }
            val avail = read - start
            if (avail <= 0) continue
            val chunk = if (carryByte != null) {
                ByteArray(avail + 1).also {
                    it[0] = carryByte!!
                    System.arraycopy(buffer, start, it, 1, avail)
                    carryByte = null
                }
            } else {
                buffer.copyOfRange(start, read)
            }
            val writable = chunk.size and 1.inv()
            if (chunk.size and 1 != 0) carryByte = chunk.last()
            if (writable > 0) {
                markStarted()
                player.writePcm16(chunk, 0, writable, sampleRate)
            }
        }
    }

    private suspend fun handleGeminiResponse(
        config: TextToSpeechConfig,
        contentType: String,
        stream: InputStream,
        player: TtsAudioSink,
        aborted: AtomicBoolean,
        markStarted: () -> Unit,
    ) {
        if (CloudTtsProtocol.isGeminiInteractionsModel(config.model) && contentType.contains("event-stream")) {
            readSseLines(stream, aborted) { data ->
                val b64 = CloudTtsProtocol.parseGeminiInteractionEvent(data) ?: return@readSseLines
                val pcm = Base64.decode(b64, Base64.DEFAULT)
                if (pcm.isNotEmpty() && !aborted.get()) {
                    writePcmOrWav(pcm, player, markStarted)
                }
            }
            return
        }
        val text = stream.bufferedReader(Charsets.UTF_8).readText()
        val b64 = CloudTtsProtocol.parseGeminiInteractionEvent(text)
            ?: CloudTtsProtocol.parseGeminiGenerateContentAudio(text)
            ?: throw TtsException("Response has no audio data")
        val decoded = Base64.decode(b64, Base64.DEFAULT)
        if (decoded.isNotEmpty() && !aborted.get()) {
            writePcmOrWav(decoded, player, markStarted)
        }
    }

    private suspend fun handleDashScopeResponse(
        stream: InputStream,
        player: TtsAudioSink,
        aborted: AtomicBoolean,
        markStarted: () -> Unit,
    ) {
        var fallbackUrl: String? = null
        var receivedPcm = false
        readSseLines(stream, aborted) { data ->
            val (b64, url) = CloudTtsProtocol.parseDashScopeEvent(data)
            if (b64 != null) {
                val pcm = Base64.decode(b64, Base64.DEFAULT)
                if (pcm.isNotEmpty() && !aborted.get()) {
                    receivedPcm = true
                    writePcmOrWav(pcm, player, markStarted)
                }
            }
            if (url != null) fallbackUrl = url
        }
        if (!receivedPcm && !fallbackUrl.isNullOrBlank() && !aborted.get()) {
            val req = Request.Builder().url(fallbackUrl!!).get().build()
            val call = client.newCall(req)
            val cancelOnAbort = currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
            try {
                call.execute().use { res ->
                    if (!res.isSuccessful) throw TtsException("HTTP ${res.code} fetching audio")
                    val bytes = res.body?.bytes() ?: ByteArray(0)
                    if (bytes.isNotEmpty() && !aborted.get()) {
                        writePcmOrWav(bytes, player, markStarted)
                    }
                }
            } finally {
                cancelOnAbort?.dispose()
            }
        }
    }

    private suspend fun readSseLines(
        stream: InputStream,
        aborted: AtomicBoolean,
        onData: suspend (String) -> Unit,
    ) {
        BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
            while (currentCoroutineContext().isActive && !aborted.get()) {
                val line = reader.readLine() ?: break
                if (!line.startsWith("data:")) continue
                val payload = line.removePrefix("data:").trim()
                if (payload.isEmpty() || payload == "[DONE]") continue
                onData(payload)
            }
        }
    }

    private fun writePcmOrWav(bytes: ByteArray, player: TtsAudioSink, markStarted: () -> Unit) {
        val wav = PcmAudioPlayer.parseWavHeader(bytes)
        markStarted()
        if (wav != null) {
            val (offset, rate) = wav
            if (offset < bytes.size) player.writePcm16(bytes, offset, bytes.size - offset, rate)
        } else {
            player.writePcm16(bytes, 0, bytes.size, 24_000)
        }
    }
}
