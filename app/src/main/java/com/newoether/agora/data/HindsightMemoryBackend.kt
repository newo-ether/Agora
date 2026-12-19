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

data class HindsightHttpResponse(val code: Int, val body: String)

/**
 * One JSON request against the Hindsight HTTP API. Kept as a seam so the backend's mapping and
 * failure policy are testable without a server.
 */
interface HindsightHttpTransport {
    suspend fun post(
        url: String,
        body: String,
        headers: Map<String, String>,
        replaySafe: Boolean,
        timeoutMillis: Long,
    ): HindsightHttpResponse

    suspend fun get(
        url: String,
        headers: Map<String, String>,
        timeoutMillis: Long,
    ): HindsightHttpResponse
}

object HttpClientHindsightTransport : HindsightHttpTransport {
    private val JSON = "application/json; charset=utf-8".toMediaType()

    override suspend fun post(
        url: String,
        body: String,
        headers: Map<String, String>,
        replaySafe: Boolean,
        timeoutMillis: Long,
    ): HindsightHttpResponse = withContext(Dispatchers.IO) {
        // HttpClient owns retry, timeouts and the cleartext-credential guard for the shared client.
        val response = HttpClient.postBodyResponse(
            url = url,
            body = body.toRequestBody(JSON),
            headers = headers,
            callTimeoutMillis = timeoutMillis,
            replaySafe = replaySafe,
        )
        HindsightHttpResponse(code = response.code, body = response.body)
    }

    override suspend fun get(
        url: String,
        headers: Map<String, String>,
        timeoutMillis: Long,
    ): HindsightHttpResponse = withContext(Dispatchers.IO) {
        val response = HttpClient.getTextResponse(url, headers, timeoutMillis)
        HindsightHttpResponse(code = response.code, body = response.body)
    }
}

data class HindsightBank(val id: String, val name: String, val factCount: Int)

/** Structured result for callers that render bank data instead of feeding it to the model. */
data class HindsightBanksResult(val banks: List<HindsightBank>, val error: String?) {
    val isSuccess: Boolean get() = error == null
}

data class HindsightMentalModel(
    val id: String,
    val name: String,
    val content: String,
    val stale: Boolean,
    val lastRefreshedAt: String,
)

/**
 * Hindsight long-term memory over its HTTP API.
 *
 * Retain stores content, recall returns extracted facts and reflect returns a synthesized answer.
 * The backend never throws for an unreachable or misconfigured server: it reports [Outcome] so a
 * memory tool call degrades into a tool error instead of failing the generation.
 */
