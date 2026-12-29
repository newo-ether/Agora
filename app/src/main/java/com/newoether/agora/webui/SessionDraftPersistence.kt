package com.newoether.agora.webui

import com.newoether.agora.data.local.NewChatPersistEntity
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.requireCurrentDraft
import com.newoether.agora.data.repository.decodeSelectedAttachments
import com.newoether.agora.data.repository.removedReclaimablePaths
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.util.AttachmentFiles
import com.newoether.agora.viewmodel.ComposerDraftPersistence
import com.newoether.agora.viewmodel.ConversationWorkspaceDraft
import java.util.concurrent.ConcurrentHashMap

/** Browser drafts: kept for the connection only, never written to the phone's Room drafts. */
internal class SessionDraftPersistence(private val conversations: ConversationRepository) : ComposerDraftPersistence {
    private val drafts = ConcurrentHashMap<String, ConversationWorkspaceDraft>()
    // The controller serializes each owner. Distinct browser drafts retain independent live paths.
    private val fileOwners = ConcurrentHashMap<String, Any>()
    fun ownerIds(): List<String> = drafts.keys.toList()
    fun clear() {
        fileOwners.values.forEach(AttachmentFiles::releaseLivePaths)
        fileOwners.clear()
        drafts.clear()
    }

    override suspend fun loadDraft(ownerId: String): ConversationWorkspaceDraft =
        drafts[ownerId] ?: ConversationWorkspaceDraft(text = "", attachmentsJson = null)

    override suspend fun updateDraft(
        ownerId: String,
        text: String,
        attachmentsJson: String?,
        expected: ConversationWorkspaceDraft?,
    ) {
        val before = loadDraft(ownerId)
        requireCurrentDraft(expected == null || before == expected)
        if (before.attachmentsJson != attachmentsJson) {
            val previous = before.attachmentsJson.decodeSelectedAttachments()
            val next = attachmentsJson.decodeSelectedAttachments()
            check(before.attachmentsJson == null || previous != null)
            check(attachmentsJson == null || next != null)
            // Keep old paths live while scheduling their removal.
            val removed = previous.orEmpty().removedReclaimablePaths(next)
            if (removed.isNotEmpty()) conversations.deleteUnreferencedDraftAttachmentFiles(
                removed.map { SelectedAttachment(uri = it, type = "file", localPath = it) },
            )
            val token = fileOwners.computeIfAbsent(ownerId) { Any() }
            AttachmentFiles.setLivePaths(token, AttachmentFiles.ownedPaths(next.orEmpty()))
        }
        drafts[ownerId] = ConversationWorkspaceDraft(text, attachmentsJson)
    }

    override suspend fun clearAcceptedDraft(
        ownerId: String,
        reclaimAttachments: Boolean,
        expectedWorkspace: NewChatPersistEntity?,
        expected: ConversationWorkspaceDraft?,
    ) {
        val current = loadDraft(ownerId)
        requireCurrentDraft(expected == null || current == expected)
        val attachments = current.attachmentsJson.decodeSelectedAttachments()
        check(current.attachmentsJson == null || attachments != null)
        if (reclaimAttachments && !attachments.isNullOrEmpty()) {
            conversations.deleteUnreferencedDraftAttachmentFiles(attachments)
        }
        drafts.remove(ownerId)
        fileOwners.remove(ownerId)?.let(AttachmentFiles::releaseLivePaths)
    }
}
