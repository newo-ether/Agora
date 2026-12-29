package com.newoether.agora.data.repository

import com.newoether.agora.api.GenerationRetries
import com.newoether.agora.data.GenerationPreferences
import com.newoether.agora.model.ContextBudget
import com.newoether.agora.model.OpenAiServiceTiers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

internal class GenerationSettings(
    private val store: GenerationPreferences,
    publication: SettingsFlowPublication,
    scope: CoroutineScope,
) {
    private val retryWrites = SettingWrites(scope)
    val retries = publication.hot(store.retries, GenerationRetries())
    fun updateRetries(change: (GenerationRetries) -> GenerationRetries) =
        retryWrites.enqueue { store.editRetries(change) }

    val maxContextWindow = publication.editable(
        store.maxContextWindow, ContextBudget.DEFAULT_TOKENS, store::saveMaxContextWindow,
    )
    val visualizeContextRollout = publication.editable(
        store.visualizeContextRollout, false, store::saveVisualizeContextRollout,
    )
    val codeExecutionEnabled: StateFlow<Boolean> = publication.hot(store.codeExecutionEnabled, false)
    val googleSearchEnabled: StateFlow<Boolean> = publication.hot(store.googleSearchEnabled, false)
    val thinkingEnabled = publication.editable(store.thinkingEnabled, true, store::saveThinkingEnabled)
    val replayReasoningInHistory = publication.editable(
        store.replayReasoningInHistory, false, store::saveReplayReasoningInHistory,
    )
    val thinkingLevel = publication.editable(store.thinkingLevel, "medium", store::saveThinkingLevel)
    val thinkingBudgetEnabled = publication.editable(
        store.thinkingBudgetEnabled, false, store::saveThinkingBudgetEnabled,
    )
    val thinkingBudgetTokens = publication.editable(store.thinkingBudgetTokens, 4096, store::saveThinkingBudgetTokens)
    val openAiServiceTierEnabled = publication.editable(
        store.openAiServiceTierEnabled, false, store::saveOpenAiServiceTierEnabled,
    )
    val openAiServiceTier = publication.editable(
        store.openAiServiceTier, OpenAiServiceTiers.AUTO, store::saveOpenAiServiceTier,
    )
    val defaultTemperature = publication.editable(store.defaultTemperature, null, store::saveDefaultTemperature)
    val defaultMaxTokens = publication.editable(store.defaultMaxTokens, null, store::saveDefaultMaxTokens)
    val defaultTopP = publication.editable(store.defaultTopP, null, store::saveDefaultTopP)
    val defaultFrequencyPenalty = publication.editable(
        store.defaultFrequencyPenalty, null, store::saveDefaultFrequencyPenalty,
    )
    val defaultPresencePenalty = publication.editable(
        store.defaultPresencePenalty, null, store::saveDefaultPresencePenalty,
    )
}
