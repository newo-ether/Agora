package com.newoether.agora.api.openai

import com.newoether.agora.api.OpenAiChoice
import com.newoether.agora.api.StreamEvent
import com.newoether.agora.model.CitationAnchor
import com.newoether.agora.model.CitationPolicy
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Chat Completions sends progress beside delta, then the canonical steps inside the final delta. */
internal class DeepSeekSearchStream {
    private val answer = StringBuilder()
    private val answerThought = StringBuilder()
    private val actions = mutableMapOf<String, JsonObject>()
    private val finished = mutableSetOf<String>()
    var replay: List<JsonObject> = emptyList()
        private set

    suspend fun accept(choice: OpenAiChoice, emit: suspend (StreamEvent) -> Unit) {
        val delta = choice.delta
        delta?.content?.let(answer::append)
        delta?.reasoningContent?.let(answerThought::append)
        val event = choice.serverToolEvent as? JsonObject
        when (event?.string("type")) {
            "step_reasoning_done" -> answerThought.clear()
            "call_started", "call_completed" -> {
                val call = event["call"] as? JsonObject
                if (call != null) publish(call, event.string("type") == "call_completed", emptyList(), emit)
            }
        }
        val steps = delta?.serverToolCalls as? JsonArray
        if (!steps.isNullOrEmpty()) {
            val calls = steps.filterIsInstance<JsonObject>().flatMap {
                (it["calls"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            }.filter { it.string("type") == "deepseek_web_search" && it.string("id") != null }
            if (calls.isNotEmpty()) {
                replay = listOf(buildJsonObject {
                    put("server_tool_calls", steps)
                    put("reasoning_content", answerThought.toString())
                })
                // A local continuation owns its state on the first client call. Otherwise store
                // it on one hosted segment, separately from the visible arguments and result.
                calls.forEachIndexed { index, call ->
                    val store = index == calls.lastIndex && choice.finishReason != "tool_calls"
                    publish(call, true, if (store) replay else emptyList(), emit)
                }
            }
        }
        val annotations = delta?.annotations as? JsonArray ?: return
        val text = answer.toString()
        annotations.filterIsInstance<JsonObject>().take(CitationPolicy.MAX_SOURCES).forEach { annotation ->
            if (annotation.string("type") != "url_citation") return@forEach
            val source = annotation["url_citation"] as? JsonObject ?: return@forEach
            val citation = CitationPolicy.create(
                provider = "deepseek",
                kind = "url",
                title = source.string("title"),
                url = CitationPolicy.safeHttpUrl(source.string("url")) ?: return@forEach,
                anchors = listOfNotNull(source.anchor(text)),
                answerText = text,
            ) ?: return@forEach
            emit(StreamEvent.CitationUpdate(citation))
        }
    }

    private suspend fun publish(
        call: JsonObject,
        terminal: Boolean,
        state: List<JsonObject>,
        emit: suspend (StreamEvent) -> Unit,
    ) {
        val id = call.string("id") ?: return
        if (id in finished && state.isEmpty()) return
        if (call.string("type") == "deepseek_web_search") {
            actions[id] = call["action"] as? JsonObject ?: return
        }
        val action = actions[id] ?: return
        val failed = call.string("status") == "failed" || call["error"] is JsonObject
        val queries = (action["queries"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val query = queries.joinToString(", ").ifBlank { action.string("url").orEmpty() }
        val arguments = JsonObject(action + ("query" to JsonPrimitive(query)))
        val result = if (!terminal) null else buildJsonObject {
            put("provider", "DeepSeek")
            val sources = call["sources"] as? JsonArray ?: JsonArray(listOfNotNull(call["page"]))
            put("results", JsonArray(sources.filterIsInstance<JsonObject>().mapNotNull { source ->
                val url = CitationPolicy.safeHttpUrl(source.string("url")) ?: return@mapNotNull null
                buildJsonObject {
                    put("url", url)
                    put("title", source.string("title") ?: url)
                    source.string("snippet")?.let { put("snippet", it) }
                }
            }))
            if (failed) put("error", (call["error"] as? JsonObject)?.string("code") ?: "failed")
        }
        if (terminal) finished.add(id)
        emit(StreamEvent.HostedToolCallUpdate(
            streamKey = "deepseek:$id",
            name = "deepseek_search",
            arguments = arguments.toString(),
            result = result?.toString(),
            isError = failed,
            responseOutputItems = state,
        ))
    }

    private fun JsonObject.string(key: String) =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)

    // DeepSeek indexes code points. Compose and CitationPolicy index UTF-16 code units.
    private fun JsonObject.anchor(text: String): CitationAnchor? {
        val start = string("start_index")?.toIntOrNull() ?: return null
        val end = string("end_index")?.toIntOrNull() ?: return null
        if (start < 0 || end <= start || end > text.codePointCount(0, text.length)) return null
        val from = text.offsetByCodePoints(0, start)
        val to = text.offsetByCodePoints(from, end - start)
        return CitationAnchor(from, to, text.substring(from, to))
    }
}
