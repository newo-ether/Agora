package com.newoether.agora.viewmodel

import com.newoether.agora.data.local.NewChatPersistEntity
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.DraftChangedException
import com.newoether.agora.model.AttachmentImportState
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

data class LoadedComposerDraft(
    val text: String,
    val attachments: List<SelectedAttachment>,
    val revision: Long,
    val attachmentsUnreadable: Boolean = false,
)

data class DraftPersistResult(
    val revision: Long,
    val succeeded: Boolean,
    val matchesRequested: Boolean,
    val conflict: Boolean = false,
)

data class DraftClearResult(
    val attachments: List<SelectedAttachment>,
    val revision: Long,
    val succeeded: Boolean,
    val remainingText: String = "",
    val remainingAttachments: List<SelectedAttachment> = emptyList(),
    val conflict: Boolean = false,
)

private data class PersistedComposerDraft(
    val raw: ConversationWorkspaceDraft,
    val attachments: List<SelectedAttachment>,
    val revision: Long,
    val attachmentsUnreadable: Boolean = false,
) {
    val text get() = raw.text

    /** Text-only writes retain even noncanonical JSON, legacy fields and unreadable payloads. */
    fun project(text: String, next: List<SelectedAttachment>): ConversationWorkspaceDraft {
        if (next == attachments) return raw.copy(text = text)
        check(!attachmentsUnreadable) { "Cannot replace unreadable draft attachments" }
        return ConversationWorkspaceDraft(text, next.takeIf { it.isNotEmpty() }?.let { Json.encodeToString(it) })
    }
}

private class RepositoryComposerDraftPersistence(
    private val conversations: ConversationRepository,
) : ComposerDraftPersistence {
    override suspend fun loadDraft(ownerId: String): ConversationWorkspaceDraft =
        conversations.getComposerDraft(ownerId) ?: ConversationWorkspaceDraft("", null)

    override suspend fun updateDraft(
        ownerId: String,
        text: String,
        attachmentsJson: String?,
        expected: ConversationWorkspaceDraft?,
    ) {
        conversations.updateDraft(ownerId, text, attachmentsJson, expected = expected)
    }

    override suspend fun clearAcceptedDraft(
        ownerId: String,
        reclaimAttachments: Boolean,
        expectedWorkspace: NewChatPersistEntity?,
        expected: ConversationWorkspaceDraft?,
    ) {
        conversations.updateDraft(ownerId, "", null, reclaimAttachments, expected)
    }
}

/**
 * Owns the serialized, revision-checked composer-draft cache and its durable projection.
 *
 * This controller has no generation or UI lifecycle authority. Its accepted-clear result only
 * reports attachments whose draft ownership was durably removed; the caller decides whether the
 * accepted input has another owner before asking the repository to reclaim them.
 */
