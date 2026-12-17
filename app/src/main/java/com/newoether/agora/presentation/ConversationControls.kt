package com.newoether.agora.presentation

import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.isResponsesApiEnabledForProvider
import com.newoether.agora.data.supportsDeepSeekSearch
import com.newoether.agora.model.ContextBudget
import com.newoether.agora.model.OpenAiServiceTiers
import com.newoether.agora.util.Constants

internal data class EffectiveConversationControls(
    val settingsOwnerId: String?,
    val codeExecutionEnabled: Boolean,
    val googleSearchEnabled: Boolean,
    val thinkingEnabled: Boolean,
    val thinkingLevel: String,
    val thinkingBudgetEnabled: Boolean,
    val thinkingBudgetTokens: Int,
    val openAiWebSearchAvailable: Boolean,
    val openAiWebSearchEnabled: Boolean,
    val openAiServiceTierState: OpenAiConversationServiceTierState,
    val webSearchAvailable: Boolean,
    val webSearchEnabled: Boolean,
    val shellAvailable: Boolean,
    val shellEnabled: Boolean,
    val showLowContextMode: Boolean,
    val lowContextModeEnabled: Boolean,
    val contextWindow: Int,
    /** Tool groups this conversation hides; a save in the tool selector changes request cost. */
    val disabledToolGroups: Set<String>,
)

/** New Chat owns its settings even while the previous conversation id remains under transition. */
internal fun conversationSettingsOwnerId(
    isNewChatMode: Boolean,
    currentConversationId: String?,
): String? = currentConversationId.takeUnless { isNewChatMode }

internal val advancedMaxTokensPresets = intArrayOf(256, 512, 1024, 2048, 4096, 8192, 16384, 32768, 65536, 131072)

/** Applies only the editor's six fields to the current settings, not its opening tool snapshot. */
internal fun ConversationSettings.withGenerationParameters(draft: ConversationSettings) = copy(
    contextWindow = draft.contextWindow?.let(ContextBudget::normalize),
    temperature = draft.temperature,
    maxTokens = draft.maxTokens,
    topP = draft.topP,
    frequencyPenalty = draft.frequencyPenalty,
    presencePenalty = draft.presencePenalty,
)

internal fun validGenerationParameters(draft: ConversationSettings): Boolean =
    // The context budget has no fixed upper bound: the selected model's native window is the
    // effective ceiling (ContextBudget.effectiveTokens), so a stored preference above it stays
    // valid and is re-clamped whenever a different (smaller) model is selected.
    (draft.contextWindow == null || draft.contextWindow >= ContextBudget.MIN_TOKENS) &&
    (draft.maxTokens == null || draft.maxTokens > 0) &&
    listOf(draft.temperature to 0f..2f, draft.topP to 0f..1f,
        draft.frequencyPenalty to -2f..2f, draft.presencePenalty to -2f..2f).all { (value, range) ->
        value == null || (value.isFinite() && value in range)
    }

/** Pure projection shared by Compose and a connection-local WebUI composer. */
internal fun resolveEffectiveConversationControls(
    settingsOwnerId: String?,
    conversationOverride: ConversationSettings?,
    global: ConversationSettings,
    selectedProviderName: String,
    openAiResponsesApiEnabled: Boolean,
    customProviders: List<CustomProviderConfig>,
    selectedModel: String = "",
    /** Selected model's native window from provider metadata; null stays unknown. */
    nativeContextWindow: Int? = null,
): EffectiveConversationControls {
    val isEmbeddedLocalModel = selectedProviderName == Constants.PROVIDER_LOCAL
    val thinking = conversationOverride?.thinkingEnabled ?: requireNotNull(global.thinkingEnabled)
    val deepSeek = supportsDeepSeekSearch(selectedProviderName)
    val flash = deepSeek && com.newoether.agora.api.openai.supportsDeepSeekWebSearch(
        com.newoether.agora.model.ModelId.parse(selectedModel).modelName,
    )

    return EffectiveConversationControls(
        settingsOwnerId = settingsOwnerId,
        codeExecutionEnabled = conversationOverride?.codeExecutionEnabled ?: requireNotNull(global.codeExecutionEnabled),
        googleSearchEnabled = conversationOverride?.googleSearchEnabled ?: requireNotNull(global.googleSearchEnabled),
        thinkingEnabled = thinking,
        thinkingLevel = conversationOverride?.thinkingLevel ?: requireNotNull(global.thinkingLevel),
        thinkingBudgetEnabled =
            conversationOverride?.thinkingBudgetEnabled ?: requireNotNull(global.thinkingBudgetEnabled),
        thinkingBudgetTokens =
            conversationOverride?.thinkingBudgetTokens ?: requireNotNull(global.thinkingBudgetTokens),
        openAiWebSearchAvailable = if (deepSeek) flash else isResponsesApiEnabledForProvider(
            selectedProviderName,
            openAiResponsesApiEnabled,
            customProviders,
        ),
        openAiWebSearchEnabled = (conversationOverride?.openAiWebSearchEnabled ?: true) &&
            (!deepSeek || (flash && thinking)),
        openAiServiceTierState = resolveOpenAiConversationServiceTier(
            requireNotNull(global.openAiServiceTierEnabled),
            requireNotNull(global.openAiServiceTier),
            conversationOverride,
            selectedProviderName,
            openAiResponsesApiEnabled,
            customProviders,
        ),
        webSearchAvailable = requireNotNull(global.webSearchEnabled),
        webSearchEnabled = requireNotNull(global.webSearchEnabled) && (conversationOverride?.webSearchEnabled ?: true),
        shellAvailable = requireNotNull(global.shellEnabled),
        shellEnabled = requireNotNull(global.shellEnabled) && (conversationOverride?.shellEnabled ?: true),
        showLowContextMode = isEmbeddedLocalModel,
        lowContextModeEnabled = isEmbeddedLocalModel &&
            (conversationOverride?.lowContextModeEnabled ?: requireNotNull(global.lowContextModeEnabled)),
        // The effective budget follows the selected model: an unset budget adopts the native
        // window, an explicit user cap is clamped to it, and unknown metadata keeps the legacy
        // default/ceiling behavior.
        contextWindow = ContextBudget.effectiveTokens(
            userBudget = conversationOverride?.contextWindow ?: global.contextWindow,
            nativeWindow = nativeContextWindow,
        ),
        disabledToolGroups = conversationOverride?.disabledToolGroups.orEmpty(),
    )
}

internal data class OpenAiConversationServiceTierState(
    val available: Boolean,
    val enabled: Boolean,
    val tier: String,
)

internal fun resolveOpenAiConversationServiceTier(
    globalEnabled: Boolean,
    globalTier: String,
    conversationOverride: ConversationSettings?,
    providerName: String,
    builtInOpenAiResponsesEnabled: Boolean,
    customProviders: List<CustomProviderConfig>,
): OpenAiConversationServiceTierState = OpenAiConversationServiceTierState(
    available = isResponsesApiEnabledForProvider(
        providerName = providerName,
        builtInOpenAiEnabled = builtInOpenAiResponsesEnabled,
        customProviders = customProviders,
    ),
    enabled = conversationOverride?.openAiServiceTierEnabled ?: globalEnabled,
    tier = OpenAiServiceTiers.normalize(
        conversationOverride?.openAiServiceTier ?: globalTier,
    ),
)
