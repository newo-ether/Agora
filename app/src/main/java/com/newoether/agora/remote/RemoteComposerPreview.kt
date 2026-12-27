package com.newoether.agora.remote

import kotlinx.serialization.Serializable

internal fun String.validPromptSelection() = length <= 512 && trim() == this && none { it.isISOControl() }

internal val RemoteState.canEditSystemPrompt: Boolean get() =
    canEditSettings && (isDraft || runtime?.status in setOf("ready", "idle")) &&
        composer?.systemPromptId != null && !settingsPending

@Serializable
internal data class RemoteSystemPrompt(val id: String, val title: String)

@Serializable
internal data class RemoteComposerPreview(
    val model: String, val prompts: List<RemoteSystemPrompt>, val activeSystemPromptId: String? = null,
    val contextWindow: Int? = null, val contextTokens: Int? = null,
    val contextBreakdown: RemoteContextBreakdown? = null,
) {
    fun validated(expectedModel: String, draft: Boolean): RemoteComposerPreview {
        require(model == expectedModel && prompts.size <= 4096 && prompts.distinctBy { it.id }.size == prompts.size)
        require(prompts.all { it.id.isNotEmpty() && it.id.validPromptSelection() && it.title.length <= 4096 })
        require(activeSystemPromptId == null || activeSystemPromptId.validPromptSelection())
        if (contextBreakdown != null) require(draft && contextBreakdown.messageTokens == 0 && sample()?.breakdown() != null)
        return this
    }

    // This value is for presentation only. It must never enter the live session state.
    fun sample(): RemoteRuntime? = contextBreakdown?.let {
        RemoteRuntime("draft", model = model, contextWindow = contextWindow,
            contextTokens = contextTokens, contextBreakdown = it)
    }
}
