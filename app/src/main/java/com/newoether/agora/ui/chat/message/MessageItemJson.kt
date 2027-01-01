package com.newoether.agora.ui.chat.message

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.model.MessagePersistenceGuard
import com.newoether.agora.ui.theme.ChatType
import com.newoether.agora.util.NoAutoScrollSelectionContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class JsonRenderSnapshot(
    val source: String,
    val document: StreamingJsonDocument,
)

/**
 * MCP and other protocols may emit the same structured value both as compatibility text and as
 * structured output. Collapse only adjacent, complete, structurally equal top-level documents;
 * distinct values and any value still streaming are always retained.
 */
internal fun visibleJsonRoots(
    roots: List<StreamingJsonNode>,
): List<StreamingJsonNode> = buildList {
    roots.forEach { root ->
        val duplicate = root.complete &&
            lastOrNull()?.complete == true &&
            lastOrNull() == root
        if (!duplicate) add(root)
    }
}

@Composable
private fun JsonLabelPill(label: String, color: Color) {
    val style = ChatType.meta
    // A wrapped key keeps a one-line pill radius so the corners never trim its first line.
    val radius = with(LocalDensity.current) { style.lineHeight.toDp() / 2 + 2.dp }
    Surface(
        shape = RoundedCornerShape(radius),
        color = MaterialTheme.colorScheme.surfaceContainerHighest
    ) {
        Text(
            text = label,
            style = style,
            color = color,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

internal val StreamingJsonNode.emptyContainerLiteral: String?
    get() = when {
        !complete -> null
        this is StreamingJsonArray && values.isEmpty() -> "[]"
        this is StreamingJsonObject && entries.isEmpty() -> "{}"
        else -> null
    }

@Composable
private fun JsonNodeView(node: StreamingJsonNode, depth: Int = 0) {
    if (node.emptyContainerLiteral != null || node is StreamingJsonScalar) {
        JsonValue(node)
        return
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        when (node) {
            is StreamingJsonObject -> node.entries.forEachIndexed { index, entry ->
                key(index, entry.key) {
                    if (entry.key.isNotEmpty() || entry.keyComplete) {
                        JsonEntry(entry.key, entry.value, depth, arrayIndex = false)
                    }
                }
            }
            is StreamingJsonArray -> node.values.forEachIndexed { index, item ->
                key(index) { JsonEntry((index + 1).toString(), item, depth, arrayIndex = true) }
            }
            is StreamingJsonScalar -> Unit
        }
    }
}

@Composable
private fun JsonValue(value: StreamingJsonNode) {
    if (value is StreamingJsonScalar) {
        JsonScalarView(value)
    } else {
        Text(
            text = when {
                value.emptyContainerLiteral != null -> stringResource(R.string.tool_json_empty_container)
                value is StreamingJsonObject -> "{…}"
                else -> "[…]"
            },
            style = ChatType.thoughtBody,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun JsonEntry(label: String, value: StreamingJsonNode?, depth: Int, arrayIndex: Boolean) {
    val multiline = value is StreamingJsonScalar && ('\n' in value.content || '\r' in value.content)
    Layout(
        modifier = Modifier.fillMaxWidth().padding(vertical = if (arrayIndex) 2.dp else 1.dp),
        content = {
            val colors = MaterialTheme.colorScheme
            JsonLabelPill(label, if (arrayIndex) colors.onSurfaceVariant else colors.primary)
            if (value != null) JsonValue(value)
        },
    ) { children, constraints ->
        // Only the row itself is indented. All descendant rows still measure against the
        // original detail width, including children of numbered array elements.
        val inset = if (constraints.hasBoundedWidth) {
            minOf(depth * 8.dp.roundToPx(), constraints.maxWidth / 5)
        } else 0
        val available = constraints.maxWidth - inset
        val loose = constraints.copy(minWidth = 0, minHeight = 0, maxWidth = available)
        val chip = children.first().measure(loose)
        val body = children.getOrNull(1)?.measure(loose)
        val gap = 8.dp.roundToPx()
        val stacked = body != null && (multiline || chip.width + gap + body.width > available)
        val bodyX = if (stacked) 0 else chip.width + gap
        val bodyY = if (stacked) chip.height + 2.dp.roundToPx() else 0
        val height = maxOf(chip.height, bodyY + (body?.height ?: 0))
        val width = maxOf(chip.width, body?.let { bodyX + it.width } ?: 0)
        layout(constraints.constrainWidth(inset + width), constraints.constrainHeight(height)) {
            chip.placeRelative(inset, 0)
            body?.placeRelative(inset + bodyX, bodyY)
        }
    }
    if (value != null && value !is StreamingJsonScalar && value.emptyContainerLiteral == null) {
        JsonNodeView(value, depth + 1)
    }
}

@Composable
private fun JsonScalarView(scalar: StreamingJsonScalar) {
    val color = when {
        scalar.kind == StreamingJsonScalarKind.STRING -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.tertiary
    }
    val style = if (scalar.kind == StreamingJsonScalarKind.STRING) {
        ChatType.thoughtBody
    } else {
        ChatType.thoughtCodeLarge
    }
    Text(
        text = if (
            scalar.kind == StreamingJsonScalarKind.NULL &&
            scalar.complete
        ) {
            "—"
        } else {
            scalar.content
        },
        style = style,
        color = color,
    )
}

internal const val FiloPreviewTruncationMarker =
    "\n[Filo preview truncated; full output remains in Codex.]"

internal fun persistenceAwareJsonSource(text: String): String =
    text.removeSuffix(MessagePersistenceGuard.TRUNCATION_MARKER)
        .removeSuffix(FiloPreviewTruncationMarker)

@Composable
internal fun JsonOrPlainView(text: String) {
    val jsonSource = persistenceAwareJsonSource(text)
    val persistenceTruncated = jsonSource.length != text.length
    var parsed by remember { mutableStateOf<JsonRenderSnapshot?>(null) }
    LaunchedEffect(text, jsonSource) {
        val document = withContext(Dispatchers.Default) {
            StreamingJsonParser.parse(jsonSource)
        }
        parsed = JsonRenderSnapshot(source = text, document = document)
    }

    val snapshot = parsed
    val canRetainPreviousTree =
        snapshot != null && text.startsWith(snapshot.source)
    val document = snapshot
        ?.takeIf { it.source == text || canRetainPreviousTree }
        ?.document
    val visibleRoots = remember(document) {
        visibleJsonRoots(document?.roots.orEmpty())
    }
    when {
        document?.status != StreamingJsonStatus.INVALID &&
            (visibleRoots.isNotEmpty() || persistenceTruncated) -> {
            NoAutoScrollSelectionContainer {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    visibleRoots.forEachIndexed { index, root ->
                        key("json-root:$index") {
                            JsonNodeView(root)
                        }
                    }
                    if (persistenceTruncated) {
                        Text(
                            text = text.substring(jsonSource.length).trimStart(),
                            style = ChatType.meta,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        document?.status == StreamingJsonStatus.INVALID -> {
            NoAutoScrollSelectionContainer {
                Text(
                    text = text,
                    style = ChatType.thoughtCodeLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        else -> {
            // Parsing starts off-main. Reserve a tiny stable slot instead of synchronously laying
            // out a potentially huge raw argument string on the UI thread for a single frame.
            Spacer(Modifier.height(1.dp))
        }
    }
}
