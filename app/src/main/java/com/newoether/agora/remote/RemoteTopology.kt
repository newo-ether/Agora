package com.newoether.agora.remote

import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.ModelConstants
import com.newoether.agora.model.Participant
import com.newoether.agora.model.isContextCompact
import com.newoether.agora.viewmodel.ScrollRequestCoordinator
import kotlinx.serialization.Serializable

@Serializable
internal data class RemoteMessageNode(
    val id: String, val turnId: String, val clientId: String?, val role: String, val timestamp: Long?,
    val revision: String, val textLength: Int,
    val groupId: String? = null, val nativeId: String? = null,
    val textOffset: Int = 0, val textContinues: Boolean = false,
    val activity: RemoteNodeActivity? = null, val hasContent: Boolean? = null,
    val imageCount: Int = 0,
    val error: Boolean = false,
    val phase: String? = null,
    val compaction: String? = null,
    val actions: RemoteMessageActions? = null,
    val modelName: String? = null,
    val generationStatus: String? = null,
    val retry: RemoteRetry? = null,
    val askUserReply: Boolean = false,
    @kotlinx.serialization.Transient val displayPageId: String? = null,
    @kotlinx.serialization.Transient val displayGroupId: String? = null,
    @kotlinx.serialization.Transient val pageCursor: String? = null,
    @kotlinx.serialization.Transient val codexShell: Boolean = false,
    @kotlinx.serialization.Transient val background: Boolean = false,
    @kotlinx.serialization.Transient val finish: RemoteShellFinish? = null,
    @kotlinx.serialization.Transient val launchOnly: Boolean = false,
    @kotlinx.serialization.Transient val keepCommentary: Boolean = false,
)
@Serializable
internal data class RemoteNodeActivity(val type: String, val state: String? = null, val durationMs: Long? = null,
    val hasImage: Boolean = false)
@Serializable
internal data class RemotePayloadRequest(val id: String, val revision: String, val imageIndex: Int? = null,
    @kotlinx.serialization.Transient val displayLink: String? = null)

internal data class RemoteMessageGroup(val stub: ChatMessage, val timeline: List<RemoteMessageNode>) {
    val nodes = if (timeline.any { it.launchOnly }) timeline.filterNot { it.launchOnly } else timeline
    val revision: List<String> get() = timeline.map {
        "${it.id.length}:${it.id}:" + when {
            it.launchOnly -> "launch:${it.id}"
            it.background -> "background:${it.revision}"
            it.keepCommentary -> "visible:${it.revision}"
            it.finish != null -> "result:${it.revision}"
            else -> it.revision
        }
    }
}

internal fun RemoteMessageNode.visibleInTimeline() =
    generationStatus.toTerminalStatus() != null || retry != null || error ||
        (hasContent ?: (textLength > 0 || activity?.type == "tool"))

private fun RemoteMessageNode.isActivity(hasFinal: Boolean) =
    !error && (activity != null || (hasFinal && !keepCommentary && phase == "commentary"))

private const val PENDING_COMPACT = ModelConstants.COMPACT_MSG_PREFIX + "remote:pending:"

// Older gateways can leave completed=false on a compact after the enclosing turn ends.
// Disconnection and a missing runtime are not terminal evidence. DSH can compact while idle.
private fun RemoteMessageNode.interrupted(runtime: RemoteRuntime?): Boolean {
    if (runtime == null || runtime.compacting || runtime.activeTurnId == turnId) return false
    return runtime.completedTurnId == turnId || runtime.activeTurnId == null && when (runtime.status) {
        "idle", "failed", "stopped", "interrupted", "completed" -> true
        else -> false
    }
}

