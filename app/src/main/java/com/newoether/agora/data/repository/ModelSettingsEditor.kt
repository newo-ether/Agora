package com.newoether.agora.data.repository

import com.newoether.agora.data.ModelContextEdit
import com.newoether.agora.data.providerNameShownByDefault
import com.newoether.agora.model.ModelId
import kotlinx.coroutines.launch

internal fun SettingsRepository.updateModelAlias(
    model: String,
    alias: String,
    showProviderName: Boolean? = null,
    contextEdit: ModelContextEdit? = null,
) {
    scope.launch {
        settingsManager.modelPreferenceStore.updateModelAlias(model, alias, showProviderName, contextEdit)
    }
}

internal fun SettingsRepository.addCustomModel(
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
    scope.launch {
        settingsManager.modelPreferenceStore.addCustomModel(
            modelId, alias, showProviderName ?: providerNameShownByDefault(modelId), contextEdit,
        )
    }
}
