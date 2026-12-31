package com.newoether.agora.remote

import com.newoether.agora.model.isContextCompact
import com.newoether.agora.ui.chat.deleteSettlementTargetMessageId
import com.newoether.agora.viewmodel.SwitchingCoordinator
import com.newoether.agora.viewmodel.SwitchingScrollRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Sibling selection and deletion change the path without changing the conversation ID. */
internal class RemoteBranchSwitch {
    private val switching = SwitchingCoordinator()
    val request get() = switching.request
    private val covered = MutableStateFlow<Long?>(null)
    private var target: String? = null

    fun begin(owner: String): SwitchingScrollRequest {
        target = null
        return switching.beginTreeMutation(owner)
    }

    fun acknowledgeCover(id: Long) {
        if (switching.isCurrent(id)) covered.value = id
    }

    suspend fun awaitCover(id: Long): Boolean = withTimeoutOrNull(8_000L) {
        combine(request, covered) { active, opaque -> active?.id != id || opaque == id }.first { it }
        switching.isCurrent(id) && covered.value == id
    } == true

    fun expect(id: Long, nativeId: String?) {
        if (switching.isCurrent(id)) target = nativeId
    }

    fun loadingTarget(owner: String): String? = target?.takeIf {
        request.value?.let { it.conversationId == owner && !it.readyForUi } == true
    }

    // A live event can beat the receipt. Never uncover the outgoing path on an old snapshot.
    suspend fun awaitSelection(
        state: StateFlow<RemoteState>, branch: SwitchingScrollRequest, before: RemoteState,
        rowId: String, grant: RemoteMessageActions, action: String,
    ) {
        if (!switching.isCurrent(branch.id)) return
        val selected = target
        val projection = withTimeoutOrNull(8_000L) {
            combine(state, request) { snapshot, active ->
                snapshot.takeIf {
                    active?.id == branch.id && it.owner == branch.conversationId &&
                        it.accessOwner == before.accessOwner && !it.error
                }
            }.first { snapshot ->
                if (snapshot == null) return@first true
                snapshot.hydrationEnabled && snapshot.verifiedSessionAccess &&
                    snapshot.nodes.none { (it.nativeId ?: it.id) == grant.messageId } &&
                    (selected == null || snapshot.groupForAnchor(selected) != null)
            }
        }
        if (projection == null) return finish(branch.id, false)
        val destination = if (selected != null) projection.groupForAnchor(selected)
        else projection.pathTarget(before, rowId, grant, action)
        switching.markTreeMutationReady(branch.id, destination)
    }

    private fun RemoteState.pathTarget(
        before: RemoteState, rowId: String, grant: RemoteMessageActions, action: String,
    ): String? {
        val original = before.messageGroups.firstOrNull { it.stub.id == rowId }?.stub ?: return null
        if (original.isContextCompact()) return null
        if (action == "delete") {
            return deleteSettlementTargetMessageId(
                before.messageGroups.map { it.stub }, rowId, messageGroups.map { it.stub },
            )
        }
        // Older Desktop versions omit the native anchor. Do not jump to a descendant
        // just because it has a branch selector with the same position.
        // A missing parent at a page boundary does not identify a common root.
        if (original.parentId == null && (before.historyCursor != null || historyCursor != null ||
                before.messageGroups.first().stub.id != rowId)) return null
        val index = grant.branchIndex + if (action == "next") 1 else -1
        return messageGroups.singleOrNull { group ->
            val position = group.actionDescription()
            (original.parentId != null || group === messageGroups.first()) &&
                group.stub.participant == original.participant && group.stub.parentId == original.parentId &&
                position?.branchCount == grant.branchCount && position.branchIndex == index
        }?.stub?.id
    }

    private fun RemoteState.groupForAnchor(nativeId: String) = messageGroups.firstOrNull { group ->
        group.nodes.any { (it.nativeId ?: it.id) == nativeId }
    }?.stub?.id

    fun finish(id: Long, settled: Boolean) {
        if (switching.complete(id, settled)) {
            covered.value = null
            target = null
        }
    }

    fun abortCurrent() { request.value?.let { finish(it.id, false) } }
}
