package com.newoether.agora.ui.chat.message

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.onSizeChanged
import com.newoether.agora.R
import com.newoether.agora.ui.components.smoothSheetBottomPadding
import com.newoether.agora.util.NoAutoScrollSelectionContainer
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
    source: String,
    color: Color,
    spec: SearchHighlightSpec?,
    onSelectText: () -> Unit,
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
            TextButton(onClick = onSelectText, colors = ButtonDefaults.textButtonColors(contentColor = color)) {
                Text(stringResource(R.string.read_full_message))
            }
        }
    }
}

/** Both entry points use the Select Text sheet. Keep each measured paragraph bounded. */
@Composable
internal fun SelectableMessageBody(
    source: String,
    spec: SearchHighlightSpec?,
    state: LazyListState,
    modifier: Modifier,
    onReady: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var query by rememberSaveable(source) { mutableStateOf(spec?.query.orEmpty()) }
    var searching by rememberSaveable(source) { mutableStateOf(query.isNotEmpty()) }
    var hit by rememberSaveable(source) { mutableIntStateOf(spec?.activeRange?.first ?: -1) }
    val active = if (hit >= 0 && query.isNotEmpty()) hit until hit + query.length else null
    val blocks = remember(source, active) { readingBlocks(source, active) }
    LaunchedEffect(hit, query) {
        if (hit >= 0) state.scrollToItem(blocks.indexOfFirst { hit in it }.coerceAtLeast(0))
    }
    Column(modifier) {
        if (blocks.size > 1) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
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
                } else Spacer(Modifier.weight(1f))
                IconButton(onClick = { searching = !searching }) {
                    Icon(if (searching) Icons.Rounded.Close else Icons.Rounded.Search,
                        stringResource(if (searching) R.string.provider_close else R.string.conversation_search))
                }
                IconButton(onClick = { clipboard.setText(AnnotatedString(source)) }) {
                    Icon(Icons.Rounded.ContentCopy, stringResource(R.string.copy))
                }
            }
        }
        NoAutoScrollSelectionContainer(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = state,
                modifier = Modifier.fillMaxSize().onSizeChanged { onReady() },
                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 12.dp, bottom = smoothSheetBottomPadding()),
            ) {
                items(blocks, key = { it.first }) { range ->
                    val fragment = source.substring(range)
                    val highlight = active?.takeIf { it.first in range }?.let {
                        SearchHighlightSpec(query, it, null, emptyList(), emptyList()) { _, _, _ -> }
                            .forSourceSlice(range.first, fragment.length)
                    }
                    SearchHighlightedPlainText(
                        fragment, ChatType.userBody.copy(fontSize = 14.sp), MaterialTheme.colorScheme.onSurface, highlight,
                    )
                }
            }
        }
    }
}
