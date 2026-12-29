package com.newoether.agora.viewmodel

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Text writes share the draft owner's lock, revision fence and durable attachment snapshot. */
internal suspend fun ComposerOwnerSession.persistText(
    ownerId: String,
    text: String,
    drafts: ComposerDraftController,
    replaceText: Boolean = false,
    reload: suspend () -> Unit,
): Boolean = mutex.withLock {
    // A cancelled waiter must not later replace the current text. Once admitted, finish publication.
    withContext(NonCancellable) {
        val current = state.value
        if (replaceText) {
            if (frozenSubmissionId != null) return@withContext false
            publish(current.copy(text = text))
        } else if (current.text != text) {
            return@withContext false
        }
        val result = drafts.persistForSession(
            session = this@persistText,
            conversationId = ownerId,
            text = text,
            attachments = durable.attachments,
        )
        if (!result.succeeded) return@withContext false
        if (!result.matchesRequested) {
            reload()
            return@withContext false
        }
        durable = durable.copy(text = text, revision = result.revision)
        publish(state.value.copy(revision = result.revision))
        true
    }
}
