package com.newoether.agora.viewmodel

import com.newoether.agora.api.LlmProvider
import io.mockk.mockk

internal fun testGenerationAdmissionSnapshot(
    conversationId: String = "conversation",
    runId: String = "run",
    selectedModelId: String = "provider:model",
    contextWindow: Int = 4096,
    apiKey: String = "active-key",
): GenerationAdmissionSnapshot {
    val providerName = selectedModelId.substringBefore(':')
    val provider = mockk<LlmProvider>()
    val context = ToolAdmission(conversationId = conversationId)
    val config = GenerationConfig(
        providerName = providerName,
        modelId = selectedModelId.substringAfter(':'),
        endpoint = GenerationEndpoint(
            apiKey = apiKey,
            baseUrl = "https://provider.invalid",
        ),
        prompt = GenerationPrompt(
            effectiveSystemPrompt = "system",
        ),
        maxContextWindow = contextWindow,
        providerOptions = GenerationProviderOptions(
            codeExecutionEnabled = false,
            googleSearchEnabled = false,
        ),
        reasoning = GenerationReasoning(
            thinkingEnabled = false,
        ),
    )
    return GenerationAdmissionSnapshot(
        conversationId = conversationId,
        runId = runId,
        selectedModelId = selectedModelId,
        config = config,
        providerInstances = mapOf(providerName to provider),
        context = context,
        automaticCompact = AutomaticCompactConfig(
            enabled = true,
            thresholdPercent = 90,
            request = CompactRequest(
                model = selectedModelId,
                prompt = "compact prompt",
                retainLogicalMessages = 3,
            ),
            generationConfig = config,
            providerInstances = mapOf(providerName to provider),
            generationContext = context,
        ),
        titleGenerationEnabled = true,
    )
}
