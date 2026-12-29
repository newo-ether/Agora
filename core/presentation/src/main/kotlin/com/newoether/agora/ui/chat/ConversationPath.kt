package com.newoether.agora.ui.chat

import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageGenerationBoundaryResolver
import com.newoether.agora.model.Participant
import com.newoether.agora.model.isProtocolMessageId
import com.newoether.agora.model.selectedMessageBranch

/** The phone and WebUI share the visible path, including pending guidance and the live tail. */
fun resolveVisibleMessagePath(
    allMessages: List<ChatMessage>,
    streamingMsg: ChatMessage?,
    selectedChildren: Map<String?, String>,
): List<ChatMessage> {
    val rows = if (streamingMsg == null) allMessages
        else allMessages.filterNot { isPendingVisibleIntervention(it, streamingMsg.runId) }
    val branch = checkNotNull(selectedMessageBranch(
        rows, selectedChildren, compareBy(ChatMessage::timestamp), ChatMessage::id, ChatMessage::parentId,
    )) { "Selected message path contains a cycle" }
    val visible = branch.filterNot { it.id.isProtocolMessageId() && it.id != streamingMsg?.id }
    return if (streamingMsg == null) visible else overlayStream(visible, streamingMsg)
}

private fun overlayStream(path: List<ChatMessage>, stream: ChatMessage): List<ChatMessage> {
    val existing = path.indexOfFirst { it.id == stream.id }
    if (existing >= 0) {
        if (path[existing] == stream) return path
        return path.toMutableList().also { it[existing] = stream }
    }
    return if (stream.parentId == path.lastOrNull()?.id) path + stream else path
}

fun applyStreamingMessageToResolvedPath(
    resolvedPath: List<ChatMessage>,
    streamingMessage: ChatMessage?,
): List<ChatMessage> {
    if (streamingMessage == null) return resolvedPath
    val pendingIndex = resolvedPath.indexOfFirst { message ->
        isPendingVisibleIntervention(
            message = message,
            streamingRunId = streamingMessage.runId,
        )
    }
    val eligiblePath = if (pendingIndex >= 0) resolvedPath.take(pendingIndex) else resolvedPath
    return overlayStream(eligiblePath, streamingMessage)
}

/**
 * Only a real user intervention can be queue-only while a Pass is streaming. Tool-result rows
 * also use Participant.USER and consumedAtPass=null, but they remain durable protocol edges.
 */
private fun isPendingVisibleIntervention(
    message: ChatMessage,
    streamingRunId: String?,
): Boolean =
    message.participant == Participant.USER &&
        !message.id.isProtocolMessageId() &&
        !streamingRunId.isNullOrBlank() &&
        message.runId == streamingRunId &&
        message.consumedAtPass == null

/**
 * Freezes the nearest real USER ancestor before a destructive subtree mutation.
 *
 * Tool/result protocol rows can also use Participant.USER, so they are traversed but never selected
 * as a visible scroll destination. The visited set makes corrupted legacy cycles fail closed.
 */
internal fun nearestUserAncestorId(
    messages: List<ChatMessage>,
    messageId: String,
): String? {
    val byId = messages.distinctBy(ChatMessage::id).associateBy(ChatMessage::id)
    var parentId = byId[messageId]?.parentId
    val visited = hashSetOf<String>()
    while (parentId != null && visited.add(parentId)) {
        val parent = byId[parentId] ?: return null
        if (MessageGenerationBoundaryResolver.isRealUser(parent)) return parent.id
        parentId = parent.parentId
    }
    return null
}

/**
 * Chooses the covered jump-cut destination after deleting a structural message subtree.
 *
 * A real USER message is one edit branch among siblings. If another sibling survives, keep the
 * viewport at that branch level; only deleting the last sibling may fall back to the nearest real
 * USER ancestor. Other message types retain the historical nearest-USER-ancestor behavior.
 */
fun deleteSettlementTargetMessageId(
    messagesBeforeDelete: List<ChatMessage>,
    deletedRootMessageId: String,
    remainingPath: List<ChatMessage>,
): String? {
    val deletedRoot = messagesBeforeDelete.firstOrNull { it.id == deletedRootMessageId }
    if (deletedRoot?.isRealUserMessage() == true) {
        remainingPath.firstOrNull { message ->
            message.isRealUserMessage() && message.parentId == deletedRoot.parentId
        }?.let { survivingSibling ->
            return survivingSibling.id
        }
    }

    return nearestUserAncestorId(messagesBeforeDelete, deletedRootMessageId)
        ?.takeIf { ancestorId -> remainingPath.any { it.id == ancestorId } }
        ?: remainingPath.firstOrNull(ChatMessage::isRealUserMessage)?.id
}

private fun ChatMessage.isRealUserMessage(): Boolean =
    MessageGenerationBoundaryResolver.isRealUser(this)
