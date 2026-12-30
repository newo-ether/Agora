package com.newoether.agora.remote

import com.newoether.agora.model.MessageGenerationBoundaryResolver
import com.newoether.agora.model.MessagePermissions
import com.newoether.agora.viewmodel.BranchReplacementTransitionCoordinator
import com.newoether.agora.viewmodel.BranchReplacementTransitionRequest
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

/** The graph revision is only valid on the session and native owner that issued it. */
@Serializable
internal data class RemoteMessageActions(
    val messageId: String,
    val revision: String,
    val regenerate: Boolean = false,
    val fork: Boolean = false,
    val edit: Boolean = false,
    val delete: Boolean = false,
    val branchIndex: Int = 0,
    val branchCount: Int = 1,
    val forkConversation: Boolean = false,
) {
    fun allows(action: String, text: String? = null): Boolean = when (action) {
        "edit" -> edit && !text.isNullOrBlank()
        "regenerate" -> regenerate
        "delete" -> delete
        "fork" -> fork
        "forkConversation" -> forkConversation
        "next" -> branchIndex + 1 < branchCount
        "previous" -> branchIndex > 0
        else -> false
    } && revision.isNotBlank() && (action == "edit" || text == null)
}

@Serializable
internal data class RemoteMessageActionReceipt(
    val accepted: Boolean, val turnId: String? = null, val sessionId: String? = null,
    val targetMessageId: String? = null,
)

// The live desktop may supply position only. Keep it separate from grants,
// including during an idle transition before the next page renews authority.
internal fun RemoteMessageGroup.actionDescription(): RemoteMessageActions? {
    val last = nodes.lastOrNull() ?: return null
    return last.actions?.takeIf {
        it.messageId.isNotBlank() && it.messageId == (last.nativeId ?: last.id) &&
            it.revision.length <= 512 && it.branchIndex in 0 until it.branchCount &&
            (it.revision.isNotBlank() || it.revision.isEmpty() && it.branchCount > 1 &&
                !it.edit && !it.regenerate && !it.delete && !it.fork && !it.forkConversation) &&
            (last.role == "assistant" || !(it.regenerate || it.fork)) && (last.role == "user" || !it.edit)
    }
}

internal fun RemoteMessageGroup.actionGrant(): RemoteMessageActions? =
    actionDescription()?.takeIf { it.revision.isNotBlank() }

internal val RemoteState.messageActionAccess: Boolean get() =
    verifiedSessionAccess && !isDraft && controls.messageActions && capabilities.live &&
        (selectedAdapter.source != RemoteSource.AGORA ||
            selectedAdapter.verifiedSource == RemoteSource.AGORA && selectedAdapter.status == RemoteDeviceStatus.CONNECTED &&
                devices.any { it.id == deviceId && it.status == RemoteDeviceStatus.CONNECTED })

internal val RemoteState.messageActionsIdle: Boolean get() {
    val current = runtime ?: return false
    return !isStopping && !current.compacting && current.activeTurnId.isNullOrBlank() &&
        (current.status == "idle" || current.status == "ready") &&
        attempts[owner]?.delivery !in setOf(RemoteDelivery.SUBMITTING, RemoteDelivery.ACCEPTED, RemoteDelivery.UNKNOWN)
}

internal fun RemoteState.admitsMessageAction(owner: String, rowId: String, grant: RemoteMessageActions): Boolean =
    !controlling && !controlPending && matchesMessageGrant(owner, rowId, grant)

// During the fade, our own pending control is already held. Recheck every native precondition.
internal fun RemoteState.matchesMessageGrant(owner: String, rowId: String, grant: RemoteMessageActions): Boolean =
    accessOwner == owner && messageActionAccess && messageActionsIdle &&
        messageGroups.singleOrNull { it.stub.id == rowId }?.actionGrant() == grant

internal fun List<RemoteMessageGroup>.actionDescriptions() = buildMap<String, RemoteMessageActions> {
    for (group in this@actionDescriptions) {
        group.actionDescription()?.let { put(group.stub.id, it) }
    }
}

