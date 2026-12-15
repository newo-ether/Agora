package com.newoether.agora.ui.chat.message

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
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
    val active = spec?.activeRange
    val blocks = remember(source, active) { readingBlocks(source, active) }
    LaunchedEffect(source, active) {
        if (active != null) state.scrollToItem(blocks.indexOfFirst { active.first in it }.coerceAtLeast(0))
    }
    NoAutoScrollSelectionContainer(modifier = modifier) {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize().onSizeChanged { onReady() },
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 12.dp, bottom = smoothSheetBottomPadding()),
        ) {
            items(blocks, key = { it.first }) { range ->
                val fragment = source.substring(range)
                val highlight = active?.takeIf { it.first in range }?.let {
                    SearchHighlightSpec(spec.query, it, null, emptyList(), emptyList()) { _, _, _ -> }
                        .forSourceSlice(range.first, fragment.length)
                }
                SearchHighlightedPlainText(
                    fragment, ChatType.userBody.copy(fontSize = 14.sp), MaterialTheme.colorScheme.onSurface, highlight,
                )
            }
        }
    }
}
