package com.newoether.agora.remote

import com.newoether.agora.model.isContextCompact
import com.newoether.agora.viewmodel.BranchReplacementTransitionCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Captured native controls keep their canonical barrier until the original source settles. */
internal class RemoteControl(
    private val scope: CoroutineScope,
    private val mutableState: MutableStateFlow<RemoteState>,
    private val clientFor: (RemoteState) -> FiloClient?,
    private val sameSource: (RemoteState, FiloClient) -> Boolean,
    private val settingsConflict: (RemoteState) -> Boolean,
    private val selectionEpoch: () -> Long,
    private val report: (Exception) -> RemoteFailure?,
) {
    val replacements = BranchReplacementTransitionCoordinator()
    val branches = RemoteBranchSwitch()

    private data class Stop(val path: String?, val turn: String, val selection: Long,
        val receipt: Boolean = false, val ended: Boolean = false)
    private val stops = mutableMapOf<String, Stop>()
    // A connection can be replaced while an admitted native operation is still unwinding.
    private val active = mutableMapOf<String, Any>()

    fun forgetDevice(id: String) {
        active.keys.removeAll { it.startsWith("$id/") }
        stops.keys.removeAll { it.startsWith("$id/") }
    }

    fun settle(runtime: RemoteRuntime? = mutableState.value.runtime) {
        val snapshot = mutableState.value
        val owner = snapshot.owner ?: return
        val stop = stops[owner]?.takeIf { it.path == snapshot.confirmationPath &&
            (!snapshot.selectedAdapter.legacy || it.selection == selectionEpoch()) } ?: return
        val ended = stop.ended || runtime?.let {
            it.status in setOf("idle", "ready") || it.completedTurnId == stop.turn ||
                it.isRunning && it.activeTurnId != null && it.activeTurnId != stop.turn
        } == true
        if (ended && stop.receipt) {
            stops.remove(owner)
            mutableState.value = snapshot.copy(pendingControls = snapshot.pendingControls - owner,
                stoppingOwner = null, stoppingTurnId = null, stoppingTurnEnded = false)
        } else {
            stops[owner] = stop.copy(ended = ended)
            mutableState.value = snapshot.copy(stoppingOwner = owner, stoppingAccessKey = stop.path,
                stoppingTurnId = stop.turn, stoppingTurnEnded = ended)
        }
    }

    fun renameCurrent(owner: String, name: String, cache: (RemoteState) -> Unit): Boolean {
        val before = mutableState.value
        val session = before.session ?: return false
        if (name.isBlank() || name.length > 4096 || owner != before.accessOwner || !before.canRenameCurrent) return false
        val selection = selectionEpoch()
        return run(before) { client ->
            fun current() = selection == selectionEpoch() && sameSource(before, client) &&
                mutableState.value.accessOwner == owner
            if (!current() || mutableState.value.session?.title != session.title) return@run
            val updated = client.rename(session.id, name)
            if (!current() || updated.id != session.id) return@run
            val latest = mutableState.value
            val open = latest.session ?: return@run
            // A catalog receipt can lack grants. Keep the live binding, agents and timeline.
            val renamed = latest.afterManagement(session, updated).copy(
                session = open.copy(title = updated.title, updatedAt = updated.updatedAt),
                runtime = latest.runtime?.copy(title = updated.title),
            )
            mutableState.value = renamed
            cache(renamed)
        }
    }

    fun removeQueued(owner: String, queueId: String, refresh: () -> Unit) {
        val snapshot = mutableState.value
        val id = snapshot.session?.id ?: return
        if (!snapshot.canRemoveQueued(owner, queueId)) return
        val selected = selectionEpoch()
        run(snapshot) { client ->
            if (selected != selectionEpoch() || !mutableState.value.canRemoveQueued(owner, queueId)) return@run
            client.removeQueued(id, queueId)
            // Use only the acknowledged ID. A delayed receipt from a retired
            // access binding must not edit or refresh a replacement session.
            if (selected == selectionEpoch() && sameSource(snapshot, client) && mutableState.value.accessOwner == owner) {
                val current = mutableState.value
                mutableState.value = current.copy(queued = current.queued.filterNot { it.id == queueId })
                refresh()
            }
        }
    }

    fun compact(refresh: () -> Unit) {
        val snapshot = mutableState.value
        val session = snapshot.session ?: return
        if (!snapshot.canCompact) return
        val selected = selectionEpoch()
        run(snapshot) {
            it.desktopControl(session.id, null)
            if (selected == selectionEpoch() && sameSource(snapshot, it) &&
                mutableState.value.accessOwner == snapshot.accessOwner) refresh()
        }
    }

    fun answer(owner: String, reply: RemoteQuestionReply) {
        val state = mutableState.value
        val session = state.session ?: return
        val runtime = state.runtime ?: return
        if (owner != state.accessOwner || !state.canReplyToPrompt || runtime.question?.turnId != reply.turnId ||
            runtime.question.id != reply.requestId) return
        run(snapshot = state) { it.answer(session.id, reply) }
    }

    fun messageAction(
        owner: String, rowId: String, grant: RemoteMessageActions, action: String, text: String?,
        refresh: () -> Unit, open: (RemoteSession) -> Unit, done: (Boolean) -> Unit,
    ): Boolean {
        val snapshot = mutableState.value
        val id = snapshot.session?.id ?: return false
        if (!snapshot.admitsMessageAction(owner, rowId, grant) || !grant.allows(action, text)) return false
        val selected = selectionEpoch()
        if (replacements.request.value != null || branches.request.value != null) return false
        val branch = when (action) {
            "next", "previous", "delete" -> branches.begin(snapshot.owner ?: return false)
            else -> null
        }
        // A native compact regenerates in place. Its row never leaves the timeline.
        val recompact = action == "regenerate" &&
            snapshot.messageGroups.single { it.stub.id == rowId }.stub.isContextCompact()
        val transition = if (!recompact && (action == "regenerate" || action == "edit")) {
            replacements.beginRemoteReplacement(snapshot, rowId, edit = action == "edit") ?: return false
        } else null
        var turn: String? = null
        var fork: RemoteSession? = null
        val started = run(snapshot, finished = { accepted ->
            val current = selected == selectionEpoch() && owner == mutableState.value.accessOwner
            if (transition != null) {
                val confirmed = turn
                if (accepted && current && confirmed != null) {
                    scope.launch { replacements.awaitRemoteReplacement(mutableState, transition, confirmed) }
                } else replacements.abort(transition.id)
            }
            done(accepted && current)
            if (accepted && current) fork?.let(open) ?: refresh()
            if (branch != null) {
                if (accepted && current) scope.launch {
                    branches.awaitSelection(mutableState, branch, snapshot, rowId, grant, action)
                } else branches.finish(branch.id, false)
            }
        }) { client ->
            val ready = when {
                transition != null -> replacements.awaitFade(transition.id) && replacements.isAnimating(transition.id)
                branch != null -> branches.awaitCover(branch.id)
                else -> true
            }
            if (!ready || selected != selectionEpoch() || !sameSource(snapshot, client) ||
                !mutableState.value.matchesMessageGrant(owner, rowId, grant)) {
                throw CancellationException("Remote branch changed before dispatch")
            }
            val result = client.messageAction(id, grant, action, text)
            if (selected != selectionEpoch() || owner != mutableState.value.accessOwner) return@run
            if (branch != null) branches.expect(branch.id, result.targetMessageId)
            turn = result.turnId
            result.sessionId?.let { created ->
                fork = client.sessions().sessions.firstOrNull { it.id == created }
                    ?: RemoteSession(created, "", "", 0L, access = client.conversation(created).access)
            }
        }
        if (!started && transition != null) replacements.abort(transition.id)
        if (!started && branch != null) branches.finish(branch.id, false)
        return started
    }

    fun run(
        snapshot: RemoteState = mutableState.value, stoppingTurnId: String? = null,
        clientOverride: FiloClient? = null, finished: (Boolean) -> Unit = {}, operation: suspend (FiloClient) -> Unit,
    ): Boolean {
        if (snapshot.controlling || snapshot.controlPending || snapshot.isStopping || settingsConflict(snapshot)) return false
        val client = clientOverride ?: clientFor(snapshot) ?: return false
        val selected = selectionEpoch()
        val owner = snapshot.owner
        val operationId = Any()
        if (owner != null) active[owner] = operationId
        fun ownsRequest() = owner == null || active[owner] === operationId
        if (owner != null && stoppingTurnId != null) stops[owner] = Stop(snapshot.confirmationPath, stoppingTurnId, selected)
        mutableState.value = mutableState.value.copy(controlling = true,
            pendingControls = if (owner == null || snapshot.selectedAdapter.legacy) mutableState.value.pendingControls else
                mutableState.value.pendingControls + (owner to snapshot.confirmationPath),
            stoppingOwner = if (stoppingTurnId != null) owner else mutableState.value.stoppingOwner,
            stoppingAccessKey = if (stoppingTurnId != null) snapshot.confirmationPath else mutableState.value.stoppingAccessKey,
            stoppingTurnId = stoppingTurnId ?: mutableState.value.stoppingTurnId, stoppingTurnEnded = false)
        scope.launch {
            var succeeded = false
            try {
                if (!ownsRequest() || !sameSource(snapshot, client)) return@launch
                operation(client)
                succeeded = ownsRequest() && sameSource(snapshot, client)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (ownsRequest() && selected == selectionEpoch() && sameSource(snapshot, client)) {
                    val failure = report(error)
                    mutableState.value = mutableState.value.copy(failure = failure)
                }
            } finally {
                val current = ownsRequest()
                if (owner != null && current) {
                    active.remove(owner)
                    if (stoppingTurnId != null && succeeded) {
                        stops[owner]?.let { stops[owner] = it.copy(receipt = true) }
                    } else {
                        stops.remove(owner)
                        mutableState.value = mutableState.value.copy(pendingControls = mutableState.value.pendingControls - owner)
                    }
                }
                if (current && selected == selectionEpoch()) {
                    mutableState.value = mutableState.value.copy(controlling = false,
                        settingsRevision = mutableState.value.settingsRevision + 1)
                    if (stoppingTurnId != null && !succeeded) mutableState.value = mutableState.value.copy(
                        stoppingOwner = null, stoppingTurnId = null, stoppingTurnEnded = false)
                    settle()
                }
                finished(succeeded)
            }
        }
        return true
    }
}

