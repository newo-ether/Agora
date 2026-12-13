package com.newoether.agora.api.openai

import com.newoether.agora.api.OpenAiResponsesRequest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One policy per generation. Keep implicit history reuse AND mark the reusable developer block,
 * so a different user suffix does not require writing the entire shared prompt again.
 * https://developers.openai.com/api/docs/guides/prompt-caching
 */
internal class ResponsesPromptCaching(private val provider: BaseOpenAiProvider) {
    private var sent = false
    private var rejected = false

    fun prepare(request: OpenAiResponsesRequest): OpenAiResponsesRequest {
        sent = false
        if (rejected || request.promptCacheKey.isNullOrBlank()) return request
        val model = when (provider) {
            is OpenAiProvider, is ChatGptProvider -> request.model
            is CustomOpenAiProvider -> request.model.substringAfterLast('/')
            else -> return request
        }
        if (!modelAtLeast(model, 5, 6)) return request
        sent = true
        return request.copy(
            promptCacheOptions = buildJsonObject { put("mode", "implicit") },
            input = request.input.withDeveloperBreakpoint(),
        )
    }

    // Only a pre-stream field rejection can downgrade this request. Keep the key, tools and tier.
    fun retryWithoutOptions(code: Int, error: String): Boolean {
        if (!sent || rejected || code !in setOf(400, 422)) return false
        if (!error.contains("prompt_cache_options", true) &&
            !error.contains("prompt_cache_breakpoint", true)
        ) return false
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
