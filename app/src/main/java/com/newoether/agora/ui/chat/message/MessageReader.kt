package com.newoether.agora.ui.chat.message

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.newoether.agora.R
import com.newoether.agora.ui.components.DialogWindowEdgeToEdge
import com.newoether.agora.ui.theme.ChatType

// Bound even an unbroken line or a paste made entirely of line breaks.
internal fun readingBlocks(text: String, focus: IntRange? = null): List<IntRange> = buildList {
    var start = 0
    while (start < text.length) {
        var end = start
        var lines = 0
        var breakAt = start
        while (end < text.length && end - start < 480 && lines < 14) {
            val c = text[end++]
            if (c == '\n') {
                lines++
                breakAt = end
            }
        }
        if (end < text.length && breakAt > start + 120) end = breakAt
        if (focus != null && focus.first in (start + 1) until end && focus.last >= end) end = focus.first
        if (end < text.length && text[end].isLowSurrogate() && text[end - 1].isHighSurrogate()) end++
        if (end < text.length && text[end] == '\n' && text[end - 1] == '\r') end++
        add(start until end)
        start = end
    }
}

@Composable
internal fun BoundedMessageBody(
    id: String,
    source: String,
    color: Color,
    spec: SearchHighlightSpec?,
    ordinary: @Composable () -> Unit,
) {
    if (source.length < 24 && '\n' !in source) return ordinary()
    BoxWithConstraints {
        val measurer = rememberTextMeasurer()
        val screen = LocalConfiguration.current.screenHeightDp
        val style = ChatType.userBody
        val width = constraints.maxWidth
        val maxHeightPx = with(LocalDensity.current) { (screen * 2).dp.roundToPx().coerceIn(1, 4096) }
        val large = remember(measurer, source, width, screen, style) {
            source.length > 8192 || measurer.measure(
                source, style,
                constraints = Constraints(maxWidth = width, maxHeight = maxHeightPx),
                maxLines = 100,
            ).hasVisualOverflow
        }
        if (!large) {
            ordinary()
            return@BoxWithConstraints
        }
        var open by rememberSaveable(id) { mutableStateOf(false) }
        val active = spec?.activeRange
        val blocks = remember(source, active) { readingBlocks(source, active) }
        val index = blocks.indexOfFirst { (active?.first ?: -1) in it }.coerceAtLeast(0)
        val range = blocks[index]
        val excerpt = source.substring(range)
        Column {
            SearchHighlightedPlainText(
                text = excerpt,
                style = style,
                color = color,
                spec = spec?.forSourceSlice(range.first, excerpt.length),
                modifier = Modifier.heightIn(max = 320.dp),
            )
            TextButton(onClick = { open = true }, colors = ButtonDefaults.textButtonColors(contentColor = color)) {
                Text(stringResource(R.string.read_full_message))
            }
        }
        if (open) MessageReader(source, spec) { open = false }
    }
}

@Composable
private fun MessageReader(source: String, spec: SearchHighlightSpec?, close: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    var query by rememberSaveable { mutableStateOf(spec?.query.orEmpty()) }
    var searching by rememberSaveable { mutableStateOf(query.isNotEmpty()) }
    var hit by rememberSaveable { mutableIntStateOf(spec?.activeRange?.first ?: -1) }
    val active = if (hit >= 0 && query.isNotEmpty()) hit until hit + query.length else null
    val blocks = remember(source, active) { readingBlocks(source, active) }
    val state = rememberLazyListState()
    LaunchedEffect(hit) {
        if (hit >= 0) state.scrollToItem(blocks.indexOfFirst { hit in it }.coerceAtLeast(0))
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        DialogWindowEdgeToEdge()
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = close) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back)) }
                    if (searching) {
                        OutlinedTextField(
                            value = query, singleLine = true, modifier = Modifier.weight(1f),
                            onValueChange = {
                                query = it
                                hit = if (it.isEmpty()) -1 else source.indexOf(it, ignoreCase = true)
                            },
                            isError = query.isNotEmpty() && hit < 0,
                        )
                        IconButton(enabled = hit >= 0, onClick = {
                            hit = source.indexOf(query, hit + 1, ignoreCase = true).takeIf { it >= 0 }
                                ?: source.indexOf(query, ignoreCase = true)
                        }) { Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.conversation_search)) }
                    } else {
                        Text(stringResource(R.string.read_full_message), modifier = Modifier.weight(1f))
                    }
                    IconButton(onClick = { searching = !searching }) {
                        Icon(if (searching) Icons.Rounded.Close else Icons.Rounded.Search, stringResource(R.string.conversation_search))
                    }
                    IconButton(onClick = { clipboard.setText(AnnotatedString(source)) }) {
                        Icon(Icons.Rounded.ContentCopy, stringResource(R.string.copy))
                    }
                }
                SelectionContainer {
                    LazyColumn(state = state, contentPadding = PaddingValues(12.dp)) {
                        items(blocks, key = { it.first }) { range ->
                            val fragment = source.substring(range)
                            val highlight = active?.takeIf { it.first in range }?.let {
                                SearchHighlightSpec(query, it, null, emptyList(), emptyList()) { _, _, _ -> }
                                    .forSourceSlice(range.first, fragment.length)
                            }
                            SearchHighlightedPlainText(fragment, ChatType.userBody, MaterialTheme.colorScheme.onSurface, highlight)
                        }
                    }
                }
            }
        }
    }
}
