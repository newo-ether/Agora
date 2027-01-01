package com.newoether.agora.ui.chat.bottombar

import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.modelDisplayName
import com.newoether.agora.data.modelProviderNameShown
import com.newoether.agora.data.providerDisplayName
import com.newoether.agora.data.supportsDeepSeekSearch
import com.newoether.agora.data.thinkingCapabilityForSelectedModel
import com.newoether.agora.model.ModelId
import com.newoether.agora.model.OpenAiServiceTiers
import com.newoether.agora.model.ThinkingResolution
import com.newoether.agora.model.apiModelName
import com.newoether.agora.presentation.EffectiveConversationControls
import com.newoether.agora.ui.common.AgoraHaptics
import com.newoether.agora.util.Constants

/** Labels and provider ordering have to resolve against the same set of custom providers. */
internal class ComposerModelCatalog(
    val selected: String,
    val enabled: Set<String>,
    val aliases: Map<String, String>,
    val showProviders: Map<String, Boolean>,
    val providers: List<CustomProviderConfig>,
    private val providerOrder: List<String>,
) {
    private val id = ModelId.parse(selected)
    private val official = id.providerName == Constants.PROVIDER_OPENAI || id.providerName == Constants.PROVIDER_CHATGPT
    val valid = selected.isNotBlank() && selected in enabled
    val empty = enabled.isEmpty()
    val provider = providerDisplayName(id.providerName, providers)
    val deepSeekSearch = supportsDeepSeekSearch(id.providerName)
    val tiers = OpenAiServiceTiers.availableTiers(id.modelName, officialProvider = official)

    fun mappedTier(tier: String) = OpenAiServiceTiers.mappedTier(tier, id.modelName, officialProvider = official)
    fun thinkingCapability(responsesApi: Boolean) =
        thinkingCapabilityForSelectedModel(selected, providers, responsesApi = responsesApi)

    fun label(model: String, accountTemplate: String? = null) =
        modelDisplayName(model, aliases, providers, modelProviderNameShown(model, showProviders), accountTemplate)

    fun sortedModels(): List<String> {
        val positions = providerOrder.withIndex().associate { (index, name) -> name to index }
        fun providerOf(model: String) = providerDisplayName(ModelId.parse(model).providerName, providers)
        return enabled.sortedWith(compareBy(
            { positions[providerOf(it)] ?: Int.MAX_VALUE },
            { providerOf(it).lowercase() },
            { ModelId.parse(it).apiModelName.lowercase() },
        ))
    }
}

/** A menu and its sheets edit the same owner, applying each delta to the latest stored value. */
internal class ComposerSettingsEditor(
    val controls: EffectiveConversationControls,
    val models: ComposerModelCatalog,
    hasShellDevice: Boolean,
    val toolsCapable: Boolean,
    private val haptics: AgoraHaptics,
    private val write: (String?, (ConversationSettings) -> ConversationSettings) -> Unit,
) {
    val showShell = hasShellDevice && controls.shellAvailable
    val serviceTier = controls.openAiServiceTierState
    val displayedTier = models.mappedTier(serviceTier.tier)
    val capability = models.thinkingCapability(serviceTier.available)
    val thinking = ThinkingResolution.resolve(
        capability, controls.thinkingEnabled, controls.thinkingLevel,
        controls.thinkingBudgetEnabled, controls.thinkingBudgetTokens,
    )
    val effort = thinking.effort ?: capability.nearestEffort(controls.thinkingLevel) ?: controls.thinkingLevel

    private fun update(change: ConversationSettings.() -> ConversationSettings) =
        write(controls.settingsOwnerId, change)

    private fun toggle(enabled: Boolean, change: ConversationSettings.() -> ConversationSettings) {
        haptics.toggle(enabled)
        update(change)
    }

    fun codeExecution(value: Boolean) = toggle(value) { copy(codeExecutionEnabled = value) }
    fun googleSearch(value: Boolean) = toggle(value) { copy(googleSearchEnabled = value) }
    fun nativeSearch(value: Boolean) = toggle(value) { copy(openAiWebSearchEnabled = value) }
    fun webSearch(value: Boolean) = toggle(value) { copy(webSearchEnabled = value) }
    fun shell(value: Boolean) = toggle(value) { copy(shellEnabled = value) }
    fun lowContext(value: Boolean) = toggle(value) { copy(lowContextModeEnabled = value) }
    fun toggleThinking(value: Boolean) = toggle(value) { copy(thinkingEnabled = value) }
    fun level(value: String) = update { copy(thinkingLevel = value) }
    fun toggleBudget(value: Boolean) = toggle(value) { copy(thinkingBudgetEnabled = value) }
    fun tokens(value: Int) = update { copy(thinkingBudgetTokens = value) }
    fun toggleTier(value: Boolean) = toggle(value) { copy(openAiServiceTierEnabled = value) }
    fun tier(value: String) {
        haptics.selection()
        update { copy(openAiServiceTier = OpenAiServiceTiers.normalize(value)) }
    }
}
