package com.newoether.agora.ui.chat

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageGenerationBoundaryResolver
import kotlinx.coroutines.Job
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class RailPhase { Hidden, Drag, Coast, Hold, Seek }

internal fun LazyListState.canNavigateToTop(thresholdPx: Int): Boolean {
    if (!canScrollBackward) return false
    val layout = layoutInfo
    val first = layout.visibleItemsInfo.firstOrNull() ?: return false
    if (first.index != 0) return true
    val start = layout.viewportStartOffset + layout.beforeContentPadding
    return start - first.offset >= thresholdPx
}

internal fun LazyListState.canNavigateToBottom(thresholdPx: Int, sentinelPx: Int): Boolean {
    if (!canScrollForward) return false
    val snapshot = absoluteBottomLayoutSnapshot(layoutInfo, canScrollForward)
    if (snapshot.lastVisibleIndex == null) return false
    // The 1 dp end marker can still be offscreen when the last turn is within the threshold.
    val remaining = snapshot.estimatedRemainingDistancePx(sentinelPx.toFloat()) ?: return true
    return remaining >= thresholdPx
}


internal fun List<ChatMessage>.adjacentUser(from: Int, direction: Int): ChatMessage? {
    require(direction == 1 || direction == -1)
    if (from !in indices) return null
    var i = from + direction
    while (i in indices) {
        if (MessageGenerationBoundaryResolver.isRealUser(this[i])) return this[i]
        i += direction
    }
    return null
}

internal class MessageNavigation {
    var indexOpen by mutableStateOf(false)
    var phase by mutableStateOf(RailPhase.Hidden)
    var destination by mutableStateOf<String?>(null)
    var focus by mutableStateOf<String?>(null)
    // Mark the destination before the first seek frame, even when it hydrates mid-scroll.
    var settledFlash by mutableStateOf<String?>(null)
    val flash get() = destination ?: settledFlash
    var job: Job? = null
    val seeking get() = phase == RailPhase.Seek || destination != null
    val visible get() = phase != RailPhase.Hidden
    var turns by mutableStateOf(emptyList<MessageListTurn>())
    private val offsets = mutableMapOf<String, Int>()
    private val ready = mutableSetOf<String>()

    fun reset() {
        job?.cancel()
        phase = RailPhase.Hidden
        focus = null
        settledFlash = null
        destination = null
    }

    @Composable
    fun placement(id: String, hydrated: Boolean): Modifier {
        DisposableEffect(id) { onDispose { offsets.remove(id) } }
        DisposableEffect(id, hydrated) {
            if (hydrated) ready.add(id)
            onDispose {
                ready.remove(id)
            }
        }
        return Modifier.onPlaced { offsets[id] = it.positionInParent().y.roundToInt() }
    }

    fun current(list: LazyListState, rows: List<ChatMessage>): Int {
        val selected = destination ?: focus
        if (selected != null) {
            val i = rows.indexOfFirst { it.id == selected }
            if (i >= 0) return i
        }
        if (!list.canScrollForward) return rows.lastIndex
        val visible = list.layoutInfo.visibleItemsInfo
        val item = visible.firstOrNull { it.offset + it.size > 0 } ?: return 0
        val turn = turns.getOrNull(item.index) ?: return rows.lastIndex
        val id = turn.messages.lastOrNull { (offsets[it.id] ?: Int.MAX_VALUE) <= 1 - item.offset }?.id
            ?: turn.messages.firstOrNull()?.id
        return rows.indexOfFirst { it.id == id }.coerceAtLeast(0)
    }

    suspend fun seek(list: LazyListState, id: String, animate: Boolean, minimumStep: Float): Boolean {
        var source: List<MessageListTurn>? = null
        var index = -1
        fun target(): Int {
            if (source !== turns) {
                source = turns
                index = turns.indexOfFirst { turn -> turn.messages.any { it.id == id } }
            }
            return index
        }
        if (target() < 0) return false
        if (!animate) {
            list.scrollToItem(index)
            repeat(50) {
                withFrameNanos { }
                if (target() < 0) return false
                val offset = offsets[id]
                if (offset != null && id in ready) {
                    list.scrollToItem(index, offset)
                    return true
                }
            }
            return false
        }
        // The first layout may still be a stub. Retarget the in-turn offset after hydration.
        val reached = list.smoothSeekToItem(
            targetIndex = { target().also { if (it < 0) throw kotlinx.coroutines.CancellationException() } },
            targetErrorPx = { item ->
                val error = item.offset + (offsets[id] ?: 0)
                when {
                    error > 0 && !list.canScrollForward -> 0f
                    error < 0 && !list.canScrollBackward -> 0f
                    else -> error.toFloat()
                }
            },
            estimatedErrorPx = {
                val visible = list.layoutInfo.visibleItemsInfo
                val mean = visible.sumOf { it.size.toLong() }.toFloat() / visible.size.coerceAtLeast(1)
                abs(target() - list.firstVisibleItemIndex) * mean
            },
            exactTargetReady = { id in offsets && id in ready },
            minimumStepPx = minimumStep,
        )
        return reached && id in offsets
    }
}
