package com.newoether.agora.viewmodel

import kotlinx.coroutines.flow.StateFlow

internal data class ProviderModelSyncUiText(
    val failureLabels: ModelSyncFailureLabels,
    val globalProviderName: String,
    val successfulProviders: (Int) -> String,
    val noProviders: String,
    val completed: String,
)

/** Adapts provider model-sync intents and typed outcomes for the settings UI. */
internal class ProviderModelSyncUiAdapter(
    private val controller: ProviderModelSyncController,
    private val text: ProviderModelSyncUiText,
    private val publishMessage: suspend (String) -> Unit,
) {
    val isSyncing: StateFlow<Boolean> get() = controller.isSyncing

    fun fetchAvailableModels(onlyIfChanged: Boolean = false) {
        controller.start(
            request = ProviderModelSyncRequest(
                failureLabels = text.failureLabels,
                globalProviderName = text.globalProviderName,
                onlyIfChanged = onlyIfChanged,
            ),
        ) { outcome ->
            publishMessage(providerModelSyncUiMessage(outcome, text))
        }
    }
}

internal fun providerModelSyncUiMessage(
    outcome: ProviderModelSyncOutcome,
    text: ProviderModelSyncUiText,
): String = providerModelSyncFailureMessage(outcome.failures) ?: when {
    outcome.successfulProviderCount > 0 -> text.successfulProviders(outcome.successfulProviderCount)
    outcome.skippedProviderCount > 0 -> text.noProviders
    else -> text.completed
}