private val queueIdPattern = Regex("[A-Za-z0-9_-]{1,256}")
internal fun validRemoteQueueId(id: String) = queueIdPattern.matches(id)

internal fun RemoteState.allowsQueueRemoval(owner: String): Boolean =
    selectedAdapter.verifiedSource == RemoteSource.AGORA && !isDraft && verifiedSessionAccess &&
        selectedAdapter.status == RemoteDeviceStatus.CONNECTED &&
        devices.any { it.id == deviceId && it.status == RemoteDeviceStatus.CONNECTED } &&
        accessOwner == owner && hydrationEnabled && capabilities.live &&
        capabilities.activeSend == "native-steer"

internal fun RemoteState.canRemoveQueued(owner: String, queueId: String): Boolean =
    allowsQueueRemoval(owner) && validRemoteQueueId(queueId) &&
        queued.singleOrNull { it.id == queueId }?.removable == true

// Compute once per queue update for the entire animated column. An outgoing
// row loses its button as soon as the current snapshot withdraws permission.
internal fun List<RemoteQueuedMessage>.removableQueueIds(): Set<String> {
    val seen = mutableSetOf<String>()
    return buildSet {
        for (row in this@removableQueueIds) {
            if (!seen.add(row.id)) remove(row.id)
            else if (row.removable && validRemoteQueueId(row.id)) add(row.id)
        }
    }
}
