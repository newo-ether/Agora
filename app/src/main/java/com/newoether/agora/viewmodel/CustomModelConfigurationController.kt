package com.newoether.agora.viewmodel

import com.newoether.agora.data.CustomEndpointProtocol
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.ModelContextEdit
import com.newoether.agora.data.WelcomeProvider
import com.newoether.agora.data.ProviderEditorDraft
import com.newoether.agora.data.ProviderEditorStore
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.SettingsModelPreferenceStore
import com.newoether.agora.data.repository.ProviderSettings
import com.newoether.agora.data.repository.replaceConfiguredModelReferences
import com.newoether.agora.model.ModelId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Owns custom Provider configuration and serialized custom-model reference migrations. */
internal class CustomModelConfigurationController(
    private val providers: ProviderEditorStore,
    private val conversations: ConversationRepository,
    private val models: SettingsModelPreferenceStore,
    private val providerSettings: ProviderSettings,
    private val scope: CoroutineScope,
    private val onModelReferenceReplaced: (oldModelId: String, newModelId: String?) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutationMutex = Mutex()

    // Admit edits in the caller's order and let navigation close without cancelling the save.
    private fun <T> submit(edit: suspend () -> T) =
        scope.async(start = CoroutineStart.UNDISPATCHED) {
            ensureActive()
            mutationMutex.withLock { edit() }
        }

    fun configureFromWelcome(
        expected: WelcomeProvider, url: String?, key: String?, protocol: CustomEndpointProtocol?,
    ) = submit { providers.onboard(expected, url, key, protocol) }

    fun renameProvider(expected: CustomProviderConfig, newName: String) =
        submit { providers.rename(expected, newName.trim()) }

    fun deleteProvider(expected: CustomProviderConfig) = submit { providers.delete(expected) }

    /** Explicit Save of a remote Provider detail page, built-in or custom. */
    suspend fun commitProviderEditor(start: ProviderEditorDraft, draft: ProviderEditorDraft) =
        mutationMutex.withLock { providers.commit(start, draft) }

    /** Explicit Save of the add route, which is the same full editor with no Provider yet. */
    suspend fun createProviderFromEditor(draft: ProviderEditorDraft) =
        mutationMutex.withLock { providers.create(draft) }

    fun updateModel(
        oldModelId: String,
        provider: String,
        modelId: String,
        alias: String,
        showProviderName: Boolean? = null,
        contextEdit: ModelContextEdit? = null,
    ) {
        val normalizedProvider = providerSettings.stableReference(provider)
        val normalizedModelId = modelId.trim()
        if (normalizedProvider.isEmpty() || normalizedModelId.isEmpty()) return
        val newModelId = ModelId(normalizedProvider, normalizedModelId).prefixed

        replace(oldModelId, newModelId, alias, showProviderName, contextEdit)
    }

    fun deleteModel(modelId: String) = replace(modelId, null, "", null, null)

    private fun replace(
        oldId: String,
        nextId: String?,
        alias: String,
        showProviderName: Boolean?,
        contextEdit: ModelContextEdit?,
    ) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            ensureActive()
            mutationMutex.withLock {
                withContext(ioDispatcher) {
                    // Only the transaction sees the current model set. A rejected edit must
                    // never rewrite a conversation or the active chat projection.
                    if (!models.replaceCustomModel(oldId, nextId, alias, showProviderName, contextEdit)) {
                        return@withContext
                    }
                    if (oldId != nextId) {
                        conversations.replaceConfiguredModelReferences(oldId, nextId)
                        onModelReferenceReplaced(oldId, nextId)
                    }
                }
            }
        }
    }
}
