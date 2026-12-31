package com.newoether.agora.remote

import com.newoether.agora.model.Participant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Main-dispatcher presentation between a delivered user row and the first native progress.
 * Never insert a node into history, change runtime, or infer delivery from a placeholder. */
internal class RemoteReplyWait(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<RemoteState>,
) {
    private class Wait(val clientId: String, val selection: Long, val group: RemoteMessageGroup)

    private var waiting: Wait? = null
    private var expiry: Job? = null

    fun begin(snapshot: RemoteState, target: String, attempt: RemoteAttempt, selection: Long) {
        val input = snapshot.messageGroups.lastOrNull()?.stub ?: return
        if (input.id != target || input.participant != Participant.USER || input.id == attempt.idleUserTail) return
        val turn = attempt.turnId?.takeIf { it.isNotBlank() } ?: input.runId?.takeIf { it.isNotBlank() }
        val dot = RemoteMessageGroup(input.pendingRemoteReply(turn, snapshot.runtime?.model), emptyList())
        val wait = Wait(attempt.clientId, selection, dot)
        waiting = wait
        expiry?.cancel()
        expiry = scope.launch {
            // A missing runtime must not leave a permanent spinner. Native activity
            // takes ownership on its first page and has no such deadline.
            delay(8_000L)
            if (waiting === wait) clear()
        }
    }

    fun project(snapshot: RemoteState, selection: Long): RemoteState {
        val wait = waiting ?: return snapshot
        val attempt = snapshot.attempts[snapshot.owner]
        val live = snapshot.runtime
        val turn = wait.group.stub.runId
        val tail = snapshot.messageGroups.lastOrNull()
        val retained = tail === wait.group
        if (selection != wait.selection || attempt?.clientId != wait.clientId ||
            attempt.accessKey != snapshot.confirmationPath || snapshot.error || snapshot.isStopping ||
            live?.compacting == true || live?.question != null || live?.status in setOf("failed", "stopped", "interrupted", "completed") ||
            turn != null && live?.completedTurnId == turn ||
            !retained && tail?.stub?.id != wait.group.stub.parentId) {
            retire()
            return if (retained) snapshot.copy(messageGroups = snapshot.messageGroups.dropLast(1)) else snapshot
        }
        return if (retained) snapshot else snapshot.copy(messageGroups = snapshot.messageGroups + wait.group)
    }

    fun clear() {
        val group = waiting?.group ?: return
        retire()
        val snapshot = state.value
        if (snapshot.messageGroups.lastOrNull() === group) {
            state.value = snapshot.copy(messageGroups = snapshot.messageGroups.dropLast(1))
        }
    }

    private fun retire() {
        waiting = null
        expiry?.cancel()
        expiry = null
    }
}
