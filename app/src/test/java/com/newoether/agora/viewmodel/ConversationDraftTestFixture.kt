package com.newoether.agora.viewmodel

import com.newoether.agora.data.local.NewChatPersistEntity
import com.newoether.agora.data.repository.ConversationDraftPersistence
import com.newoether.agora.model.SelectedAttachment

/** Exercise the Room draft owner without the phone workspace reader or browser lifecycle. */
internal fun roomDraftController(
    drafts: ConversationDraftPersistence,
    hydrateAttachment: suspend (SelectedAttachment) -> SelectedAttachment = { it },
) = ComposerDraftController(
    persistence = RepositoryComposerDraftPersistence(drafts),
    releaseAttachments = drafts::deleteUnreferencedDraftAttachmentFiles,
    hydrateAttachment = hydrateAttachment,
)

private class RepositoryComposerDraftPersistence(
    private val drafts: ConversationDraftPersistence,
) : ComposerDraftPersistence {
    override suspend fun loadDraft(ownerId: String): ConversationWorkspaceDraft =
        drafts.getComposerDraft(ownerId) ?: ConversationWorkspaceDraft("", null)

    override suspend fun updateDraft(
        ownerId: String,
        text: String,
        attachmentsJson: String?,
        expected: ConversationWorkspaceDraft?,
    ) {
        drafts.updateDraft(ownerId, text, attachmentsJson, expected = expected)
    }

    override suspend fun clearAcceptedDraft(
        ownerId: String,
        reclaimAttachments: Boolean,
        expectedWorkspace: NewChatPersistEntity?,
        expected: ConversationWorkspaceDraft?,
    ) {
        drafts.updateDraft(ownerId, "", null, reclaimAttachments, expected)
    }
}