/** Project and dispatch from one owner and revision. RemoteControl revalidates against live state. */
internal class RemoteMessageActionBinding(
    state: RemoteState,
    private val descriptions: Map<String, RemoteMessageActions>,
    private val dispatch: (String, String, RemoteMessageActions, String, String?, (Boolean) -> Unit) -> Boolean,
) {
    private val desktop = state.selectedAdapter.verifiedSource == RemoteSource.AGORA
    val owner = state.accessOwner?.takeIf {
        state.verifiedSessionAccess && !state.isDraft && (desktop || state.controls.messageActions)
    }
    private val access = owner != null && state.messageActionAccess
    private val busy = state.controlling || state.controlPending || !state.messageActionsIdle

    private fun grant(row: String) = descriptions[row]?.takeIf { access && it.revision.isNotBlank() }

    fun permissions(row: String): MessagePermissions {
        if (owner == null) return MessagePermissions.HistoryOnly
        val grant = grant(row)
        val position = descriptions[row]?.takeIf { desktop || it.revision.isNotBlank() }
        return MessagePermissions(
            revision = grant?.revision,
            edit = grant?.edit == true,
            regenerate = grant?.regenerate == true,
            fork = grant?.fork == true,
            delete = grant?.delete == true,
            branchIndex = position?.branchIndex ?: 0,
            branchCount = position?.branchCount ?: 1,
            pending = busy || grant == null && (position?.branchCount ?: 1) > 1,
            agoraDesktop = desktop,
        )
    }

    fun edit(row: String, text: String, done: (Boolean) -> Unit) = submit(row, "edit", text, done)
    fun switch(row: String, direction: Int) = submit(row, if (direction < 0) "previous" else "next")
    fun regenerate(row: String) = submit(row, "regenerate")
    fun delete(row: String, done: (Boolean) -> Unit) = submit(row, "delete", done = done)
    fun forkGrant(row: String) = grant(row)?.takeIf { it.fork }
    fun fork(row: String, expected: RemoteMessageActions, done: (Boolean) -> Unit) =
        forkGrant(row) == expected && submit(row, "fork", done = done)

    private fun submit(row: String, action: String, text: String? = null, done: (Boolean) -> Unit = {}): Boolean {
        val current = owner ?: return false
        val grant = grant(row) ?: return false
        return !busy && grant.allows(action, text) && dispatch(current, row, grant, action, text, done)
    }
}

internal fun BranchReplacementTransitionCoordinator.beginRemoteReplacement(
    snapshot: RemoteState, row: String, edit: Boolean,
): BranchReplacementTransitionRequest? {
    val owner = snapshot.owner ?: return null
    val messages = snapshot.messageGroups.map { it.stub }
    val boundary = MessageGenerationBoundaryResolver.containing(messages, row) ?: return null
    if (edit) return begin(owner, oldMessageId = boundary.firstAssistant?.id, sourceUserMessageId = row)
    val anchor = boundary.input?.id ?: boundary.firstAssistant?.parentId
    return begin(owner, oldMessageId = row, targetUserMessageId = anchor)?.also {
        // The first loaded page can start inside a generation. It still fades,
        // but must never scroll to an unrelated row or fetch history to find one.
        if (anchor == null) acknowledgeScroll(it.id, false)
    }
}

/** The native turn may arrive before its HTTP receipt or on a later authenticated page. */
internal suspend fun BranchReplacementTransitionCoordinator.awaitRemoteReplacement(
    state: StateFlow<RemoteState>, transition: BranchReplacementTransitionRequest, turn: String,
) {
    val id = transition.id
    val projection = withTimeoutOrNull(8_000L) {
        combine(state, request) { snapshot, active ->
            snapshot.takeIf { active?.id == id && it.owner == transition.conversationId && !it.error }
        }.first { snapshot ->
            if (snapshot == null) return@first true
            val rows = snapshot.messageGroups
            if (rows.any { it.stub.id == transition.oldMessageId || it.stub.id == transition.sourceUserMessageId }) {
                return@first false
            }
            if (transition.sourceUserMessageId != null) snapshot.editedInput(turn) != null
            else snapshot.runtime?.activeTurnId == turn || rows.any { it.stub.runId == turn }
        }
    }
    // A failed or superseded read restores the current projection without replaying a write.
    if (projection == null) {
        abort(id)
        return
    }
    val target = if (transition.sourceUserMessageId != null) projection.editedInput(turn)
        else transition.targetUserMessageId?.takeIf { target -> projection.messageGroups.any { it.stub.id == target } }
    if (target == null) acknowledgeScroll(id, false)
    markCommitted(id, target)
}

private fun RemoteState.editedInput(turn: String) = messageGroups.firstOrNull {
    it.stub.runId == turn && MessageGenerationBoundaryResolver.isRealUser(it.stub)
}?.stub?.id
