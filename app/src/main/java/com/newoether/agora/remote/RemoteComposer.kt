package com.newoether.agora.remote

import com.newoether.agora.data.ConversationSettings
import kotlinx.serialization.Serializable

/** One authenticated estimate. Never combine parts from a previous selection with a new total. */
@Serializable
internal data class RemoteContextBreakdown(
    val systemTokens: Int, val toolTokens: Int, val messageTokens: Int,
    val compactEnabled: Boolean, val compactThresholdPercent: Int,
)

internal fun RemoteRuntime.breakdown(): RemoteContextBreakdown? = contextBreakdown?.takeIf {
    contextWindow != null && contextWindow > 0 && it.compactThresholdPercent in 1..100 &&
        it.systemTokens >= 0 && it.toolTokens >= 0 && it.messageTokens >= 0 &&
        it.systemTokens.toLong() + it.toolTokens + it.messageTokens == contextTokens?.toLong()
}

// The six nullable keys are required even on Reset. All other ConversationSettings
// belong to the desktop and must never be copied from the phone's preferences.
@Serializable
internal data class RemoteGenerationParameters(
    val contextWindow: Int?, val temperature: Float?, val maxTokens: Int?,
    val topP: Float?, val frequencyPenalty: Float?, val presencePenalty: Float?,
) {
    fun settings() = ConversationSettings(contextWindow, temperature, maxTokens, topP, frequencyPenalty, presencePenalty)
}

internal fun ConversationSettings.remoteParameters() =
    RemoteGenerationParameters(contextWindow, temperature, maxTokens, topP, frequencyPenalty, presencePenalty)

/** Per-model defaults for drafts, effective conversation values for an admitted session. */
@Serializable
internal data class RemoteComposer(
    val thinkingEnabled: Boolean? = null,
    val canDisable: Boolean = false,
    val efforts: List<String> = emptyList(),
    val level: String = "",
    val requiredBudget: Boolean = false,
    val budgetEnabled: Boolean? = null,
    val budgetTokens: Int? = null,
    val tier: String? = null,
    val codeExecution: Boolean? = null,
    val googleSearch: Boolean? = null,
    val searchProvider: String? = null,
    val nativeSearch: Boolean? = null,
    val webSearch: Boolean? = null,
    val shell: Boolean? = null,
    val disabledGroups: List<String> = emptyList(),
    val parameters: RemoteGenerationParameters? = null,
    val defaults: RemoteGenerationParameters? = null,
    val systemPromptId: String? = null,
)

@Serializable
internal data class RemoteComposerPatch(
    val expectedModel: String,
    val budgetEnabled: Boolean? = null, val budgetTokens: Int? = null,
    val codeExecution: Boolean? = null, val googleSearch: Boolean? = null,
    val nativeSearch: Boolean? = null, val webSearch: Boolean? = null, val shell: Boolean? = null,
    val groups: Map<String, Boolean> = emptyMap(),
    val parameters: RemoteGenerationParameters? = null,
    val systemPromptId: String? = null,
) {
    fun merge(next: RemoteComposerPatch) = if (expectedModel != next.expectedModel) next else RemoteComposerPatch(
        expectedModel, next.budgetEnabled ?: budgetEnabled, next.budgetTokens ?: budgetTokens,
        next.codeExecution ?: codeExecution, next.googleSearch ?: googleSearch, next.nativeSearch ?: nativeSearch,
        next.webSearch ?: webSearch, next.shell ?: shell, groups + next.groups, next.parameters ?: parameters,
        next.systemPromptId ?: systemPromptId,
    )

    fun project(base: RemoteComposer): RemoteComposer = base.copy(
        budgetEnabled = budgetEnabled ?: base.budgetEnabled, budgetTokens = budgetTokens ?: base.budgetTokens,
        codeExecution = codeExecution ?: base.codeExecution, googleSearch = googleSearch ?: base.googleSearch,
        nativeSearch = nativeSearch ?: base.nativeSearch, webSearch = webSearch ?: base.webSearch,
        shell = shell ?: base.shell, parameters = parameters ?: base.parameters,
        systemPromptId = systemPromptId ?: base.systemPromptId,
        disabledGroups = if (groups.isEmpty()) base.disabledGroups else
            (base.disabledGroups - groups.keys + groups.filterValues { !it }.keys).distinct(),
    )

    fun confirmedBy(runtime: RemoteRuntime): Boolean {
        val actual = runtime.composer ?: return false
        return runtime.model == expectedModel && project(actual).copy(disabledGroups = actual.disabledGroups) == actual &&
            groups.all { (key, enabled) -> enabled == (key !in actual.disabledGroups) }
    }
}