// Native markers are complete without a payload. Keep the same key as the status changes.
private fun compactGroup(
    node: RemoteMessageNode?, turn: String, previous: ChatMessage?, runtime: RemoteRuntime?,
): RemoteMessageGroup {
    val status = when (node?.compaction) {
        "completed" -> MessageStatus.SUCCESS
        "failed" -> MessageStatus.ERROR
        "stopped" -> MessageStatus.STOPPED
        "running" -> if (node.interrupted(runtime)) MessageStatus.ERROR else MessageStatus.THINKING
        null -> MessageStatus.THINKING
        else -> error("Unknown compaction status")
    }
    val page = if (node == null) previous?.displayPageId else node.displayPageId
    return RemoteMessageGroup(ChatMessage(
        id = if (node == null) PENDING_COMPACT + turn else ModelConstants.COMPACT_MSG_PREFIX + "remote:item:" + node.id,
        parentId = previous?.takeIf { it.displayPageId == page }?.id,
        text = "", participant = Participant.MODEL, status = status, runId = turn,
        timestamp = node?.timestamp ?: previous?.timestamp ?: 0L, displayPageId = page,
    ), emptyList())
}

private fun ChatMessage.isActiveCompact(turnId: String?) =
    isContextCompact() && status == MessageStatus.THINKING && (turnId == null || runId == turnId)

// A late tool result can follow the native compact item without taking over its progress.
internal fun List<ChatMessage>.remoteLiveMessage(runtime: RemoteRuntime?): ChatMessage? {
    if (runtime?.compacting == true) return lastOrNull { it.isActiveCompact(runtime.activeTurnId) }
    return lastOrNull()?.takeIf {
        it.status == MessageStatus.SENDING || it.status == MessageStatus.THINKING ||
            it.status == MessageStatus.TOOL_CALLING
    }
}

internal fun ScrollRequestCoordinator.followRemoteCompact(previous: RemoteState, current: RemoteState) {
    val tail = current.messageGroups.lastOrNull()?.stub ?: return
    if (!tail.isContextCompact() || !current.hydrationEnabled || !current.verifiedSessionAccess ||
        previous.owner != current.owner) return
    val last = previous.messageGroups.lastOrNull()?.stub ?: return // Opening has its own settlement.
    if (last.id == tail.id || last.id.startsWith(PENDING_COMPACT) && last.runId == tail.runId) return
    if (previous.messageGroups.any { it.stub.id == tail.id }) return
    requestAbsoluteBottomAfter(current.owner ?: return, tail.id, attachedOnly = true)
}

// Match main chat's committed Ask User bubble, never a prompt dismissal or history opening.
internal fun ScrollRequestCoordinator.followRemoteQuestionReply(
    previous: RemoteState, current: RemoteState, hydration: RemoteMessageHydration,
) {
    if (!previous.hydrationEnabled || !current.hydrationEnabled || !current.verifiedSessionAccess ||
        previous.owner != current.owner) return
    val reply = current.messageGroups.lastOrNull { it.stub.participant == Participant.USER } ?: return
    if (previous.messageGroups.any { it.stub.id == reply.stub.id }) return
    val isReply = when (current.selectedAdapter.family) {
        "agora" -> reply.nodes.any { it.role == "user" && it.askUserReply }
        "codex" -> !hydration.cachedMessage(current.payloadOwner ?: return, reply)?.source?.askUser.isNullOrEmpty()
        else -> false
    }
    if (isReply) requestAbsoluteBottomAfter(current.owner ?: return, reply.stub.id)
}

/** Admitted page structure stays resident. Payload loading never changes its IDs or positions. */
internal fun projectRemoteTopology(nodes: List<RemoteMessageNode>, runtime: RemoteRuntime?): List<RemoteMessageGroup> =
    projectTimeline(displayRemoteRows(nodes), runtime)

