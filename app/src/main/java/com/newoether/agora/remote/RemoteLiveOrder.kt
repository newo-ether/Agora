package com.newoether.agora.remote

import com.newoether.agora.model.ToolExecutionStates

/** Client-only display order. Native history, payload handles and cursor identities stay unique. */
internal data class RemoteShellFinish(val after: String, val sequence: Long)

private fun RemoteMessageNode.isRunningCommand() =
    codexShell && activity?.state == ToolExecutionStates.RUNNING

private fun RemoteMessageNode.shellFinished() = codexShell &&
    activity?.state in setOf(ToolExecutionStates.SUCCEEDED, ToolExecutionStates.FAILED, ToolExecutionStates.STOPPED)

/**
 * Older gateways include any still-live command before a rolling native suffix. That first ID
 * is an update, not a replacement boundary. Merge by ID, keep the published positions, and
 * place genuinely late records before their next stable neighbour (not before a detached job).
 */
internal fun mergeRemoteLiveRows(
    previous: List<RemoteMessageNode>,
    incoming: List<RemoteMessageNode>,
): List<RemoteMessageNode> {
    if (incoming.isEmpty()) return previous
    val fresh = incoming.distinctBy { it.id }
    val known = previous.associateBy { it.id }
    val updates = fresh.associateBy { it.id }
    val pending = previous.filter {
        it.isRunningCommand() || it.finish != null && it.id in updates
    }.mapTo(hashSetOf()) { it.id }
    if (pending.isEmpty()) return admitRemoteNodes(previous, fresh, loadingHistory = false)

    val before = mutableMapOf<String, List<RemoteMessageNode>>()
    var added = mutableListOf<RemoteMessageNode>()
    for (row in fresh) {
        if (row.id !in known) added += row
        else if (row.id !in pending && added.isNotEmpty()) {
            before[row.id] = added
            added = mutableListOf()
        }
    }
    val merged = buildList {
        for (old in previous) {
            before[old.id]?.let { addAll(it) }
            val update = updates[old.id]
            // A delayed packet cannot reopen a launch whose terminal record was already shown.
            add(if (update == null || old.finish != null && update.isRunningCommand()) old else update)
        }
        addAll(added)
    }
    return admitRemoteNodes(previous, merged, loadingHistory = false)
}

/** The completion belongs after what the reader has already seen, even when history sorts by start. */
internal fun trackRemoteActivity(
    previous: List<RemoteMessageNode>,
    admitted: List<RemoteMessageNode>,
    incoming: List<RemoteMessageNode>,
): List<RemoteMessageNode> {
    if (admitted.none { it.codexShell || it.phase == "commentary" }) return admitted
    val lastVisible = mutableMapOf<String, String>()
    val prior = previous.associateBy { it.id }
    val retained = admitted.mapTo(hashSetOf()) { it.id }
    for (row in previous) if (row.id in retained && row.visibleInTimeline()) lastVisible[row.turnId] = row.id
    var sequence = previous.maxOfOrNull { it.finish?.sequence ?: 0L } ?: 0L
    val finishes = mutableMapOf<String, RemoteShellFinish>()
    for (row in incoming) {
        val old = prior[row.id] ?: continue
        val anchor = lastVisible[row.turnId] ?: continue
        if (old.isRunningCommand() && row.shellFinished() && anchor != row.id && row.id !in finishes) {
            finishes[row.id] = RemoteShellFinish(anchor, ++sequence)
        }
    }
    val seen = hashSetOf<String>()
    val finals = admitted.filter { it.phase == "final_answer" }.mapTo(hashSetOf()) { it.turnId }
    return admitted.asReversed().map { row ->
        val old = prior[row.id]
        val finish = old?.finish ?: finishes[row.id]
        val background = old?.background == true || finish != null ||
            row.isRunningCommand() && row.turnId in seen
        if (row.visibleInTimeline()) seen += row.turnId
        val keep = row.phase == "commentary" && (old?.keepCommentary == true ||
            row.turnId !in finals && row.visibleInTimeline())
        if (background == row.background && finish == row.finish && keep == row.keepCommentary) row
        else row.copy(background = background, finish = finish, keepCommentary = keep)
    }.asReversed()
}

/** Expand a late completion only in the renderer. The launch never becomes a second download grant. */
internal fun displayRemoteRows(records: List<RemoteMessageNode>): List<RemoteMessageNode> {
    if (records.none { it.finish != null }) return records
    val byAnchor = records.filter { it.finish != null }.sortedBy { it.finish!!.sequence }
        .groupBy { it.finish!!.after }
    val anchors = records.mapTo(hashSetOf()) { it.id }
    return buildList {
        for (row in records) {
            val split = row.finish?.after in anchors
            add(if (!split) row else row.copy(launchOnly = true))
            val batch = byAnchor[row.id] ?: continue
            for (result in batch) {
                val same = row.role == "assistant" && row.compaction == null && row.turnId == result.turnId
                add(result.copy(background = false, displayPageId = row.displayPageId,
                    displayGroupId = if (same) row.displayGroupId else batch.first().resultKey()))
            }
        }
    }
}

internal const val RESULT_PREFIX = "remote-command-result:"
internal fun RemoteMessageNode.resultKey() = RESULT_PREFIX + id
internal fun String.nativeDisplayKey() =
    if (startsWith(RESULT_PREFIX) || startsWith("remote-origin:")) "remote-origin:$this" else this

internal fun RemoteMessageGroup.displayMessages(messages: List<RemoteMessage>): List<RemoteMessage> {
    val byId = if (timeline.size != nodes.size) messages.associateBy { it.id } else emptyMap()
    var index = 0
    return timeline.map { row ->
        val message = if (row.launchOnly) {
            RemoteMessage(row.id, row.turnId, null, "assistant", "", row.timestamp,
                activity = RemoteActivity("tool", "execute_shell_command", byId[row.id]?.activity?.arguments))
        } else messages[index++]
        message.withInlineArtifacts().copy(
            groupId = stub.id,
            phase = message.phase.takeUnless { row.keepCommentary },
            displayResult = row.finish != null && !row.launchOnly,
            activity = if (!row.background) message.activity else message.activity?.copy(
                state = ToolExecutionStates.BACKGROUND_RUNNING, result = null, durationMs = null, deferred = false),
        )
    }
}

/** Keep only the topology and the shell discriminator outside the bounded payload cache. */
internal fun RemoteConversationPage.topologyOnly(codex: Boolean) = copy(
    messages = emptyList(),
    displayBytes = messages.sumOf {
        2L * (it.text.length.toLong() + (it.compactDetail?.length ?: 0) +
            (it.activity?.arguments?.length ?: 0) + (it.activity?.result?.length ?: 0))
    },
    nodes = nodes.mapIndexed { index, node ->
        node.copy(pageCursor = pageCursor, codexShell = codex && node.activity?.type == "tool" &&
            messages[index].activity?.toolName == "execute_shell_command")
    },
)
