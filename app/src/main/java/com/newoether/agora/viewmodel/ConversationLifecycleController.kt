package com.newoether.agora.viewmodel

import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.ConversationDeletionTarget
import com.newoether.agora.data.deletionTarget
import com.newoether.agora.data.repository.ConfirmedDeletion
import com.newoether.agora.util.DebugLog
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates durable conversation metadata changes and deletion cleanup for every client.
 *
 * A deletion is issued by one [ChatClient] (its origin). The origin covers its own page while it
 * shows the conversation; clients still showing it, or one of the Subagent children deleted with
 * it, return to their surviving parent, or New Chat when no parent remains. Clients other than the
 * origin are told why first.
 */
internal class ConversationLifecycleController(
    private val conversations: ConversationRepository,
    private val scope: CoroutineScope,
    private val clients: ChatClients,
    private val stopLoop: suspend (String) -> Unit,
    private val tryWithConversationLock: suspend (String, suspend () -> Unit) -> Boolean,
    private val removeRuntime: (String) -> Unit,
    private val hasProcessOwner: (String) -> Boolean,
    private val stopGeneration: suspend (conversationId: String, origin: ChatClient) -> Unit,
    private val deletedElsewhereText: () -> String,
    private val deletedByParentText: () -> String = deletedElsewhereText,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
) {
    private val pendingDeletes = ConcurrentHashMap<String, Any>()

    fun rename(conversationId: String, newTitle: String) {
        scope.launch {
            conversations.updateConversationTitle(conversationId, newTitle)
        }
    }

    fun setPinned(conversationId: String, pinned: Boolean) {
        scope.launch(ioDispatcher) {
            conversations.setConversationPinned(conversationId, pinned)
        }
    }

    fun delete(
        origin: ChatClient,
        conversationId: String,
        expectedMessageIds: Set<String>? = null,
        onResult: (Boolean) -> Unit = {},
    ): Boolean = deleteChecked(origin, conversationId, null, expectedMessageIds, true, onResult)

    fun deleteLocal(origin: ChatClient, target: ConversationDeletionTarget, onResult: (Boolean) -> Unit): Boolean =
        deleteChecked(origin, target.id, target, null, true, onResult)

    /** Storage and execution history explicitly target the selected device copy. */
    fun deleteDeviceCopy(origin: ChatClient, target: ConversationDeletionTarget, onResult: (Boolean) -> Unit): Boolean =
        deleteChecked(origin, target.id, target, null, false, onResult)

    private fun deleteChecked(
        origin: ChatClient,
        conversationId: String,
        selection: ConversationDeletionTarget?,
        expectedMessageIds: Set<String>?,
        localOnly: Boolean,
        onResult: (Boolean) -> Unit,
    ): Boolean {
        val request = Any()
        if (clients.isSubmissionFrozen(conversationId) || pendingDeletes.putIfAbsent(conversationId, request) != null) {
            runCatching {
                DebugLog.w(
                    "ConversationLifecycle",
                    "Delete rejected for $conversationId: frozen=${clients.isSubmissionFrozen(conversationId)}, pending=${pendingDeletes.containsKey(conversationId)}",
                )
            }
            return false
        }
        val confirmedMessageIds = expectedMessageIds?.toSet()
        val job = scope.launch(ioDispatcher) {
            var deleted = false
            var viewersAtCommit = emptyList<DeletedViewer>()
            var deletedConversationIds = emptyList<String>()
            var parentConversationId: String? = null
            val selectedAtDispatch = origin.openConversationId == conversationId
            var transitionRequestId: Long? = null
            try {
                val owner = selection ?: conversations.getConversation(conversationId)?.deletionTarget() ?: return@launch
                if (selectedAtDispatch) {
                    // This suspends for the overlay fade, so no destructive storage work can begin
                    // until the underlying selected-page loading surface is visible.
                    transitionRequestId = origin.beginTreeMutation(
                        conversationId = conversationId,
                        scrollToTarget = false,
                    )
                }
                if (clients.isSubmissionFrozen(conversationId)) {
                    runCatching {
                        DebugLog.w("ConversationLifecycle", "Delete aborted for $conversationId: submission frozen")
                    }
                    return@launch
                }
                if (!matchesConfirmation(owner, confirmedMessageIds)) {
                    runCatching {
                        DebugLog.w("ConversationLifecycle", "Delete aborted for $conversationId: confirmation mismatch")
                    }
                    return@launch
                }
                // An unopened conversation can still have a durable Run from the previous process.
                // Capture its identity before Stop so a new Run can never be mistaken for that one.
                val processOwner = hasProcessOwner(conversationId)
                val liveBeforeStop = if (!processOwner || owner.dataChangedAt != null)
                    conversations.getLiveRun(conversationId)?.id else null
                val interruptedRunId = liveBeforeStop.takeUnless { processOwner }
                // Stop itself advances a live conversation's export watermark. Keep
                // the creation and task/parent binding across that transition.
                val afterStop = if (liveBeforeStop != null) owner.copy(dataChangedAt = null) else owner
                // Running execution owns the coordinator until its coroutine finishes. Await the
                // canonical Stop barriers outside that lock, including for nonviewed owners.
                stopLoop(conversationId)
                stopGeneration(conversationId, origin)
                val lockAcquired = tryWithConversationLock(conversationId) {
                    if (clients.isSubmissionFrozen(conversationId)) {
                        runCatching {
                            DebugLog.w("ConversationLifecycle", "Delete aborted for $conversationId: submission frozen in lock")
                        }
                        return@tryWithConversationLock
                    }
                    if (!matchesConfirmation(afterStop, confirmedMessageIds)) {
                        runCatching {
                            DebugLog.w("ConversationLifecycle", "Delete aborted for $conversationId: confirmation mismatch in lock")
                        }
                        return@tryWithConversationLock
                    }
                    val live = conversations.getLiveRun(conversationId)
                    if (live != null && interruptedRunId != null && live.id == interruptedRunId &&
                        !hasProcessOwner(conversationId)
                    ) {
                        // The coordinator now excludes execution. Recover only this confirmed owner.
                        conversations.recoverConversationRuntime(conversationId)
                        if (conversations.getLiveRun(conversationId) != null) return@tryWithConversationLock
                        if (clients.isSubmissionFrozen(conversationId) ||
                            !matchesConfirmation(afterStop, confirmedMessageIds)
                        ) return@tryWithConversationLock
                    } else if (live != null) {
                        runCatching {
                            DebugLog.w("ConversationLifecycle", "Delete aborted for $conversationId: live run present")
                        }
                        return@tryWithConversationLock
                    }
                    parentConversationId = afterStop.parentConversationId
                    // Durable deletion also removes this conversation's Subagent children. Their
                    // parent is gone with it, so a viewer of any child settles to New Chat instead
                    // of keeping a selection whose row no longer exists.
                    val childConversationIds = conversations.getSubagentIds(conversationId)
                    viewersAtCommit = childConversationIds.flatMap { childId ->
                        clients.showing(childId).map { viewer ->
                            DeletedViewer(viewer, childId, parentConversationId = null)
                        }
                    } + clients.showing(conversationId).map { viewer ->
                        DeletedViewer(viewer, conversationId, parentConversationId)
                    }
                    conversations.deleteConversation(
                        conversationId, ConfirmedDeletion(afterStop, requireUnshared = localOnly, messageIds = confirmedMessageIds),
                    )
                    deletedConversationIds = childConversationIds + conversationId
                    deleted = true
                }
                if (!lockAcquired) {
                    runCatching {
                        DebugLog.w("ConversationLifecycle", "Delete aborted for $conversationId: conversation lock busy")
                    }
                }
                if (deleted) {
                    deletedConversationIds.forEach(removeRuntime)
                    if (viewersAtCommit.isNotEmpty()) {
                        withContext(mainDispatcher) {
                            viewersAtCommit.forEach { viewer ->
                                if (viewer.client !== origin) viewer.client.showSnackbar(deletedElsewhereText())
                                // The selection owner rejects settlement over a newer selection.
                                viewer.client.settleDeletedConversation(
                                    viewer.conversationId,
                                    viewer.parentConversationId,
                                )
                            }
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                runCatching {
                    DebugLog.e(
                        "ConversationLifecycle",
                        "Failed to delete conversation $conversationId",
                        error,
                    )
                }
            } finally {
                withContext(NonCancellable + mainDispatcher) {
                    pendingDeletes.remove(conversationId, request)
                    if (selectedAtDispatch && (!deleted || viewersAtCommit.none { it.client === origin })) {
                        origin.failTreeMutation(transitionRequestId)
                    }
                    onResult(deleted)
                }
            }
        }
        job.invokeOnCompletion { pendingDeletes.remove(conversationId, request) }
        return true
    }

    /**
     * Deletes an idle Subagent on its parent's agent_delete request. No client issued it, so every
     * client still showing the child is told why and settles to the surviving parent. Unlike
     * [delete] this never stops work: a live Run, frozen submission, concurrent delete or changed
     * ownership rejects the request and leaves the child intact.
     */
    suspend fun deleteIdleSubagent(conversationId: String, parentConversationId: String): Boolean {
        val request = Any()
        if (clients.isSubmissionFrozen(conversationId) || pendingDeletes.putIfAbsent(conversationId, request) != null) {
            return false
        }
        try {
            var deleted = false
            var viewersAtCommit = emptyList<ChatClient>()
            withContext(ioDispatcher) {
                tryWithConversationLock(conversationId) {
                    if (clients.isSubmissionFrozen(conversationId)) return@tryWithConversationLock
                    if (conversations.getLiveRun(conversationId) != null) return@tryWithConversationLock
                    val child = conversations.getConversation(conversationId)
                    if (child?.parentConversationId != parentConversationId) return@tryWithConversationLock
                    viewersAtCommit = clients.showing(conversationId)
                    conversations.deleteConversation(conversationId, ConfirmedDeletion(child.deletionTarget()))
                    deleted = true
                }
            }
            if (deleted) {
                removeRuntime(conversationId)
                if (viewersAtCommit.isNotEmpty()) {
                    withContext(NonCancellable + mainDispatcher) {
                        viewersAtCommit.forEach { viewer ->
                            viewer.showSnackbar(deletedByParentText())
                            viewer.settleDeletedConversation(conversationId, parentConversationId)
                        }
                    }
                }
            }
            return deleted
        } finally {
            pendingDeletes.remove(conversationId, request)
        }
    }

    private suspend fun matchesConfirmation(owner: ConversationDeletionTarget, expectedMessageIds: Set<String>?): Boolean {
        if (!owner.matches(conversations.getConversation(owner.id))) return false
        return expectedMessageIds == null || conversations.getMessageTopologySnapshot(owner.id)
            .mapTo(hashSetOf()) { it.id } == expectedMessageIds
    }
}

/** One client that kept showing a conversation removed by this transaction. */
private data class DeletedViewer(
    val client: ChatClient,
    val conversationId: String,
    val parentConversationId: String?,
)
