package com.newoether.agora.viewmodel

import com.newoether.agora.model.AttachmentImportState
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException

/** Called under the session mutex. A rejected external write is never replayed on a fresh base. */
internal suspend fun ComposerDraftController.persistForSession(
    session: ComposerOwnerSession,
    conversationId: String,
    text: String,
    attachments: List<SelectedAttachment>,
): DraftPersistResult {
    val result = if (session.pendingConflict) {
        DraftPersistResult(session.durable.revision, succeeded = false, matchesRequested = false, conflict = true)
    } else {
        persist(conversationId, session.durable.revision, text, attachments)
    }
    if (result.conflict) reloadConflict(conversationId, session)
    return result
}

/** Reconcile the external owner without applying any old mutation, even when a file ID was reused. */
internal suspend fun ComposerDraftController.reloadConflict(ownerId: String, session: ComposerOwnerSession) {
    session.pendingConflict = true
    val latest = try {
        load(ownerId).toSnapshot()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        DebugLog.w("ChatViewModel", "Failed to refresh changed draft for $ownerId", failure)
        return
    }
    val current = session.state.value
    val loaded = latest.copy(
        textProjectionVersion = current.textProjectionVersion + if (latest.text != current.text) 1L else 0L,
        textProjectionExpectedText = current.text,
    )
    val remaining = loaded.attachments.associateBy { it.localId }
    val transient = current.attachments.filter {
        it.localId in session.transientAttachmentIds && it.localId !in remaining
    }
    // A completion for a replaced file cannot commit under a reused localId. Preserve unrelated
    // transient sources for explicit retry, without letting a stale import append to Room.
    current.attachments.forEach { item ->
        if (remaining[item.localId] != item) session.completeRemovalLocked(item.localId)
    }
    session.transientAttachmentIds.clear()
    session.transientAttachmentIds.addAll(transient.map { it.localId })
    session.durable = loaded
    session.externallyReplacedAt = loaded.revision
    session.pendingConflict = false
    session.publish(loaded.copy(attachments = loaded.attachments + transient.map {
        it.copy(importState = AttachmentImportState.FAILED)
    }))
}

internal fun ComposerOwnerSession.preservedDraft(success: Boolean) = DraftClearResult(
    emptyList(), durable.revision, success, state.value.text, state.value.attachments,
)

/** A completed send may release its original draft. It has no claim on a replacement. */
internal fun ComposerOwnerSession.replacementClearResult(acceptedRevision: Long?): DraftClearResult? {
    if (pendingConflict) return preservedDraft(false)
    val replacement = externallyReplacedAt ?: return null
    if (acceptedRevision == null) return preservedDraft(false)
    return if (acceptedRevision < replacement) preservedDraft(true) else null
}
