package com.newoether.agora.api.openai

import com.newoether.agora.api.OpenAiMessage
import com.newoether.agora.api.ProviderConfig

// GPT-6.2+ renders top-level instructions after all cacheable input.
// https://developers.openai.com/api/docs/guides/prompt-caching
private val gptVersion = Regex("""^gpt-(\d+)(?:[.-](\d{1,2}))?(?:-|$)""", RegexOption.IGNORE_CASE)

internal fun usesInstructionSuffix(model: String) = modelAtLeast(model, 6, 2)

internal fun modelAtLeast(model: String, requiredMajor: Int, requiredMinor: Int): Boolean {
    val parts = gptVersion.find(model)?.groupValues ?: return false
    val major = parts[1].toIntOrNull() ?: return false
    val minor = parts[2].toIntOrNull() ?: 0
    return major > requiredMajor || (major == requiredMajor && minor >= requiredMinor)
}

/** Keep guidance in the prefix on both transports. Preserve relay IDs and opt-outs. */
internal fun BaseOpenAiProvider.withCacheableGuidance(
    messages: List<OpenAiMessage>,
    config: ProviderConfig,
): List<OpenAiMessage> {
    val model = when (this) {
        is OpenAiProvider -> config.modelId
        is CustomOpenAiProvider -> if (config.promptCacheKey.isNullOrBlank()) return messages
            else config.modelId.substringAfterLast('/')
        else -> return messages // Account has its own stateless Responses adapter.
    }
    if (!usesInstructionSuffix(model)) return messages
    return messages.map { if (it.role == "system") it.copy(role = "developer") else it }
}
