package com.newoether.agora.data.repository

import com.newoether.agora.data.ConversationPreferences
import com.newoether.agora.data.ConversationSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Serializes optimistic user edits with durable Room transfers and archive replacement. */
internal class ConversationSettingsEditor(
    private val store: ConversationPreferences,
    private val publication: SettingsFlowPublication,
    private val scope: CoroutineScope,
    private val touchConversationData: suspend (String) -> Unit,
) {
    private val settings = ConversationSettingsState()
    private val writes = Mutex()
    val state = settings.state

    init {
        publication.publish(store.values, settings::acceptPersisted)
    }

    suspend fun awaitInitialLoad() = publication.awaitInitialLoad()

    fun set(id: String, value: ConversationSettings?) = submit(settings.set(id, value))

    fun update(id: String, transform: (ConversationSettings) -> ConversationSettings) =
        submit(settings.update(id, transform))

    private fun submit(write: ConversationSettingsWrite) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                ensureActive()
                writes.withLock {
                    if (!settings.isLatest(write)) return@withLock
                    val persisted = commit { store.save(write.conversationId, write.settings) }
                    settings.complete(write, persisted)
                    withContext(NonCancellable) { touchConversationData(write.conversationId) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Existing fire-and-forget API reports the last stored value through state.
            } finally {
                // Includes cancellation before acquiring the write lock. Never discard a newer edit.
                settings.discard(write)
            }
        }
    }

    /** A replay cannot acknowledge uncommitted data, even if a UI edit is already queued. */
    suspend fun setAndAwait(id: String, value: ConversationSettings?) {
        val throughVersion = settings.currentVersion()
        writes.withLock {
            val replay = settings.beginReplay(id, value, throughVersion)
            try {
                val persisted = commit { store.save(id, value) }
                if (replay == null) settings.acceptPersisted(persisted) else settings.complete(replay, persisted)
                withContext(NonCancellable) { touchConversationData(id) }
            } finally {
                if (replay != null) settings.discard(replay)
            }
        }
    }

    suspend fun applyImportAndAwait(imported: Map<String, ConversationSettings>, replace: Boolean) {
        val throughVersion = settings.currentVersion()
        writes.withLock {
            val persisted = commit { store.applyImport(imported, replace) }
            settings.acceptImport(persisted, imported.keys, replace, throughVersion)
        }
    }

    // A cancellation can arrive after the durable write but before its caller resumes.
    // Re-read inside the same write lock, without publishing over a newer optimistic edit.
    private suspend fun commit(
        save: suspend () -> Map<String, ConversationSettings>,
    ): Map<String, ConversationSettings> = try {
        save()
    } catch (error: Exception) {
        withContext(NonCancellable) {
            runCatching { store.values.first() }.getOrNull()?.let(settings::acceptPersisted)
        }
        throw error
    }
}