// Codex can index an interrupted manual compact as a turn with zero items. On
// reconnect keep the failure the reader already saw, or settle their own stop.
// Never infer a compact from an empty turn, or retain it on a different path.
internal fun RemoteState.projectRemoteSnapshot(
    rows: List<RemoteMessageNode>, latest: RemoteRuntime?,
): List<RemoteMessageGroup> {
    val groups = projectRemoteTopology(rows, latest)
    // Older OpenCode owners can re-tag the previous user row when Busy starts.
    // Keep an existing live turn visible during steering, but never attach a new
    // progress indicator to the idle user tail captured at send time.
    val attempt = attempts[owner]
    if (attempt?.idleUserTail != null && attempt.accessKey == confirmationPath &&
        (attempt.delivery == RemoteDelivery.SUBMITTING || attempt.delivery == RemoteDelivery.ACCEPTED)) {
        val progress = groups.lastOrNull()
        if (progress != null && progress.timeline.isEmpty() && progress.stub.status == MessageStatus.SENDING &&
            progress.stub.parentId == attempt.idleUserTail) return groups.dropLast(1)
    }
    val turn = latest?.completedTurnId?.takeIf { it.isNotBlank() } ?: return groups
    if (latest.compacting || latest.activeTurnId != null || !verifiedSessionAccess || owner == null) return groups
    val tail = messageGroups.lastOrNull()?.stub ?: return groups
    if (!tail.isContextCompact() || tail.runId != turn || tail.status == MessageStatus.SUCCESS) return groups
    if (tail.status == MessageStatus.THINKING && !(isStopping && stoppingTurnId == turn) &&
        latest.status !in setOf("failed", "stopped", "interrupted")) return groups
    if (groups.lastOrNull()?.stub?.id != messageGroups.getOrNull(messageGroups.lastIndex - 1)?.stub?.id ||
        groups.any { it.stub.runId == turn && it.stub.isContextCompact() }) return groups
    return groups + RemoteMessageGroup(tail.copy(status = MessageStatus.ERROR), emptyList())
}

private fun projectTimeline(nodes: List<RemoteMessageNode>, runtime: RemoteRuntime?): List<RemoteMessageGroup> = buildList {
    fun RemoteMessageNode.key() = if (finish != null && !launchOnly) resultKey() else id.nativeDisplayKey()
    val nativeIds = nodes.mapTo(HashSet(nodes.size)) { it.key() }
    val projectedIds = HashSet<String>()
    var index = 0
    while (index < nodes.size) {
        val first = nodes[index++]
        if (first.compaction != null) {
            add(compactGroup(first, first.turnId, lastOrNull()?.stub, runtime))
            continue
        }
        val group = mutableListOf(first)
        while (index < nodes.size) {
            val next = nodes[index]
            val same = if (first.role == "assistant") next.role == "assistant" && next.turnId == first.turnId
            else next.role == "user" && (next.nativeId ?: next.id) == (first.nativeId ?: first.id)
            if (!same || next.compaction != null || next.displayGroupId != first.displayGroupId) break
            group += next
            index++
        }
        val start = group.firstOrNull { it.visibleInTimeline() }
        if (first.role == "assistant" && start == null) continue
        val end = group.lastOrNull { it.visibleInTimeline() }
        val hasFinal = (start?.phase == "commentary" || end?.phase == "commentary") &&
            group.any { it.phase == "final_answer" }
        val preferredId = if (first.finish != null && !first.launchOnly) first.key()
            else (first.displayGroupId ?: first.groupId ?: first.nativeId ?: first.id).nativeDisplayKey()
        // A live reorder can split a group and move its anchor to a later fragment.
        // Reserve every node's ID for its own fragment, even before we reach it.
        val ownsAnchor = preferredId !in nativeIds || group.any { it.key() == preferredId }
        val key = if (ownsAnchor && projectedIds.add(preferredId)) preferredId else first.key().also { projectedIds.add(it) }
        // Keep native IDs disjoint from synthetic progress and compact rows.
        val id = if (key.startsWith(ModelConstants.COMPACT_MSG_PREFIX) || key.startsWith("remote-active-") ||
            key.startsWith("remote-node:")) "remote-node:$key" else key
        add(RemoteMessageGroup(ChatMessage(id = id, parentId = lastOrNull()?.stub?.takeIf {
                it.displayPageId == first.displayPageId
            }?.id, text = "",
            participant = if (first.role == "user") Participant.USER else Participant.MODEL,
            timestamp = first.timestamp ?: 0L, modelName = first.modelName, modelNameIsLabel = true, runId = first.turnId,
            displayPageId = first.displayPageId,
            startsWithActivity = start?.isActivity(hasFinal) == true,
            endsWithActivity = end?.isActivity(hasFinal) == true,
            status = group.last().generationStatus.toTerminalStatus(group.any { it.error }) ?: MessageStatus.SUCCESS), group))
    }
    val last = lastOrNull()?.stub
    if (last?.isContextCompact() == true && last.runId == runtime?.activeTurnId) return@buildList
    // Older gateways and native owners can expose progress before the indexed item arrives.
    if (runtime?.compacting == true) {
        if (none { it.stub.isActiveCompact(runtime.activeTurnId) }) {
            add(compactGroup(null, runtime.activeTurnId.orEmpty(), last, runtime))
        }
        return@buildList
    }
    if (runtime?.isRunning == true && runtime.activeTurnId != null &&
        (runtime.activeTurnHasUserMessage || nodes.any { it.turnId == runtime.activeTurnId })) {
        val tail = lastOrNull()
        // Preserve the native failure through hydration and stale active snapshots.
        if (tail?.stub?.runId == runtime.activeTurnId && tail.stub.status.isRemoteTerminalFailure()) return@buildList
        if (tail?.stub?.participant == Participant.MODEL && tail.stub.runId == runtime.activeTurnId) {
            val status = when (tail.timeline.lastOrNull()?.activity?.type) {
                "thought" -> MessageStatus.THINKING
                "tool" -> MessageStatus.TOOL_CALLING
                else -> MessageStatus.SENDING
            }
            set(lastIndex, tail.copy(stub = tail.stub.copy(status = status, modelName = tail.stub.modelName ?: runtime.model)))
        } else if (tail?.stub?.canShowRemoteProgressAfter(runtime.activeTurnId) == true) {
            add(RemoteMessageGroup(ChatMessage(id = "remote-active-${runtime.activeTurnId}",
                parentId = tail.stub.id, text = "", participant = Participant.MODEL,
                timestamp = tail.stub.timestamp, modelName = runtime.model ?: "Codex",
                runId = runtime.activeTurnId, status = MessageStatus.SENDING,
                displayPageId = tail.stub.displayPageId), emptyList()))
        }
    }
}

