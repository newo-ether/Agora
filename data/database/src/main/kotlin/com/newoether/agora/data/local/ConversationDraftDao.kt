package com.newoether.agora.data.local

import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

data class ConversationWorkspaceDraft(val text: String, val attachmentsJson: String?)

/** New Chat and saved composer drafts share [ChatDao] and its existing Room transaction. */
interface ConversationDraftDao {
    @Query("SELECT draftText AS text, draftAttachments AS attachmentsJson FROM conversations WHERE id = :id AND $VISIBLE_CONVERSATION")
    suspend fun getComposerDraft(id: String): ConversationWorkspaceDraft?

    @Query("""SELECT c.id AS conversationId,c.dataChangedAt AS backupAt,
        coalesce(d.sharedAt,c.dataChangedAt) AS sharedAt FROM conversations c LEFT JOIN sync_draft_clock d
        ON d.conversationId=c.id AND d.backupAt=c.dataChangedAt WHERE c.id=:id""")
    suspend fun sharedClock(id: String): SyncDraftClock?

    @Upsert
    suspend fun saveDraftClock(clock: SyncDraftClock)

    @Query("UPDATE conversations SET draftText = :text, draftAttachments = :attachments, dataChangedAt = :at WHERE id = :id")
    suspend fun writeDraft(id: String, text: String, attachments: String?, at: Long)

    @Transaction
    suspend fun updateDraft(id: String, text: String, attachments: String?, at: Long) {
        val clock = sharedClock(id) ?: return
        val next = maxOf(at, clock.backupAt + 1)
        writeDraft(id, text, attachments, next)
        saveDraftClock(clock.copy(backupAt = next))
    }

    @Query("SELECT * FROM new_chat_persist WHERE id = 0")
    fun observeNewChatPersist(): Flow<NewChatPersistEntity?>

    @Query("SELECT * FROM new_chat_persist WHERE id = 0")
    suspend fun getNewChatPersist(): NewChatPersistEntity?

    @Upsert
    suspend fun upsertNewChatPersist(entity: NewChatPersistEntity)

    @Query("DELETE FROM new_chat_persist WHERE id = 0")
    suspend fun deleteNewChatPersist(): Int

    @Query(
        """
        DELETE FROM new_chat_persist
        WHERE id = 0
          AND modelId IS :modelId
          AND systemPromptId IS :systemPromptId
          AND conversationSettingsJson IS :conversationSettingsJson
          AND draftText = :draftText
          AND draftAttachments IS :draftAttachments
        """
    )
    suspend fun deleteNewChatPersistIfMatches(
        modelId: String?,
        systemPromptId: String?,
        conversationSettingsJson: String?,
        draftText: String,
        draftAttachments: String?,
    ): Int
}
