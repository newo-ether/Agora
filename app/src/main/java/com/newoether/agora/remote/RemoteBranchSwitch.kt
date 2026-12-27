package com.newoether.agora.remote

import com.newoether.agora.viewmodel.SwitchingCoordinator
import com.newoether.agora.viewmodel.SwitchingScrollRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** A sibling switch changes the selected path without changing the conversation ID. */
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
        state: StateFlow<RemoteState>, branch: SwitchingScrollRequest, access: String, outgoing: String,
    ) {
        if (!switching.isCurrent(branch.id)) return
        val selected = target
        val projection = withTimeoutOrNull(8_000L) {
            combine(state, request) { snapshot, active ->
                snapshot.takeIf {
                    active?.id == branch.id && it.owner == branch.conversationId && it.accessOwner == access && !it.error
                }
            }.first { snapshot ->
                if (snapshot == null) return@first true
                snapshot.hydrationEnabled && snapshot.verifiedSessionAccess &&
                    snapshot.nodes.none { (it.nativeId ?: it.id) == outgoing } &&
                    (selected == null || snapshot.groupForAnchor(selected) != null)
            }
        }
        if (projection == null) finish(branch.id, false)
        else switching.markTreeMutationReady(branch.id, selected?.let { projection.groupForAnchor(it) })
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
