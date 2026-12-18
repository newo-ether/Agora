package com.newoether.agora.data

import com.newoether.agora.api.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/** Connection settings for one Hindsight memory bank. */
data class HindsightMemoryConfig(
    val baseUrl: String,
    val bankId: String,
    val apiKey: String = "",
) {
    val isComplete: Boolean get() = baseUrl.isNotBlank() && bankId.isNotBlank()
}

internal data class HindsightHttpResponse(val code: Int, val body: String)

/**
 * One JSON POST against the Hindsight HTTP API. Kept as a seam so the backend's mapping and
 * failure policy are testable without a server.
 */
internal interface HindsightHttpTransport {
    suspend fun post(
        url: String,
        body: String,
        headers: Map<String, String>,
        replaySafe: Boolean,
        callTimeoutMillis: Long,
    ): HindsightHttpResponse
}

internal object HttpClientHindsightTransport : HindsightHttpTransport {
    private val JSON = "application/json; charset=utf-8".toMediaType()

    override suspend fun post(
        url: String,
        body: String,
        headers: Map<String, String>,
        replaySafe: Boolean,
        callTimeoutMillis: Long,
    ): HindsightHttpResponse = withContext(Dispatchers.IO) {
        // HttpClient owns retry, timeouts and the cleartext-credential guard for the shared client.
        val response = HttpClient.postBodyResponse(
            url = url,
            body = body.toRequestBody(JSON),
            headers = headers,
            callTimeoutMillis = callTimeoutMillis,
            replaySafe = replaySafe,
        )
        HindsightHttpResponse(code = response.code, body = response.body)
    }
}

/**
 * Hindsight long-term memory over its HTTP API.
 *
 * Retain stores content, recall returns extracted facts and reflect returns a synthesized answer.
 * The backend never throws for an unreachable or misconfigured server: it reports [Outcome] so a
 * memory tool call degrades into a tool error instead of failing the generation.
 */
internal class HindsightMemoryBackend(
    private val transport: HindsightHttpTransport = HttpClientHindsightTransport,
) {
    sealed interface Outcome {
        data class Ok(val text: String) : Outcome

        /** The backend is not configured, or the server could not be reached. */
        data class Unavailable(val reason: String) : Outcome

        /** The server answered, and the answer is an error. */
        data class Failed(val message: String) : Outcome
    }

    suspend fun recall(
        config: HindsightMemoryConfig,
        query: String,
        maxTokens: Int? = null,
    ): Outcome {
        val body = buildJsonObject {
            put("query", query)
            maxTokens?.let { put("max_tokens", it) }
        }
        return call(config, listOf("memories", "recall"), body, replaySafe = true, timeoutMillis = RECALL_TIMEOUT_MS) { json ->
            val results = json?.get("results") as? JsonArray
            if (results.isNullOrEmpty()) return@call Outcome.Ok(NO_MATCHING_MEMORIES)
            val lines = results.mapNotNull { element ->
                val item = element as? JsonObject ?: return@mapNotNull null
                val text = item.string("text")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                val type = item.string("type")
                val context = item.string("context")
                buildString {
                    append("- ")
                    if (type != null) append("[$type] ")
                    append(text)
                    if (context != null) append(" ($context)")
                }
            }
            if (lines.isEmpty()) Outcome.Ok(NO_MATCHING_MEMORIES) else Outcome.Ok(lines.joinToString("\n"))
        }
    }

    suspend fun retain(
        config: HindsightMemoryConfig,
        content: String,
        context: String? = null,
        tags: List<String> = emptyList(),
    ): Outcome {
        val body = buildJsonObject {
            put(
                "items",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("content", content)
                            context?.takeIf(String::isNotBlank)?.let { put("context", it) }
                            if (tags.isNotEmpty()) {
                                put("tags", buildJsonArray { tags.forEach { add(JsonPrimitive(it)) } })
                            }
                        }
                    )
                },
            )
            put("async", false)
        }
        // A retain is a write: an uncertain request must never be replayed into a duplicate memory.
        return call(config, listOf("memories"), body, replaySafe = false, timeoutMillis = RETAIN_TIMEOUT_MS) {
            Outcome.Ok(STORED)
        }
    }

    suspend fun reflect(
        config: HindsightMemoryConfig,
        query: String,
        budget: String? = null,
    ): Outcome {
        val body = buildJsonObject {
            put("query", query)
            budget?.takeIf(String::isNotBlank)?.let { put("budget", it) }
        }
        return call(config, listOf("reflect"), body, replaySafe = true, timeoutMillis = REFLECT_TIMEOUT_MS) { json ->
            val text = json?.string("text")?.takeIf(String::isNotBlank)
                ?: return@call Outcome.Failed("Hindsight reflect returned no answer.")
            Outcome.Ok(text)
        }
    }

    private suspend fun call(
        config: HindsightMemoryConfig,
        segments: List<String>,
        body: JsonObject,
        replaySafe: Boolean,
        timeoutMillis: Long,
        parse: (JsonObject?) -> Outcome,
    ): Outcome {
        if (!config.isComplete) {
            return Outcome.Unavailable("Hindsight memory is not configured: set a base URL and a bank id.")
        }
        val url = endpoint(config, segments)
            ?: return Outcome.Unavailable("Hindsight base URL is invalid: ${config.baseUrl.trim()}")
        val headers = config.apiKey.trim().takeIf(String::isNotEmpty)
            ?.let { mapOf("Authorization" to "Bearer $it") }
            .orEmpty()
        val response = try {
            transport.post(url, body.toString(), headers, replaySafe, timeoutMillis)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            // The reason travels to the caller inside the Outcome; a log call here would drag
            // android.util.Log into plain JVM unit tests.
            return Outcome.Unavailable(
                "Hindsight server is unreachable: ${error.message ?: error::class.java.simpleName}"
            )
        }
        if (response.code !in 200..299) {
            return Outcome.Failed(failureMessage(response))
        }
        val json = runCatching { Json.parseToJsonElement(response.body) as? JsonObject }.getOrNull()
        return parse(json)
    }

    private fun endpoint(config: HindsightMemoryConfig, segments: List<String>): String? {
        val base = config.baseUrl.trim().trimEnd('/').takeIf(String::isNotEmpty) ?: return null
        val builder = base.toHttpUrlOrNull()?.newBuilder()?.addPathSegments(API_PREFIX) ?: return null
        builder.addPathSegment(config.bankId.trim())
        segments.forEach(builder::addPathSegment)
        return builder.build().toString()
    }

    private fun failureMessage(response: HindsightHttpResponse): String {
        val detail = response.body.trim().take(MAX_ERROR_DETAIL_CHARS)
        val reason = when (response.code) {
            401, 403 -> "the API key was rejected"
            404 -> "the bank or endpoint does not exist"
            else -> "the server reported an error"
        }
        return buildString {
            append("Hindsight returned HTTP ${response.code}: $reason.")
            if (detail.isNotEmpty()) append(" $detail")
        }
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.takeIf(String::isNotBlank)

    private companion object {
        const val API_PREFIX = "v1/default/banks"
        const val NO_MATCHING_MEMORIES = "No matching memories."
        const val STORED = "Stored in Hindsight memory."
        const val MAX_ERROR_DETAIL_CHARS = 300
        const val RECALL_TIMEOUT_MS = 60_000L
        const val RETAIN_TIMEOUT_MS = 120_000L
        const val REFLECT_TIMEOUT_MS = 240_000L
    }
}
