package com.newoether.agora.data.local

import androidx.room.Query

/**
 * The replay worker can only read and acknowledge durable transfers.
 * Graph writers retain both upserts on [ChatDao] inside the original Room transactions.
 */
interface ConversationSettingsTransferDao {
    @Query("SELECT * FROM conversation_settings_transfer WHERE conversationId = :conversationId")
    suspend fun getConversationSettingsTransfer(
        conversationId: String,
    ): ConversationSettingsTransferEntity?

    @Query("SELECT * FROM conversation_settings_transfer ORDER BY conversationId")
    suspend fun getPendingConversationSettingsTransfers(): List<ConversationSettingsTransferEntity>

    /** A graph writer can supersede this row while DataStore is suspended. IS also matches NULL. */
    @Query("""
        DELETE FROM conversation_settings_transfer
        WHERE conversationId = :conversationId AND settingsJson IS :settingsJson
    """)
    suspend fun acknowledgeConversationSettingsTransfer(conversationId: String, settingsJson: String?): Int

    @Query("SELECT * FROM conversation_settings_import_transfer WHERE id = 0")
    suspend fun getConversationSettingsImportTransfer(): ConversationSettingsImportTransferEntity?

    @Query(
        """
        DELETE FROM conversation_settings_import_transfer
        WHERE id = 0 AND transferId = :transferId
        """
    )
    suspend fun deleteConversationSettingsImportTransfer(transferId: String): Int
}
