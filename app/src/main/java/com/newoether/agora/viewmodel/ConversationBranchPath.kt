package com.newoether.agora.viewmodel

import com.newoether.agora.data.local.MessageContextTopology
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.local.RunEntity
import com.newoether.agora.model.isProtocolMessageId
import com.newoether.agora.model.selectedMessageBranch

/**
 * A deterministic snapshot of the branch that is actually visible in the conversation UI.
 *
 * The message tree remains the visual source of truth. Run ancestry is then closed explicitly so
 * persistence operations can never detach a selected Run from one of its parents.
 */
internal data class ConversationBranchPath(
    /** The exact root-to-leaf traversal chosen from the persisted message graph. */
    val selectedPathMessages: List<MessageEntity>,
    /** [selectedPathMessages] plus protocol side-chain rows needed for provider-valid history. */
    val structuralMessages: List<MessageEntity>,
    val visibleMessages: List<MessageEntity>,
    val runIds: List<String>,
)

internal data class ConversationBranchTopology(
    val selectedPathMessages: List<MessageContextTopology>,
    val structuralMessages: List<MessageContextTopology>,
    val visibleMessages: List<MessageContextTopology>,
    val runIds: List<String>,
)

internal fun resolveConversationBranchPath(
    messages: List<MessageEntity>,
    runs: List<RunEntity>,
    selectedChildren: Map<String?, String>,
    throughMessageId: String? = null,
): ConversationBranchPath? {
    if (messages.isEmpty()) {
        return ConversationBranchPath(emptyList(), emptyList(), emptyList(), emptyList())
    }

    val structuralPath = selectedMessageBranch(
        messages, selectedChildren, compareBy<MessageEntity> { it.timestamp }.thenBy { it.id },
        MessageEntity::id, MessageEntity::parentId,
    ) ?: return null
    val visiblePath = structuralPath.filterNot { it.isSynthetic() }
    val endMessage = throughMessageId?.let { messageId ->
        visiblePath.firstOrNull { it.id == messageId } ?: return null
    }
    val structuralEndIndex = endMessage?.let { message ->
        structuralPath.indexOfFirst { it.id == message.id }
    } ?: structuralPath.lastIndex
    val selectedStructuralPath = structuralPath.take(structuralEndIndex + 1)

    val runsById = runs.associateBy { it.id }
    val orderedRunIds = linkedSetOf<String>()
    val visiting = mutableSetOf<String>()

    fun includeRunWithAncestors(runId: String): Boolean {
        if (runId in orderedRunIds) return true
        if (!visiting.add(runId)) return false
        val run = runsById[runId] ?: return false
        val parentIncluded = run.parentRunId?.let(::includeRunWithAncestors) ?: true
        visiting.remove(runId)
        if (!parentIncluded) return false
        orderedRunIds += runId
        return true
    }

    for (message in selectedStructuralPath) {
        if (!includeRunWithAncestors(message.runId)) return null
    }

    val includedRunIds = orderedRunIds.toSet()
    val includedMessages = linkedMapOf<String, MessageEntity>()
    selectedStructuralPath.forEach { includedMessages[it.id] = it }

    // Tool calls are persisted as protocol side chains. A parallel call has one tool_ parent and
    // multiple result_ siblings, while the visible branch can select only one sibling to continue
    // traversal. Close the selected path over every synthetic descendant so fork/share never
    // silently drops another result from the same provider turn.
    val protocolChildren = messages
        .asSequence()
        .filter { it.isSynthetic() && it.runId in includedRunIds }
        .groupBy { it.parentId }
    fun includeProtocolDescendants(parentId: String) {
        protocolChildren[parentId]
            .orEmpty()
            .sortedWith(messageOrder)
            .forEach { child ->
                if (includedMessages.putIfAbsent(child.id, child) == null) {
                    includeProtocolDescendants(child.id)
                }
            }
    }
    selectedStructuralPath.forEach { includeProtocolDescendants(it.id) }
    val selectedStructuralIds = selectedStructuralPath.mapTo(mutableSetOf()) { it.id }

    return ConversationBranchPath(
        selectedPathMessages = selectedStructuralPath,
        // Keep the selected path first. Callers use that order to reproduce explicit branch
        // selections; protocol siblings are appended deterministically for persistence.
        structuralMessages = selectedStructuralPath +
            includedMessages.values
                .asSequence()
                .filter { it.id !in selectedStructuralIds }
                .sortedWith(
                    compareBy<MessageEntity> {
                        orderedRunIds.indexOf(it.runId).let { index ->
                            if (index >= 0) index else Int.MAX_VALUE
                        }
                    }.then(messageOrder)
                )
                .toList(),
        visibleMessages = selectedStructuralPath.filterNot { it.isSynthetic() },
        runIds = orderedRunIds.toList(),
    )
}