@Serializable
internal data class RemoteComposerTools(
    val model: String, val toolSetTokens: Int, val groups: List<RemoteComposerGroup>,
)

@Serializable
internal data class RemoteComposerGroup(
    val id: String, val unavailable: String? = null, val catalogEnabled: Boolean,
    val tools: List<RemoteComposerTool>,
)

@Serializable
internal data class RemoteComposerTool(val name: String, val description: String, val tokens: Int)

internal val RemoteState.nativeComposer: RemoteComposer?
    get() {
        if (!controls.composer || !verifiedSessionAccess || !capabilities.models) return null
        val model = settingsModel ?: return null
        if (isDraft) return model.composer.takeIf { canCreate }
        return runtime?.takeIf { it.model == model.id }?.composer
    }

internal val RemoteState.composer: RemoteComposer?
    get() {
        val base = nativeComposer ?: return null
        val changes = if (isDraft) draftSettings else settingsProjection
        return changes?.composer?.takeIf { it.expectedModel == selectedModel }?.project(base) ?: base
    }

internal val RemoteState.canEditAdvanced: Boolean get() =
    canEditSettings && (isDraft || runtime?.status in setOf("idle", "ready")) &&
        nativeComposer?.let { it.parameters != null && it.defaults != null } == true

internal fun RemoteState.composerSettingAllowed(owner: String, change: RemoteSettings): Boolean {
    val patch = change.composer ?: return false
    val current = composer ?: return false
    if (owner != accessOwner || !canEditSettings || selectedModel != patch.expectedModel ||
        change.model != null || change.permission != null || change.draftPermission != null) return false
    if (change.effort != null && ("effort" !in capabilities.settings || change.effort !in effortChoices)) return false
    if (change.updateServiceTier && ("serviceTier" !in capabilities.settings || current.tier == null ||
            change.serviceTier != null && settingsModel?.serviceTiers.orEmpty().none { it.id == change.serviceTier })) return false
    return (patch.systemPromptId == null || canEditSystemPrompt && patch.systemPromptId.validPromptSelection()) &&
        (patch.parameters == null || canEditAdvanced) &&
        (patch.budgetEnabled == null || current.budgetEnabled != null && !current.requiredBudget) &&
        (patch.budgetTokens == null || current.budgetTokens != null) &&
        (patch.codeExecution == null || current.codeExecution != null) &&
        (patch.googleSearch == null || current.googleSearch != null) &&
        (patch.nativeSearch == null || current.nativeSearch != null) &&
        (patch.webSearch == null || current.webSearch != null) && (patch.shell == null || current.shell != null)
}

/** Carry chat-wide draft choices through a model change without sending a provider's switches to another. */
internal fun RemoteState.selectModelSettings(model: RemoteModel): RemoteSettings {
    val controls = model.composer.takeIf { isDraft && this.controls.composer }
    val draft = if (controls == null) null else draftSettings.composer?.let { previous ->
        previous.copy(
            expectedModel = model.id,
            budgetEnabled = previous.budgetEnabled.takeIf { controls.budgetEnabled != null && !controls.requiredBudget },
            budgetTokens = previous.budgetTokens.takeIf { controls.budgetTokens != null },
            codeExecution = previous.codeExecution.takeIf { controls.codeExecution != null },
            googleSearch = previous.googleSearch.takeIf { controls.googleSearch != null },
            nativeSearch = previous.nativeSearch.takeIf {
                controls.nativeSearch != null && controls.searchProvider == nativeComposer?.searchProvider
            },
            webSearch = previous.webSearch.takeIf { controls.webSearch != null },
            shell = previous.shell.takeIf { controls.shell != null },
            systemPromptId = previous.systemPromptId.takeIf { controls.systemPromptId != null },
        ).takeUnless { it == RemoteComposerPatch(model.id) }
    }
    return RemoteSettings(model.id,
        effort = if (model.reasoningEfforts != null) settingsForModel(model).effort else null,
        serviceTier = selectedServiceTier?.takeIf { tier -> model.serviceTiers.orEmpty().any { it.id == tier } },
        updateServiceTier = model.serviceTiers != null, composer = draft)
}