/** Assign page fragments once. Prepending never merges into an already rendered fragment. */
internal fun admitRemotePage(
    previous: List<RemoteMessageNode>, page: RemoteConversationPage, older: Boolean = false,
): List<RemoteMessageNode> {
    require(page.nodes.map { it.id } == page.messages.map { it.id }) { "Filo page metadata is missing" }
    return admitRemoteNodes(previous, page.nodes.map { it.copy(pageCursor = it.pageCursor ?: page.pageCursor) }, older)
}

internal fun admitRemoteNodes(
    previous: List<RemoteMessageNode>, incoming: List<RemoteMessageNode>, older: Boolean = false,
    loadingHistory: Boolean = older || previous.isEmpty(),
): List<RemoteMessageNode> {
    if (incoming.isEmpty()) return previous
    val known = previous.associateBy { it.id }
    // A delayed steer can be the first record of a live packet. Its first known
    // record can also have moved. Only history before the entire overlap is sealed.
    val boundary = if (older) 0 else {
        val packetIds = incoming.mapTo(HashSet()) { it.id }
        previous.indexOfFirst { it.id in packetIds }.takeIf { it >= 0 } ?: previous.size
    }
    var preceding = previous.getOrNull(boundary - 1)
    var pageId = preceding?.displayPageId
    // Split only while admitting history. Live packets extend the existing tail,
    // including across a wire page or a final idle snapshot renewing row grants.
    var pageCount = 0
    val fresh = incoming.distinctBy { it.id }.map { node ->
        val old = known[node.id]
        val admitted = if (old != null) node.copy(
            displayPageId = old.displayPageId, displayGroupId = old.displayGroupId, pageCursor = node.pageCursor,
        ) else {
            if (pageId == null || (loadingHistory && pageCount >= REMOTE_DISPLAY_LIMIT)) {
                pageId = node.id; pageCount = 0; preceding = null
            }
            val sameGroup = preceding?.let {
                it.compaction == null && node.compaction == null && it.displayPageId == pageId && it.role == node.role &&
                    (if (node.role == "assistant") it.turnId == node.turnId
                    else (it.nativeId ?: it.id) == (node.nativeId ?: node.id))
            } == true
            pageCount++
            node.copy(displayPageId = pageId, displayGroupId = if (sameGroup) preceding!!.displayGroupId else node.id,
                pageCursor = node.pageCursor)
        }
        preceding = admitted
        pageId = admitted.displayPageId
        admitted
    }
    if (older) return fresh.filterNot { it.id in known } + previous
    return previous.take(boundary) + fresh
}
