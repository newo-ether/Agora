package com.newoether.agora.ui.chat.message

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.model.MessageSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal val LocalToolDetailLoader = staticCompositionLocalOf<(suspend (MessageSegment) -> MessageSegment)?> { null }

@Composable
internal fun ToolDetailContent(segment: MessageSegment, onMediaClick: (List<String>, Int) -> Unit) {
    val load = LocalToolDetailLoader.current
    if (load == null || segment.toolCallId == null) {
        PresentedToolDetail(segment, onMediaClick)
        return
    }
    // A revision invalidates the request, not the sheet. Replacing a long body
    // with a short preview, even for one measure, clamps its scroll offset to zero.
    key(load, segment.remoteSegmentId, segment.toolCallId, segment.toolName) {
        var detail by remember { mutableStateOf<MessageSegment?>(null) }
        val revision = segment.remoteDetailRevision
        if (revision == null) {
            SideEffect { detail = segment }
        } else {
            var failed by remember(revision) { mutableStateOf(false) }
            var attempt by remember(revision) { mutableIntStateOf(0) }
            LaunchedEffect(revision, attempt) {
                failed = false
                try {
                    val fresh = load(segment)
                    currentCoroutineContext().ensureActive()
                    detail = fresh
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    failed = true
                }
            }
            if (failed) TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.retry)) }
            else if (detail == null) LinearProgressIndicator()
        }
        PresentedToolDetail(if (revision == null) segment else detail ?: segment, onMediaClick)
    }
}

@Composable
private fun PresentedToolDetail(segment: MessageSegment, onMediaClick: (List<String>, Int) -> Unit) {
    val html = remember(segment.toolName, segment.toolResult) {
        if (segment.remoteToolSource == null || segment.toolName?.contains("visualiz", true) != true) null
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
