package com.newoether.agora.data.repository

import com.newoether.agora.data.ModelContextEdit
import com.newoether.agora.data.SettingsModelPreferenceStore
import com.newoether.agora.data.providerNameShownByDefault
import com.newoether.agora.model.ModelId
import com.newoether.agora.util.Constants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/** All model picker writes enter in tap order. The store resolves membership at commit time. */
internal class ModelSettings(
    private val store: SettingsModelPreferenceStore,
    private val providers: ProviderSettings,
    publication: SettingsFlowPublication,
    scope: CoroutineScope,
) {
    private val writes = SettingWrites(scope)

    val selected: StateFlow<String> = publication.hot(store.selectedModel, Constants.EXAMPLE_MODEL_ID)
    val available: StateFlow<Map<String, List<String>>> = publication.hot(store.availableModels, emptyMap())
    val custom: StateFlow<Set<String>> = publication.hot(store.customModels, emptySet())
    val enabled: StateFlow<Set<String>> = publication.hot(store.enabledModels, emptySet())
    val contexts = publication.hot(store.modelContextWindows, emptyMap())
    val aliases: StateFlow<Map<String, String>> = publication.hot(store.modelAliases, emptyMap())
    val providerNames: StateFlow<Map<String, Boolean>> = publication.hot(store.modelProviderNames, emptyMap())
    val subagentEnabled: StateFlow<Set<String>?> = publication.hot(store.subagentEnabledModels, null)
    val subagentRecommended: StateFlow<String?> = publication.hot(store.subagentRecommendedModel, null)

    fun setEnabled(model: String, enabled: Boolean) = writes.enqueue { store.setEnabled(model, enabled) }
    fun selectDefault(model: String, expected: String) = writes.enqueue { store.selectDefault(model, expected) }
    fun selectWelcome(model: String) = writes.enqueue { store.selectWelcome(model) }

    fun addSubagentModels(models: Set<String>): Job {
        val requested = models.toSet()
        return writes.enqueue { store.addSubagentModels(requested) }
    }

    fun removeSubagentModel(model: String) = writes.enqueue { store.removeSubagentModel(model) }

    fun setSubagentRecommendedModel(model: String?) =
        writes.enqueue { store.saveSubagentRecommendedModel(model) }

    suspend fun allowedSubagents(): Set<String> = store.subagentModelIds.first()

    fun updateModelAlias(
        model: String,
        alias: String,
        showProviderName: Boolean? = null,
        contextEdit: ModelContextEdit? = null,
    ) {
        writes.enqueue {
            store.updateModelAlias(model, alias, showProviderName, contextEdit)
        }
    }

    fun addCustomModel(
        provider: String,
        modelName: String,
        alias: String = "",
        showProviderName: Boolean? = null,
        contextEdit: ModelContextEdit? = null,
    ) {
        val normalizedProvider = providers.stableReference(provider)
        val normalizedName = modelName.trim()
        if (normalizedProvider.isEmpty() || normalizedName.isEmpty()) return
        val modelId = ModelId(normalizedProvider, normalizedName).prefixed
        writes.enqueue {
            store.addCustomModel(
                modelId, alias, showProviderName ?: providerNameShownByDefault(modelId), contextEdit,
            )
        }
    }
}
