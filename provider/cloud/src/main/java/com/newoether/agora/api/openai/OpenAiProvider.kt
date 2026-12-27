package com.newoether.agora.api.openai

import com.newoether.agora.api.*
import com.newoether.agora.api.util.resolvedThinking
import com.newoether.agora.model.ThinkingProviderFamily
import com.newoether.agora.model.ModelConstants as Constants

class OpenAiProvider : BaseOpenAiProvider() {
    override val name: String = Constants.PROVIDER_OPENAI
    override val thinkingProviderFamily = ThinkingProviderFamily.OPENAI
    override val defaultBaseUrl: String = com.newoether.agora.api.ModelServiceUrls.OPENAI

    /**
     * Chat Completions `reasoning_effort` accepts none/minimal/low/medium/high/xhigh/max. "none" is
     * how the API expresses thinking off, and a model documented without an effort selector simply
     * omits the field. The value comes from the model's capability entry, not from a model-name test.
     */
    override fun customizeRequest(request: OpenAiChatRequest, config: ProviderConfig): OpenAiChatRequest {
        val resolved = config.resolvedThinking(ThinkingProviderFamily.OPENAI)
        val effort = if (resolved.disabled) {
            "none".takeIf { resolved.capability.supportsEffort }
        } else {
            resolved.effort
        }
        return if (effort == null) request else request.copy(reasoningEffort = effort)
    }
    // Reasoning/content parsing uses BaseOpenAiProvider's default (reasoning_content + content).
}
