package com.newoether.agora.ui.chat.message

import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageSegment

/** Capture exactly what the user tapped, before a new payload can occupy the same position. */
internal class SegmentDetailRequest(
    val opened: ChatMessage,
    val indices: List<Int>,
    val listFirst: Boolean,
    val pinned: List<MessageSegment>?,
)

internal fun ChatMessage.segmentDetailRequest(indices: List<Int>, listFirst: Boolean): SegmentDetailRequest {
    val details = detailSegments()
    val rows = indices.mapNotNull(details::getOrNull)
    return SegmentDetailRequest(this, indices, listFirst, rows.takeIf { entries ->
        entries.isNotEmpty() && entries.all { it.remoteSegmentId != null }
    })
}

internal fun ChatMessage.detailSegments(): List<MessageSegment> =
    mergeAdjacentSegments(segments.orEmpty()).filter { it.type != "answer" }

/**
 * A page refresh can insert a tool before the selection or split one assistant bubble.
 * Keep the opened cohort in tap order, including its last valid body during a handoff.
 * Revisions are for fetching updated detail, never for choosing a different item.
 */
internal fun resolvePinnedSegments(
    pinned: List<MessageSegment>,
    latest: List<MessageSegment>,
): List<MessageSegment> {
    val byId = latest.associateBy { it.remoteSegmentId }
    return pinned.map { selected ->
        byId[selected.remoteSegmentId]?.takeIf { it.type == selected.type } ?: selected
    }
}
