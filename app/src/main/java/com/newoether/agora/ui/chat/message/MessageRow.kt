package com.newoether.agora.ui.chat.message

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.unit.dp
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.ui.chat.ConversationSearchMatch
import com.newoether.agora.ui.chat.conversationSearchMatchRanges
import kotlinx.coroutines.flow.StateFlow

/** A row does not observe the whole streaming message or the entire selection set. */
internal data class MessageRowStatus(
    val conversationId: String? = null,
    val streaming: Boolean = false,
    val loading: Boolean = false,
    val stopping: Boolean = false,
    val exiting: Boolean = false,
    val retainedExit: Boolean = false,
    val contextAlpha: Float = 1f,
    val compactActionsEnabled: Boolean = true,
    val compactPreview: StateFlow<String>? = null,
)

internal class MessageRowLayout(
    val outerPadding: PaddingValues = PaddingValues(vertical = 8.dp),
    val includeAssistantOuterSpacing: Boolean = true,
    val navigationHighlight: Boolean = false,
    val animateEntrance: Boolean = false,
    val userBubbleSizeAnimationReady: Boolean = true,
    val onHeightChanged: (Int) -> Unit = {},
    val onLayoutMutationStarted: (String) -> Unit = {},
    val onLayoutMutationSettled: (String) -> Unit = {},
)

internal class MessageDisclosures(
    val registry: SegmentAppearanceRegistry,
    val autoExpansion: GroupedSegmentAutoExpansionController,
    val thoughts: SnapshotStateMap<String, Boolean>,
    val detail: (ChatMessage, List<Int>, Boolean) -> Unit,
)

internal class MessageRowSelection(
    val active: Boolean = false,
    val selected: Boolean = false,
    val toggle: () -> Unit = {},
)

internal class MessageHighlights(
    private val searchQuery: String = "",
    private val activeSearchMatch: ConversationSearchMatch? = null,
    private val onPosition: (String, String, String?, Float) -> Unit = { _, _, _, _ -> },
) {
    fun highlight(displayMessage: ChatMessage) = searchQuery.takeIf { it.isNotBlank() }?.let { query ->
        val active = activeSearchMatch?.takeIf { it.messageId == displayMessage.id }
        val matchRanges = conversationSearchMatchRanges(displayMessage, query)
        val matchKeys = matchRanges.map { range ->
            "${displayMessage.id}:${range.first}:${range.last + 1}"
        }
        SearchHighlightSpec(
            query = query,
            activeRange = active
                ?.takeIf { it.citationSourceId == null }
                ?.let { it.start until it.endExclusive },
            activeKey = active?.key,
            matchKeys = matchKeys,
            sourceRanges = matchRanges,
            onMatchPosition = { key, epoch, y -> onPosition(displayMessage.id, key, epoch, y) },
        )
    }
}
