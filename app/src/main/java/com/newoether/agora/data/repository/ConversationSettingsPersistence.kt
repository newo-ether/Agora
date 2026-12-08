package com.newoether.agora.data.repository

import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.SettingsManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Owns durable per-conversation generation-override persistence and its optimistic in-memory
 * projection, split from [SettingsRepository] as one transactional responsibility. Every write
 * funnels through the single write mutex, applies to the shared [state] first, and reconciles
 * that projection from the durable store when a DataStore write fails or is cancelled — so a
 * failed write can never leave the UI showing settings that were never persisted.
 */
internal class ConversationSettingsPersistence(
    private val settingsManager: SettingsManager,
    private val scope: CoroutineScope,
    private val touchConversationData: suspend (String) -> Unit,
) {
    /** Shared with the repository's hot `conversationSettings` flow publication. */
    val state = ConversationSettingsState()
    private val writeMutex = Mutex()

    fun set(convId: String, settings: ConversationSettings?) {
        persist(state.set(convId, settings))
    }

    suspend fun setAndAwait(convId: String, settings: ConversationSettings?) {
        persistWrite(state.set(convId, settings))
    }

    suspend fun applyImportAndAwait(
        imported: Map<String, ConversationSettings>,
        replace: Boolean,
    ) {
        writeMutex.withLock {
            val updated = state.applyImport(imported, replace)
            try {
                settingsManager.saveConversationSettingsMap(updated)
                state.acceptPersisted(updated)
            } catch (cancelled: CancellationException) {
                val persisted = withContext(NonCancellable) {
                    runCatching { settingsManager.conversationSettings.first() }.getOrNull()
                }
                persisted?.let(state::acceptPersisted)
                throw cancelled
            } catch (error: Exception) {
                runCatching { settingsManager.conversationSettings.first() }
                    .getOrNull()
                    ?.let(state::acceptPersisted)
                throw error
            }
        }
    }

    fun update(convId: String, update: (ConversationSettings) -> ConversationSettings) {
        persist(state.update(convId, update))
    }

    private fun persist(write: ConversationSettingsWrite) {
        scope.launch {
            try {
                persistWrite(write)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The optimistic state is reconciled by persistWrite.
            }
        }
    }

    private suspend fun persistWrite(write: ConversationSettingsWrite) {
        writeMutex.withLock {
            if (!state.isLatest(write)) return@withLock
            try {
                val persisted = settingsManager.saveConversationSettings(
                    conversationId = write.conversationId,
                    settings = write.settings,
                )
                touchConversationData(write.conversationId)
                state.complete(write, persisted)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val persisted = runCatching {
                    settingsManager.conversationSettings.first()
                }.getOrNull()
                state.fail(write, persisted)
                throw error
            }
        }
    }
}
