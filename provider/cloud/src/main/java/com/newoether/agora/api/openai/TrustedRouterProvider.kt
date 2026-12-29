package com.newoether.agora.api.openai

import com.newoether.agora.api.OpenAiChatRequest
import com.newoether.agora.api.ProviderConfig
import com.newoether.agora.api.util.resolvedThinking
import com.newoether.agora.model.ThinkingProviderFamily
import com.newoether.agora.model.ModelConstants as Constants

class TrustedRouterProvider : BaseOpenAiProvider() {
    override val name: String = Constants.PROVIDER_TRUSTED_ROUTER
    override val defaultBaseUrl: String = "https://api.trustedrouter.com/v1"

    /** The full catalog also lists image, audio, video and embedding models. */
    override val modelsPath: String = "models?output_modalities=text"

    /** TrustedRouter takes `reasoning_effort`; `none` turns thinking off where the model allows it. */
    override fun customizeRequest(
        request: OpenAiChatRequest,
        config: ProviderConfig,
    ): OpenAiChatRequest {
        val resolved = config.resolvedThinking(ThinkingProviderFamily.OPENAI_COMPATIBLE)
        val effort = if (resolved.disabled) {
            "none".takeIf { resolved.capability.supportsEffort }
        } else {
            resolved.effort
        }
        return request.copy(reasoningEffort = effort)
    }

    override fun getExtraHeaders(config: ProviderConfig): Map<String, String> = mapOf(
        "HTTP-Referer" to "https://github.com/newo-ether/Agora",
        "X-Title" to "Agora"
    )
}
