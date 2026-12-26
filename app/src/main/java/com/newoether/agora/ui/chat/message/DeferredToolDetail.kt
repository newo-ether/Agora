package com.newoether.agora.ui.chat.message

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.model.MessageSegment
import kotlinx.coroutines.CancellationException

internal val LocalToolDetailLoader = staticCompositionLocalOf<(suspend (MessageSegment) -> MessageSegment)?> { null }

@Composable
internal fun ToolDetailContent(segment: MessageSegment, onMediaClick: (List<String>, Int) -> Unit) {
    val load = LocalToolDetailLoader.current
    if (segment.remoteDetailRevision == null || load == null) {
        PresentedToolDetail(segment, onMediaClick)
        return
    }
    key(segment.toolCallId, segment.remoteDetailRevision) {
        var detail by remember { mutableStateOf<MessageSegment?>(null) }
        var failed by remember { mutableStateOf(false) }
        var attempt by remember { mutableIntStateOf(0) }
        LaunchedEffect(attempt) {
            failed = false
            try { detail = load(segment) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
        }
        if (failed) TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.retry)) }
        else if (detail == null) LinearProgressIndicator()
        PresentedToolDetail(detail ?: segment, onMediaClick)
    }
}

@Composable
private fun PresentedToolDetail(segment: MessageSegment, onMediaClick: (List<String>, Int) -> Unit) {
    val html = remember(segment.toolName, segment.toolResult) {
        if (segment.remoteToolSource != "filo" || segment.toolName?.contains("visualiz", true) != true) null
        else visualizationHtml(segment.toolResult.orEmpty())
    }
    if (html == null) ResolvedToolDetailContent(segment, onMediaClick)
    else HtmlPreviewCodeContent(html, "html", eligible = true, searching = false) {
        ResolvedToolDetailContent(segment, onMediaClick)
    }
}

internal fun visualizationHtml(value: String): String? {
    if (value.length !in 6..393216) return null
    fun document(text: String) = text.trim().takeIf { it.startsWith("<!doctype html", true) || it.startsWith("<html", true) }
    document(value)?.let { return it }
    val json = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(value) }.getOrNull() ?: return null
    fun find(node: kotlinx.serialization.json.JsonElement, depth: Int): String? {
        if (depth > 4) return null
        return when (node) {
            is kotlinx.serialization.json.JsonPrimitive -> document(node.content)
            is kotlinx.serialization.json.JsonObject -> listOf("html", "text", "content", "output", "result")
                .firstNotNullOfOrNull { key -> node[key]?.let { find(it, depth + 1) } }
            is kotlinx.serialization.json.JsonArray -> node.take(16).firstNotNullOfOrNull { find(it, depth + 1) }
        }
    }
    return find(json, 0)
}
