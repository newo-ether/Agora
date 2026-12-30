package com.newoether.agora.viewmodel

import com.newoether.agora.api.ProviderConfig
import com.newoether.agora.api.resolveRequest
import com.newoether.agora.api.util.ContextTokenEstimator
import com.newoether.agora.api.util.tokens.FixedContextComposition

/** Owns fixed-context pricing for preview and Compact using the dispatch tool-definition source. */
internal class GenerationContextAccounting(
    private val toolDefinitions: GenerationToolDefinitionSource,
) {
    private fun definitions(config: GenerationConfig, context: ToolAdmission) =
        if (config.lowContextModeEnabled) toolDefinitions.minimalDefinitions(context)
        else toolDefinitions.definitions(context)

    fun fixedContextTokenCost(config: GenerationConfig, context: ToolAdmission): Int =
        ContextTokenEstimator.forModel(
            config.modelId, com.newoether.agora.api.LocalModelRuntime::exactTokenCountOrNull,
        ).estimateFixed(
            systemPrompt = config.prompt.effectiveSystemPrompt,
            tools = definitions(config, context),
            initialUserPrompt = config.prompt.initialUserPrompt,
            codeExecutionEnabled = config.providerOptions.codeExecutionEnabled,
            googleSearchEnabled = config.providerOptions.googleSearchEnabled,
            openAiWebSearchEnabled = config.providerOptions.openAiWebSearchEnabled,
        )

    fun fixedContextComposition(
        config: GenerationConfig,
        context: ToolAdmission,
    ): FixedContextComposition = ContextTokenEstimator.forModel(
        config.modelId, com.newoether.agora.api.LocalModelRuntime::exactTokenCountOrNull,
    ).estimateFixedComposition(
        systemPrompt = config.prompt.effectiveSystemPrompt,
        tools = definitions(config, context),
        initialUserPrompt = config.prompt.initialUserPrompt,
        codeExecutionEnabled = config.providerOptions.codeExecutionEnabled,
        googleSearchEnabled = config.providerOptions.googleSearchEnabled,
        openAiWebSearchEnabled = config.providerOptions.openAiWebSearchEnabled,
    )

    fun includesAssistantReasoning(config: GenerationConfig, context: ToolAdmission): Boolean =
        config.includesAssistantReasoning { definitions(config, context).isNotEmpty() }

    suspend fun resolvedFixedContextTokenCost(
        config: GenerationConfig,
        context: ToolAdmission,
    ): Int {
        val resolver = config.prompt.requestResolver ?: return fixedContextTokenCost(config, context)
        val tools = definitions(config, context)
        val providerConfig = ProviderConfig(
            apiKey = config.endpoint.apiKey,
            modelId = config.modelId,
            anthropicCacheEnabled = config.providerOptions.anthropicCacheEnabled,
            anthropicCacheTtl = config.providerOptions.anthropicCacheTtl,
            maxContextWindow = config.maxContextWindow,
            codeExecutionEnabled = config.providerOptions.codeExecutionEnabled,
            googleSearchEnabled = config.providerOptions.googleSearchEnabled,
            openAiWebSearchEnabled = config.providerOptions.openAiWebSearchEnabled,
            tools = tools,
            includeImages = true,
            includeAssistantReasoning = includesAssistantReasoning(config, context),
            replayReasoningInHistory = config.reasoning.replayReasoningInHistory,
            requestResolver = resolver,
        )
        val resolvedRequest = providerConfig.resolveRequest(emptyList())
        return ContextTokenEstimator.forModel(
            config.modelId, com.newoether.agora.api.LocalModelRuntime::exactTokenCountOrNull,
        ).estimateFixed(
            systemPrompt = resolvedRequest.systemPrompt,
            tools = tools,
            initialUserPrompt = config.prompt.initialUserPrompt,
            codeExecutionEnabled = config.providerOptions.codeExecutionEnabled,
            googleSearchEnabled = config.providerOptions.googleSearchEnabled,
            openAiWebSearchEnabled = config.providerOptions.openAiWebSearchEnabled,
        )
    }
}

/** DeepSeek consumes reasoning for all tool-bearing requests, including server-only search. */
internal inline fun GenerationConfig.includesAssistantReasoning(hasClientTools: () -> Boolean): Boolean =
    reasoning.replayReasoningInHistory || (
        !providerOptions.responsesApiEnabled && reasoning.thinkingEnabled &&
            (com.newoether.agora.data.supportsDeepSeekSearch(providerName) ||
                com.newoether.agora.api.openai.isDeepSeekModel(modelId)) &&
            (providerOptions.openAiWebSearchEnabled || hasClientTools())
        )
