package com.newoether.agora.diagnostics

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Summary export only. Compare adjacent Responses requests without publishing keys or input. */
internal class PromptCacheComparison {
    private data class Request(
        val context: DiagnosticRequestContext,
        val key: String?,
        val sessionId: String?,
        val input: JsonArray,
        val controls: JsonObject,
    )

    private var previous: Request? = null

    fun describe(event: DiagnosticEvent): String {
        val context = event.context
        if (context.requestKind !in setOf("chat", "tool_continuation")) return ""
        return when (val payload = event.payload) {
            is DiagnosticEventPayload.HttpRequest -> compare(context, payload)
            is DiagnosticEventPayload.WireLine -> {
                val request = previous ?: return ""
                if (request.context.requestId == null || request.context.requestId != context.requestId ||
                    payload.line.truncated || !payload.line.value.contains("response.completed")
                ) return ""
                val data = parse(payload.line.value.removePrefix("data:").trim()) ?: return ""
                if (data["type"] != JsonPrimitive("response.completed")) return ""
                val response = data["response"] as? JsonObject ?: return ""
                val key = response.cacheKey() ?: return ""
                if (request.key == null) "" else " responseKeyMatchesRequest=" + (request.key == key)
            }
            else -> ""
        }
    }

    private fun compare(context: DiagnosticRequestContext, request: DiagnosticEventPayload.HttpRequest): String {
        val body = request.body
        val prior = previous
        previous = null
        if (body.truncated || context.conversationIdHash == null) return ""
        val json = parse(body.value) ?: return ""
        val input = json["input"] as? JsonArray ?: return ""
        val controls = JsonObject(json - "input" - "prompt_cache_key")
        val key = json.cacheKey()
        val sessionId = request.headers.entries.firstOrNull { it.key.equals("session-id", ignoreCase = true) }
            ?.value?.takeIf(String::isNotBlank)
        previous = Request(context, key, sessionId, input, controls)
        return buildString {
            append(" cacheKeyPresent=" + (key != null))
            append(" sessionIdPresent=" + (sessionId != null))
            if (sessionId != null && key != null) append(" sessionIdMatchesCacheKey=" + (sessionId == key))
            if (prior == null || prior.context.conversationIdHash != context.conversationIdHash ||
                prior.context.provider != context.provider || prior.context.model != context.model
            ) return@buildString
            if (key != null && prior.key != null) append(" cacheKeyStable=" + (prior.key == key))
            if (sessionId != null && prior.sessionId != null) append(" sessionIdStable=" + (prior.sessionId == sessionId))
            append(" controlsStable=" + (prior.controls == controls))
            val changed = prior.input.indices.firstOrNull { input.getOrNull(it) != prior.input[it] }
            append(" inputPrefixStable=" + (changed == null))
            if (changed != null) append(" firstChangedInput=$changed")
        }
    }

    private fun parse(text: String) = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()

    private fun JsonObject.cacheKey() = (this["prompt_cache_key"] as? JsonPrimitive)
        ?.takeIf { it.isString && it.content.isNotBlank() }?.content
}
