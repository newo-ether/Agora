package com.newoether.agora.data.repository

import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.local.ConversationSettingsTransferDao
import com.newoether.agora.data.local.ConversationSettingsImportTransferEntity
import com.newoether.agora.data.local.ConversationSettingsTransferEntity
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/** Completes Room-backed conversation settings transfers into DataStore eventually. */
class ConversationSettingsTransferCoordinator(
    private val transfers: ConversationSettingsTransferDao,
    private val settings: SettingsRepository,
) {
    private val transferMutex = Mutex()

    suspend fun complete(conversationId: String): Boolean = transferMutex.withLock {
        settings.awaitInitialLoad()
        val transfer = transfers.getConversationSettingsTransfer(conversationId)
            ?: return@withLock false
        applyTransfer(transfer)
    }

    suspend fun completeImport(transferId: String): Boolean = transferMutex.withLock {
        settings.awaitInitialLoad()
        val transfer = transfers.getConversationSettingsImportTransfer()
            ?.takeIf { it.transferId == transferId }
            ?: return@withLock false
        applyImportTransfer(transfer)
    }

    suspend fun completePendingImport(): Boolean = transferMutex.withLock {
        settings.awaitInitialLoad()
        val transfer = transfers.getConversationSettingsImportTransfer()
            ?: return@withLock false
        applyImportTransfer(transfer)
    }

    suspend fun replayPending(): Int = transferMutex.withLock {
        try {
            settings.awaitInitialLoad()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            reportDeferredReplay("Unable to load pending conversation settings transfers", error)
            return@withLock 0
        }

        var completed = 0
        val importTransfer = try {
            transfers.getConversationSettingsImportTransfer()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            reportDeferredReplay("Unable to load pending imported conversation settings", error)
            return@withLock 0
        }
        if (importTransfer != null) {
            try {
                if (!applyImportTransfer(importTransfer)) return@withLock completed
                completed += 1
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                reportDeferredReplay("Deferred imported conversation settings transfer", error)
                return@withLock completed
            }
        }

        val pending = try {
            transfers.getPendingConversationSettingsTransfers()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            reportDeferredReplay("Unable to load pending New Chat settings transfers", error)
            return@withLock completed
        }
        pending.forEach { transfer ->
            try {
                if (applyTransfer(transfer)) completed += 1
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                reportDeferredReplay(
                    "Deferred New Chat settings transfer for ${transfer.conversationId}",
                    error,
                )
            }
        }
        completed
    }

    private suspend fun applyTransfer(transfer: ConversationSettingsTransferEntity): Boolean {
        val decoded = transfer.settingsJson?.let { raw ->
            Json.decodeFromString<ConversationSettings>(raw)
        }
        settings.setConversationSettingsAndAwait(transfer.conversationId, decoded)
        return transfers.acknowledgeConversationSettingsTransfer(
            transfer.conversationId, transfer.settingsJson,
        ) == 1
    }

    private suspend fun applyImportTransfer(transfer: ConversationSettingsImportTransferEntity): Boolean {
        val decoded = Json.decodeFromString<Map<String, ConversationSettings>>(transfer.settingsJson)
        settings.applyConversationSettingsImportAndAwait(
            imported = decoded,
            replace = transfer.mode == ConversationSettingsImportTransferEntity.MODE_REPLACE,
        )
        return transfers.deleteConversationSettingsImportTransfer(transfer.transferId) == 1
    }

    private fun reportDeferredReplay(message: String, error: Exception) {
        // android.util.Log is unavailable in local JVM tests, so logging cannot affect replay.
        runCatching { DebugLog.w("ConversationSettingsTransfer", message, error) }
    }
}
