package com.newoether.agora.data.repository

import com.newoether.agora.data.CustomProviderIdentityMigration
import com.newoether.agora.data.ProviderListStore
import com.newoether.agora.data.SettingsModelPreferenceStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** The migration marker stays in preferences until Room has accepted that exact alias. */
internal class ProviderStartup(
    private val models: SettingsModelPreferenceStore,
    private val conversations: ConversationRepository,
    private val list: ProviderListStore,
    private val awaitSettings: suspend () -> Unit,
) {
    suspend fun prepare() {
        val completed = mutableListOf<CustomProviderIdentityMigration>()
        var firstFailure: Exception? = null
        for (migration in models.normalizeCustomProviderIdentities()) {
            currentCoroutineContext().ensureActive()
            try {
                conversations.renameConfiguredProviderModelReferences(migration.legacyReference, migration.providerId)
                completed += migration
            } catch (cancelled: CancellationException) {
                // Reference rewrites are idempotent. Leave the markers for a subsequent startup.
                throw cancelled
            } catch (error: Exception) {
                if (firstFailure == null) firstFailure = error
            }
        }
        currentCoroutineContext().ensureActive()
        models.clearLegacyCustomProviderNames(completed)
        firstFailure?.let { throw it }
        awaitSettings()
        try {
            // Freeze the legacy-derived list before observing credential changes.
            list.materialize()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The derived list is still readable. A future startup can retry the write.
        }
    }
}