class HindsightMemoryBackend(
    private val transport: HindsightHttpTransport = HttpClientHindsightTransport,
) {
    sealed interface Outcome {
        data class Ok(val text: String) : Outcome

        /** The backend is not configured, or the server could not be reached. */
        data class Unavailable(val reason: String) : Outcome

        /** The server answered, and the answer is an error. */
        data class Failed(val message: String) : Outcome
    }

    private sealed interface JsonResponse {
        data class Ok(val json: JsonObject) : JsonResponse
        data class Unavailable(val reason: String) : JsonResponse
        data class Failed(val message: String) : JsonResponse
    }

    suspend fun recall(
        config: HindsightMemoryConfig,
        query: String,
        maxTokens: Int? = null,
        budget: String? = null,
        tags: List<String> = emptyList(),
        tagsMatch: String? = null,
        timeoutMillis: Long = RECALL_TIMEOUT_MS,
    ): Outcome = postJson(
        config,
        segments = listOf("memories", "recall"),
        body = buildJsonObject {
            put("query", query)
            budget?.takeIf(String::isNotBlank)?.let { put("budget", it) }
            maxTokens?.let { put("max_tokens", it) }
            if (tags.isNotEmpty()) put("tags", tagArray(tags))
            tagsMatch?.takeIf(String::isNotBlank)?.let { put("tags_match", it) }
        },
        replaySafe = true,
        timeoutMillis = timeoutMillis,
    ) { json ->
        val results = json?.get("results") as? JsonArray
        if (results.isNullOrEmpty()) return@postJson Outcome.Ok(NO_MATCHING_MEMORIES)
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

    suspend fun retain(
        config: HindsightMemoryConfig,
        content: String,
        context: String? = null,
        tags: List<String> = emptyList(),
        documentId: String? = null,
        timestamp: String? = null,
        timeoutMillis: Long = RETAIN_TIMEOUT_MS,
    ): Outcome = postJson(
        config,
        segments = listOf("memories"),
        body = buildJsonObject {
            put(
                "items",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("content", content)
                            context?.takeIf(String::isNotBlank)?.let { put("context", it) }
                            if (tags.isNotEmpty()) put("tags", tagArray(tags))
                            documentId?.takeIf(String::isNotBlank)?.let { put("document_id", it) }
                            timestamp?.takeIf(String::isNotBlank)?.let { put("timestamp", it) }
                        }
                    )
                },
            )
            put("async", false)
        },
        // A retain is a write: an uncertain request must never be replayed into a duplicate memory.
        replaySafe = false,
        timeoutMillis = timeoutMillis,
    ) { Outcome.Ok(STORED) }

    suspend fun reflect(
        config: HindsightMemoryConfig,
        query: String,
        budget: String? = null,
        timeoutMillis: Long = REFLECT_TIMEOUT_MS,
    ): Outcome = postJson(
        config,
        segments = listOf("reflect"),
        body = buildJsonObject {
            put("query", query)
            budget?.takeIf(String::isNotBlank)?.let { put("budget", it) }
        },
        replaySafe = true,
        timeoutMillis = timeoutMillis,
    ) { json ->
        val text = json?.string("text")?.takeIf(String::isNotBlank)
            ?: return@postJson Outcome.Failed("Hindsight reflect returned no answer.")
        Outcome.Ok(text)
    }

    suspend fun listBanks(config: HindsightMemoryConfig, timeoutMillis: Long = RECALL_TIMEOUT_MS): HindsightBanksResult =
        when (val response = getJson(config, segments = emptyList(), query = emptyList(), timeoutMillis, bankInPath = false)) {
            is JsonResponse.Unavailable -> HindsightBanksResult(emptyList(), response.reason)
            is JsonResponse.Failed -> HindsightBanksResult(emptyList(), response.message)
            is JsonResponse.Ok -> {
                val banks = (response.json["banks"] as? JsonArray).orEmpty().mapNotNull { element ->
                    val item = element as? JsonObject ?: return@mapNotNull null
                    val id = item.string("bank_id") ?: return@mapNotNull null
                    HindsightBank(
                        id = id,
                        name = item.string("name").orEmpty(),
                        factCount = (item["fact_count"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
                    )
                }
                HindsightBanksResult(banks, error = null)
            }
        }

    suspend fun listMentalModels(
        config: HindsightMemoryConfig,
        tags: List<String> = emptyList(),
        tagsMatch: String? = null,
        timeoutMillis: Long = REFLECT_TIMEOUT_MS,
    ): Outcome {
        val models = listMentalModelsDetailed(config, tags, tagsMatch, timeoutMillis)
        return when {
            models.error != null -> if (models.unreachable) {
                Outcome.Unavailable(models.error)
            } else {
                Outcome.Failed(models.error)
            }

            models.models.isEmpty() -> Outcome.Ok(NO_MENTAL_MODELS)
            else -> Outcome.Ok(
                models.models.joinToString("\n\n") { model ->
                    buildString {
                        append("### ")
                        append(model.name)
                        if (model.stale) append(" (stale)")
                        append("\n")
                        append(model.content.ifBlank { "(no content yet)" })
                    }
                }
            )
        }
    }

    suspend fun refreshMentalModel(
        config: HindsightMemoryConfig,
        mentalModelId: String,
        full: Boolean,
        timeoutMillis: Long = REFLECT_TIMEOUT_MS,
    ): Outcome = postJson(
        config,
        segments = listOf("mental-models", mentalModelId, "refresh"),
        body = buildJsonObject { if (full) put("mode", "full") },
        replaySafe = false,
        timeoutMillis = timeoutMillis,
    ) { json ->
        val operationId = json?.string("operation_id")
        Outcome.Ok(if (operationId == null) "Refresh queued." else "Refresh queued (operation $operationId).")
    }

    private data class DetailedMentalModels(
        val models: List<HindsightMentalModel>,
        val error: String?,
        val unreachable: Boolean,
    )

    private suspend fun listMentalModelsDetailed(
        config: HindsightMemoryConfig,
        tags: List<String>,
        tagsMatch: String?,
        timeoutMillis: Long,
    ): DetailedMentalModels {
        val query = buildList {
            add("detail" to "content")
            add("limit" to "20")
            if (tags.isNotEmpty()) add("tags" to tags.joinToString(","))
            tagsMatch?.takeIf(String::isNotBlank)?.let { add("tags_match" to it) }
        }
        return when (val response = getJson(config, listOf("mental-models"), query, timeoutMillis)) {
            is JsonResponse.Unavailable -> DetailedMentalModels(emptyList(), response.reason, unreachable = true)
            is JsonResponse.Failed -> DetailedMentalModels(emptyList(), response.message, unreachable = false)
            is JsonResponse.Ok -> DetailedMentalModels(
                (response.json["items"] as? JsonArray).orEmpty().mapNotNull { element ->
                    val item = element as? JsonObject ?: return@mapNotNull null
                    val id = item.string("id") ?: return@mapNotNull null
                    HindsightMentalModel(
                        id = id,
                        name = item.string("name").orEmpty(),
                        content = item.string("content").orEmpty(),
                        stale = item.bool("is_stale"),
                        lastRefreshedAt = item.string("last_refreshed_at").orEmpty(),
                    )
                },
                error = null,
                unreachable = false,
            )
        }
    }

    private suspend fun postJson(
        config: HindsightMemoryConfig,
        segments: List<String>,
        body: JsonObject,
        replaySafe: Boolean,
        timeoutMillis: Long,
        parse: (JsonObject?) -> Outcome,
    ): Outcome = when (val response = exchange(config, segments, emptyList()) { url, headers ->
        transport.post(url, body.toString(), headers, replaySafe, timeoutMillis)
    }) {
        is JsonResponse.Unavailable -> Outcome.Unavailable(response.reason)
        is JsonResponse.Failed -> Outcome.Failed(response.message)
        is JsonResponse.Ok -> parse(response.json)
    }

    private suspend fun getJson(
        config: HindsightMemoryConfig,
        segments: List<String>,
        query: List<Pair<String, String>>,
        timeoutMillis: Long,
        bankInPath: Boolean = true,
    ): JsonResponse = exchange(config, segments, query, bankInPath) { url, headers ->
        transport.get(url, headers, timeoutMillis)
    }

    private suspend fun exchange(
        config: HindsightMemoryConfig,
        segments: List<String>,
        query: List<Pair<String, String>>,
        bankInPath: Boolean = true,
        send: suspend (url: String, headers: Map<String, String>) -> HindsightHttpResponse,
    ): JsonResponse {
        // Bank listing needs no bank id, so completeness is scoped per endpoint; otherwise the
        // picker would report "not configured" for a server that only lacks a bank choice.
        if (config.baseUrl.isBlank()) {
            return JsonResponse.Unavailable("Hindsight memory is not configured: set a base URL.")
        }
        if (bankInPath && config.bankId.isBlank()) {
            return JsonResponse.Unavailable("Hindsight memory is not configured: set a base URL and a bank id.")
        }
        val url = endpoint(config, segments, query, bankInPath)
            ?: return JsonResponse.Unavailable("Hindsight base URL is invalid: ${config.baseUrl.trim()}")
        val headers = config.apiKey.trim().takeIf(String::isNotEmpty)
            ?.let { mapOf("Authorization" to "Bearer $it") }
            .orEmpty()
        val response = try {
            send(url, headers)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            // The reason travels to the caller inside the Outcome; a log call here would drag
            // android.util.Log into plain JVM unit tests.
            return JsonResponse.Unavailable(
                "Hindsight server is unreachable: ${error.message ?: error::class.java.simpleName}"
            )
        }
        if (response.code !in 200..299) return JsonResponse.Failed(failureMessage(response))
        val json = runCatching { Json.parseToJsonElement(response.body) as? JsonObject }.getOrNull()
            ?: return JsonResponse.Failed("Hindsight returned a non-JSON response.")
        return JsonResponse.Ok(json)
    }

    private fun endpoint(
        config: HindsightMemoryConfig,
        segments: List<String>,
        query: List<Pair<String, String>>,
        bankInPath: Boolean,
    ): String? {
        val base = config.baseUrl.trim().trimEnd('/').takeIf(String::isNotEmpty) ?: return null
        val builder = base.toHttpUrlOrNull()?.newBuilder()?.addPathSegments(API_PREFIX) ?: return null
        if (bankInPath) builder.addPathSegment(config.bankId.trim())
        segments.forEach(builder::addPathSegment)
        query.forEach { (name, value) -> builder.addQueryParameter(name, value) }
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

    private fun JsonObject.bool(key: String): Boolean =
        (this[key] as? JsonPrimitive)?.content == "true"

    private fun tagArray(tags: List<String>) = buildJsonArray { tags.forEach { add(JsonPrimitive(it)) } }

    internal companion object {
        internal const val NO_MATCHING_MEMORIES = "No matching memories."
        private const val NO_MENTAL_MODELS = "No mental models in this bank yet."
        private const val STORED = "Stored in Hindsight memory."
        private const val MAX_ERROR_DETAIL_CHARS = 300
        internal const val RECALL_TIMEOUT_MS = 30_000L
        internal const val RETAIN_TIMEOUT_MS = 60_000L
        internal const val REFLECT_TIMEOUT_MS = 120_000L
        private const val API_PREFIX = "v1/default/banks"
    }
}