internal fun resolveConversationBranchTopology(
    messages: List<MessageContextTopology>,
    runs: List<RunEntity>,
    selectedChildren: Map<String?, String>,
    throughMessageId: String? = null,
): ConversationBranchTopology? {
    if (messages.isEmpty()) {
        return ConversationBranchTopology(emptyList(), emptyList(), emptyList(), emptyList())
    }
    val structuralPath = selectedMessageBranch(
        messages, selectedChildren, topologyMessageOrder, MessageContextTopology::id, MessageContextTopology::parentId,
    ) ?: return null
    val visiblePath = structuralPath.filterNot { it.isSynthetic() }
    val endMessage = throughMessageId?.let { messageId ->
        visiblePath.firstOrNull { it.id == messageId } ?: return null
    }
    val structuralEndIndex = endMessage?.let { message ->
        structuralPath.indexOfFirst { it.id == message.id }
    } ?: structuralPath.lastIndex
    val selectedStructuralPath = structuralPath.take(structuralEndIndex + 1)
    val runsById = runs.associateBy { it.id }
    val orderedRunIds = linkedSetOf<String>()
    val visiting = mutableSetOf<String>()

    fun includeRunWithAncestors(runId: String): Boolean {
        if (runId in orderedRunIds) return true
        if (!visiting.add(runId)) return false
        val run = runsById[runId] ?: return false
        val parentIncluded = run.parentRunId?.let(::includeRunWithAncestors) ?: true
        visiting.remove(runId)
        if (!parentIncluded) return false
        orderedRunIds += runId
        return true
    }

    for (message in selectedStructuralPath) {
        if (!includeRunWithAncestors(message.runId)) return null
    }
    val includedRunIds = orderedRunIds.toSet()
    val includedMessages = linkedMapOf<String, MessageContextTopology>()
    selectedStructuralPath.forEach { includedMessages[it.id] = it }
    val protocolChildren = messages
        .asSequence()
        .filter { it.isSynthetic() && it.runId in includedRunIds }
        .groupBy { it.parentId }

    fun includeProtocolDescendants(parentId: String) {
        protocolChildren[parentId]
            .orEmpty()
            .sortedWith(topologyMessageOrder)
            .forEach { child ->
                if (includedMessages.putIfAbsent(child.id, child) == null) {
                    includeProtocolDescendants(child.id)
                }
            }
    }

    selectedStructuralPath.forEach { includeProtocolDescendants(it.id) }
    val selectedStructuralIds = selectedStructuralPath.mapTo(mutableSetOf()) { it.id }
    return ConversationBranchTopology(
        selectedPathMessages = selectedStructuralPath,
        structuralMessages = selectedStructuralPath +
            includedMessages.values
                .asSequence()
                .filter { it.id !in selectedStructuralIds }
                .sortedWith(
                    compareBy<MessageContextTopology> {
                        orderedRunIds.indexOf(it.runId).let { index ->
                            if (index >= 0) index else Int.MAX_VALUE
                        }
                    }.then(topologyMessageOrder)
                )
                .toList(),
        visibleMessages = selectedStructuralPath.filterNot { it.isSynthetic() },
        runIds = orderedRunIds.toList(),
    )
}

internal fun MessageEntity.isSynthetic(): Boolean = id.isProtocolMessageId()

internal fun MessageContextTopology.isSynthetic(): Boolean = id.isProtocolMessageId()

private val messageOrder =
    compareBy<MessageEntity> { it.runSequence }
        .thenBy { it.timestamp }
        .thenBy { it.id }

private val topologyMessageOrder =
    compareBy<MessageContextTopology> { it.runSequence }
        .thenBy { it.timestamp }
        .thenBy { it.id }
