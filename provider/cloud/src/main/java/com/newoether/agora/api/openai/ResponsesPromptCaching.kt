package com.newoether.agora.api.openai

import com.newoether.agora.api.OpenAiResponsesRequest
import com.newoether.agora.api.parseProviderHttpErrorBody
import okio.ByteString.Companion.encodeUtf8
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// The ChatGPT subscription endpoint accepts a stable cache key for Astra but rejects options.
private val accountKeyOnly = Regex("""gpt-6[.-]3-astra(?:-\d{4}-\d{2}-\d{2})?""", RegexOption.IGNORE_CASE)
private val markerRejection = Regex(
    """unsupported|not supported|unknown (?:field|parameter)|unrecognized|not permitted|extra_forbidden""",
    RegexOption.IGNORE_CASE,
)

private val recentRejections = CacheMarkerRejections()

/** Process-local negative capability cache. Store neither endpoint credentials nor chat IDs. */
internal class CacheMarkerRejections(private val now: () -> Long = System::nanoTime) {
    private val entries = linkedMapOf<String, Long>()

    @Synchronized fun rejects(scope: String): Boolean {
        val start = entries[scope] ?: return false
        if (now() - start < TimeUnit.HOURS.toNanos(6)) return true
        entries.remove(scope)
        return false
    }

    @Synchronized fun record(scope: String) {
        entries.remove(scope)
        entries[scope] = now()
        if (entries.size > 128) entries.remove(entries.keys.first())
    }
}

internal class ResponsesPromptCaching(
    private val provider: BaseOpenAiProvider,
    private val rejections: CacheMarkerRejections = recentRejections,
) {
    private var sentScope: String? = null
    private var rejected = false

    fun prepare(
        request: OpenAiResponsesRequest,
        endpoint: String = provider.defaultBaseUrl,
    ): OpenAiResponsesRequest {
        sentScope = null
        if (rejected || request.promptCacheKey.isNullOrBlank()) return request
        val model = when (provider) {
            is OpenAiProvider, is ChatGptProvider -> request.model
            is CustomOpenAiProvider -> request.model.substringAfterLast('/')
            else -> return request
        }
        if (!modelAtLeast(model, 5, 6)) return request
        if (provider is ChatGptProvider && accountKeyOnly.matches(model)) return request
        val identity = "${provider.javaClass.name}\n${provider.name}\n$endpoint\n${request.model}"
        val scope = identity.encodeUtf8().sha256().hex()
        if (rejections.rejects(scope)) return request
        sentScope = scope
        return request.copy(
            promptCacheOptions = buildJsonObject { put("mode", "implicit") },
            input = request.input.withDeveloperBreakpoint(),
        )
    }

    // Only a pre-stream field rejection can downgrade this request. Keep the key, tools and tier.
    fun retryWithoutOptions(code: Int, error: String): Boolean {
        val scope = sentScope ?: return false
        if (rejected || (code != 400 && code != 422)) return false
        val detail = parseProviderHttpErrorBody(error) ?: return false
        if (!detail.message.contains("prompt_cache_options", true) &&
            !detail.message.contains("prompt_cache_breakpoint", true)
        ) return false
        if (!markerRejection.containsMatchIn(detail.message) && detail.code != "unsupported_parameter") return false
        rejections.record(scope)
        rejected = true
        return true
    }
}

private fun List<JsonObject>.withDeveloperBreakpoint(): List<JsonObject> {
    val index = indexOfFirst { it["role"] != JsonPrimitive("developer") }
        .let { if (it < 0) lastIndex else it - 1 }
    val message = getOrNull(index) ?: return this
    val content = message["content"] as? JsonArray ?: return this
    val last = content.lastOrNull() as? JsonObject ?: return this
    if (last["type"] != JsonPrimitive("input_text") ||
        (last["text"] as? JsonPrimitive)?.content.isNullOrBlank()
    ) return this
    val marker = buildJsonObject { put("mode", "explicit") }
    val marked = JsonObject(last + ("prompt_cache_breakpoint" to marker))
    val parts = JsonArray(content.dropLast(1) + marked)
    return toMutableList().apply {
        this[index] = JsonObject(message + ("content" to parts))
    }
}
