package com.newoether.agora.data.repository

import com.newoether.agora.data.local.ChatDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal fun decodeStoredSelections(raw: String?): Map<String?, String> {
    if (raw.isNullOrBlank()) return emptyMap()
    return runCatching {
        Json.decodeFromString<Map<String, String>>(raw)
            .mapKeys { if (it.key == "null") null else it.key }
    }.getOrDefault(emptyMap())
}

internal fun encodeStoredSelections(selections: Map<String?, String>): String =
    Json.encodeToString(selections.mapKeys { it.key ?: "null" })

/** Persists branch selection maps through the repository's existing DAO. */
internal class ConversationBranchSelections(private val chatDao: ChatDao) {
    suspend fun saveBranchSelections(
        conversationId: String,
        selections: Map<String?, String>,
    ) = withContext(Dispatchers.Default) {
        val conversation = chatDao.getConversation(conversationId) ?: return@withContext
        val json = encodeStoredSelections(selections)
        if (conversation.selectedBranchesJson != json) {
            check(
                chatDao.updateMessageBranchSelections(
                    conversationId = conversationId,
                    selectedBranchesJson = json,
                    at = System.currentTimeMillis(),
                ) == 1
            ) { "Conversation $conversationId disappeared during message branch selection" }
        }
    }

    suspend fun restoreBranchSelections(
        conversationId: String,
    ): Map<String?, String> = withContext(Dispatchers.Default) {
        decodeStoredSelections(chatDao.getConversation(conversationId)?.selectedBranchesJson)
    }

    suspend fun saveRunBranchSelections(
        conversationId: String,
        selections: Map<String?, String>,
    ) = withContext(Dispatchers.Default) {
        val conversation = chatDao.getConversation(conversationId) ?: return@withContext
        val stored = encodeStoredSelections(selections)
        if (conversation.selectedRunBranchesJson != stored) {
            check(
                chatDao.updateRunBranchSelections(
                    conversationId = conversationId,
                    selectedRunBranchesJson = stored,
                    at = System.currentTimeMillis(),
                ) == 1
            ) { "Conversation $conversationId disappeared during Run branch selection" }
        }
    }

    suspend fun restoreRunBranchSelections(
        conversationId: String,
    ): Map<String?, String> = withContext(Dispatchers.Default) {
        decodeStoredSelections(chatDao.getConversation(conversationId)?.selectedRunBranchesJson)
    }

    /** Persists Run and legacy message selection maps in the same row update. */
    suspend fun selectRunBranch(
        conversationId: String,
        parentRunId: String?,
        runId: String,
        messageSelections: Map<String?, String>,
    ) = withContext(Dispatchers.Default) {
        val runSelections = restoreRunBranchSelections(conversationId).toMutableMap()
        runSelections[parentRunId] = runId
        check(
            chatDao.updateBranchSelections(
                conversationId = conversationId,
                selectedBranchesJson = encodeStoredSelections(messageSelections),
                selectedRunBranchesJson = encodeStoredSelections(runSelections),
                at = System.currentTimeMillis(),
            ) == 1
        ) { "Conversation $conversationId disappeared during branch selection" }
    }
}