internal class ComposerDraftController(
    private val persistence: ComposerDraftPersistence,
    private val conversations: ConversationRepository,
    private val hydrateAttachment: suspend (SelectedAttachment) -> SelectedAttachment = { it },
) {
    constructor(
        conversations: ConversationRepository,
        hydrateAttachment: suspend (SelectedAttachment) -> SelectedAttachment = { it },
    ) : this(
        persistence = RepositoryComposerDraftPersistence(conversations),
        conversations = conversations,
        hydrateAttachment = hydrateAttachment,
    )
    private val owners = ComposerOwnerLocks()
    private val persistedDrafts = ConcurrentHashMap<String, PersistedComposerDraft>()
    // Never reuse a revision when an owner is released and reopened, even if its text is unchanged.
    private val revisions = AtomicLong()

    /**
     * Persists one revision-checked composer snapshot. Once a write starts it is atomic with
     * respect to cancellation; newer UI snapshots wait behind the mutex instead of overtaking it.
     */
    suspend fun persist(
        conversationId: String,
        expectedRevision: Long,
        text: String,
        attachments: List<SelectedAttachment>,
        explicitlyRemovedAttachments: List<SelectedAttachment> = emptyList(),
    ): DraftPersistResult = withContext(Dispatchers.IO + NonCancellable) {
        owners.withLock(conversationId) {
            val current = try {
                persistedDrafts[conversationId]
                    ?: read(conversationId).also {
                        persistedDrafts[conversationId] = it
                    }
            } catch (e: DraftChangedException) {
                return@withLock conflict(conversationId, expectedRevision)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.e("ChatViewModel", "Failed to read draft for $conversationId", e)
                return@withLock DraftPersistResult(
                    revision = persistedDrafts[conversationId]?.revision ?: expectedRevision,
                    succeeded = false,
                    matchesRequested = false,
                )
            }
            if (current.attachmentsUnreadable && (attachments.isNotEmpty() || explicitlyRemovedAttachments.isNotEmpty())) {
                return@withLock DraftPersistResult(current.revision, succeeded = false, matchesRequested = false)
            }
            if (current.revision != expectedRevision) {
                reclaimAttachments(explicitlyRemovedAttachments)
                return@withLock DraftPersistResult(current.revision, succeeded = true, matchesRequested = false)
            }

            try {
                if (current.text == text && current.attachments == attachments) {
                    // Even a no-op acknowledges a durable write to the UI. Check the exact raw
                    // projection, including attachments that could not be decoded.
                    if (!persistence.isCurrent(conversationId, current.raw)) throw DraftChangedException()
                    reclaimAttachments(explicitlyRemovedAttachments)
                    return@withLock DraftPersistResult(current.revision, succeeded = true, matchesRequested = true)
                }
                val raw = current.project(text, attachments)
                persistence.updateDraft(conversationId, raw.text, raw.attachmentsJson, current.raw)
                val next = current.copy(
                    raw = raw,
                    attachments = attachments,
                    revision = revisions.incrementAndGet(),
                )
                persistedDrafts[conversationId] = next
                // updateDraft already enqueues paths removed from durable ownership.
                reclaimAttachments(explicitlyRemovedAttachments)
                DraftPersistResult(
                    revision = next.revision,
                    succeeded = true,
                    matchesRequested = true,
                )
            } catch (e: DraftChangedException) {
                conflict(conversationId, current.revision)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.e("ChatViewModel", "Failed to persist draft for $conversationId", e)
                DraftPersistResult(
                    revision = current.revision,
                    succeeded = false,
                    matchesRequested = false,
                )
            }
        }
    }

    private fun conflict(ownerId: String, revision: Long): DraftPersistResult {
        evictCached(ownerId)
        return DraftPersistResult(revision, succeeded = false, matchesRequested = false, conflict = true)
    }

    /**
     * A successfully accepted send invalidates every older UI tail-flush by advancing the cached
     * revision only after the draft reference is durably cleared.
     */
    suspend fun clearAccepted(
        conversationId: String,
        reclaimAttachments: Boolean = true,
        acceptedRevision: Long? = null,
        acceptedText: String? = null,
        acceptedAttachmentIds: Set<String>? = null,
        expectedWorkspace: NewChatPersistEntity? = null,
    ): DraftClearResult =
        withContext(Dispatchers.IO + NonCancellable) {
            owners.withLock(conversationId) {
                try {
                    val current = persistedDrafts[conversationId] ?: read(conversationId)
                    if (current.attachmentsUnreadable) {
                        return@withLock DraftClearResult(emptyList(), current.revision, false, current.text)
                    }
                    val preserveNewerText =
                        acceptedRevision != null &&
                            current.revision != acceptedRevision &&
                            current.text != acceptedText
                    val remainingText = current.text.takeIf { preserveNewerText }.orEmpty()
                    val removedAttachments = if (acceptedAttachmentIds == null) {
                        current.attachments
                    } else {
                        current.attachments.filter { it.localId in acceptedAttachmentIds }
                    }
                    val remainingAttachments = if (acceptedAttachmentIds == null) {
                        emptyList()
                    } else {
                        current.attachments.filterNot { it.localId in acceptedAttachmentIds }
                    }
                    val raw = current.project(remainingText, remainingAttachments)
                    if (raw != current.raw) {
                        if (remainingText.isEmpty() && remainingAttachments.isEmpty()) {
                            persistence.clearAcceptedDraft(
                                ownerId = conversationId,
                                reclaimAttachments = reclaimAttachments,
                                expectedWorkspace = expectedWorkspace,
                                expected = current.raw,
                            )
                        } else {
                            persistence.updateDraft(conversationId, raw.text, raw.attachmentsJson, current.raw)
                        }
                    }
                    val revision = revisions.incrementAndGet()
                    persistedDrafts[conversationId] = PersistedComposerDraft(
                        raw = if (raw != current.raw && remainingText.isEmpty() && remainingAttachments.isEmpty()) {
                            ConversationWorkspaceDraft("", null)
                        } else raw,
                        attachments = remainingAttachments,
                        revision = revision,
                    )
                    DraftClearResult(
                        attachments = removedAttachments,
                        revision = revision,
                        succeeded = true,
                        remainingText = remainingText,
                        remainingAttachments = remainingAttachments,
                    )
                } catch (e: DraftChangedException) {
                    val revision = persistedDrafts[conversationId]?.revision ?: 0L
                    evictCached(conversationId)
                    DraftClearResult(emptyList(), revision, succeeded = false, conflict = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    DebugLog.e(
                        "ChatViewModel",
                        "Failed to clear accepted draft for $conversationId",
                        e,
                    )
                    val current = persistedDrafts[conversationId]
                    DraftClearResult(
                        attachments = emptyList(),
                        revision = current?.revision ?: 0L,
                        succeeded = false,
                        remainingText = current?.text.orEmpty(),
                        remainingAttachments = current?.attachments.orEmpty(),
                    )
                }
            }
        }

    /** A no-op persist can otherwise freeze an old snapshot after an external replacement. */
    suspend fun isCurrent(owner: String, revision: Long): Boolean = owners.withLock(owner) {
        val current = persistedDrafts[owner] ?: return@withLock false
        current.revision == revision && !current.attachmentsUnreadable &&
            persistence.isCurrent(owner, current.raw)
    }

    /** Loads and revision-tags the stored draft under the same serialization boundary as writes. */
    suspend fun load(conversationId: String): LoadedComposerDraft = withContext(Dispatchers.IO) {
        owners.withLock(conversationId) {
            val loaded = read(conversationId)
            currentCoroutineContext().ensureActive()
            persistedDrafts[conversationId] = loaded
            LoadedComposerDraft(
                text = loaded.text,
                attachments = loaded.attachments,
                revision = loaded.revision,
                attachmentsUnreadable = loaded.attachmentsUnreadable,
            )
        }
    }

    /** Called only after the last session retain, command and job have left this owner. */
    fun evictCached(conversationId: String) {
        if (persistedDrafts.remove(conversationId) != null) revisions.incrementAndGet()
    }

    private suspend fun read(conversationId: String): PersistedComposerDraft {
        val prior = persistedDrafts[conversationId]
        val draft = persistence.loadDraft(conversationId)
        val priorRevision = when {
            prior == null -> revisions.get()
            prior.raw == draft -> prior.revision
            else -> revisions.incrementAndGet()
        }
        val decoded = try {
            decodeAttachments(draft.attachmentsJson)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DebugLog.w(
                "ChatViewModel",
                "Failed to deserialize draft attachments for $conversationId",
                e,
            )
            if (!persistence.isCurrent(conversationId, draft)) throw DraftChangedException()
            return PersistedComposerDraft(draft, emptyList(), priorRevision, attachmentsUnreadable = true)
        }
        var revision = priorRevision
        var persisted = draft
        if (decoded.migrated) {
            try {
                val raw = Json.encodeToString(decoded.attachments)
                currentCoroutineContext().ensureActive()
                persistence.updateDraft(conversationId, draft.text, raw, draft)
                persisted = draft.copy(attachmentsJson = raw)
                revision = revisions.incrementAndGet()
            } catch (e: DraftChangedException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Keep the normalized attachment visible and retryable in memory. A later load
                // or composer change can retry the durable metadata write.
                DebugLog.w(
                    "ChatViewModel",
                    "Failed to persist legacy attachment upgrade for $conversationId",
                    e,
                )
            }
        }
        if (draft.attachmentsJson != null && persisted === draft && !persistence.isCurrent(conversationId, draft)) {
            throw DraftChangedException()
        }
        return PersistedComposerDraft(
            raw = persisted,
            attachments = decoded.attachments,
            revision = revision,
        )
    }

    private data class DecodedAttachments(
        val attachments: List<SelectedAttachment>,
        val migrated: Boolean,
    )

    /**
     * Old drafts predate importState and canonical private artifacts. Serialization defaults would
     * otherwise turn those records into incomplete READY attachments that Send silently omits.
     */
    private suspend fun decodeAttachments(raw: String?): DecodedAttachments {
        if (raw == null) return DecodedAttachments(emptyList(), migrated = false)
        val elements = Json.parseToJsonElement(raw) as? JsonArray
            ?: error("Draft attachments must be a JSON array")
        var migrated = false
        val ids = mutableSetOf<String>()
        val attachments = elements.map { element ->
            currentCoroutineContext().ensureActive()
            val attachment = Json.decodeFromJsonElement(
                SelectedAttachment.serializer(),
                element,
            )
            require(attachment.localId.isNotBlank() && ids.add(attachment.localId)) { "Ambiguous draft attachment" }
            val hydrated = hydrateAttachment(attachment)
            require(hydrated.localId == attachment.localId) { "Hydration changed draft identity" }
            val objectValue = element as? JsonObject
            val normalized = if (
                objectValue?.containsKey("importState") != false ||
                hydrated.unavailable || hydrated.hasCanonicalReadyArtifact()
            ) {
                hydrated
            } else {
                hydrated.copy(importState = AttachmentImportState.PROCESSING)
            }
            if (normalized != attachment) migrated = true
            normalized
        }
        return DecodedAttachments(attachments, migrated)
    }

    suspend fun reclaimAttachments(attachments: List<SelectedAttachment>) {
        if (attachments.isEmpty()) return
        try {
            conversations.deleteUnreferencedDraftAttachmentFiles(attachments)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The durable reference update already succeeded. A cleanup failure may leak a private
            // file, but must never roll the draft back to a now-invalid attachment.
            DebugLog.w("ChatViewModel", "Failed to reclaim draft attachment files", e)
        }
    }
}
