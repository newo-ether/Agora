package com.newoether.agora.util

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.relocation.BringIntoViewModifierNode
import com.newoether.agora.ui.components.FormulaSourceClipboard
import kotlinx.coroutines.flow.first

private class NoOpBringIntoViewNode : Modifier.Node(), BringIntoViewModifierNode {
    override suspend fun bringIntoView(
        childCoordinates: LayoutCoordinates,
        boundsProvider: () -> Rect?
    ) {
        // Swallow the request; do not propagate to parent.
    }
}

private class NoOpBringIntoViewElement : ModifierNodeElement<NoOpBringIntoViewNode>() {
    override fun create(): NoOpBringIntoViewNode = NoOpBringIntoViewNode()
    override fun update(node: NoOpBringIntoViewNode) {}
    override fun InspectorInfo.inspectableProperties() {
        name = "noOpBringIntoView"
    }
    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = System.identityHashCode(this)
}

fun Modifier.noOpBringIntoView(): Modifier = this then NoOpBringIntoViewElement()

/** A lazy list can evict the text node at either end of a drag selection. */
@Composable
internal fun LazyTextSelectionContainer(
    list: LazyListState,
    document: String,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val epoch = remember(list, document) { mutableIntStateOf(0) }
    key(epoch, epoch.intValue) {
        // Observe item identity only while this selection owns focus. Ordinary scrolling
        // keeps its composition, and a selection may span multiple mounted paragraphs.
        // A row can keep its key while the selectable subtree changes type.
        fun identities() = list.layoutInfo.visibleItemsInfo.map { it.key to it.contentType }
        var selectedViewport by remember { mutableStateOf<List<Pair<Any, Any?>>?>(null) }
        selectedViewport?.let { before ->
            LaunchedEffect(before) {
                snapshotFlow { identities() }.first { it != before }
                // Forget the registrar and both drag handles together. A retained handle
                // must never compare a departed selectable against the new order map.
                epoch.intValue++
            }
        }
        NoAutoScrollSelectionContainer(
            modifier = modifier.onFocusChanged { selectedViewport = if (it.isFocused) identities() else null },
            content = content,
        )
    }
}

/**
 * Selection host for content inside a scroll container.
 *
 * Compose owns selection handles at the [SelectionContainer] boundary, so an interceptor placed
 * only on the content below it can be bypassed when selection begins. Keeping the interceptor on
 * the host itself guarantees that selection never repositions the surrounding conversation while
 * preserving normal user-driven scrolling.
 */
@Composable
fun NoAutoScrollSelectionContainer(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val latestContent = rememberUpdatedState(content)
    val movableContent = remember { movableContentOf { latestContent.value() } }
    // Copying from a selection must give the original message text, including line breaks
    // inside formula sources (see FormulaAlternateText.kt).
    val baseClipboard = LocalClipboard.current
    val clipboard = remember(baseClipboard) { FormulaSourceClipboard(baseClipboard) }
    CompositionLocalProvider(LocalClipboard provides clipboard) {
        SelectionContainer(modifier = modifier.noOpBringIntoView()) {
            if (enabled) {
                movableContent()
            } else {
                DisableSelection(content = movableContent)
            }
        }
    }
}
