package com.newoether.agora.ui.remote

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.remote.RemoteState
import com.newoether.agora.ui.common.OpenAiServiceTierControlPanel
import com.newoether.agora.ui.common.ThinkingControlPanel

/**
 * Display-only fallback for a null effort: the catalog default when the model offers it, then
 * "medium", then the middle tick. The result never leaves the UI; nothing is persisted until the
 * user actually moves the slider.
 */
internal fun remoteThinkingDisplayLevel(choices: List<String>, defaultEffort: String?): String? = when {
    choices.isEmpty() -> null
    defaultEffort != null && defaultEffort in choices -> defaultEffort
    "medium" in choices -> "medium"
    else -> choices[choices.size / 2]
}

/** A native value unknown to the catalog keeps the blank panel; a null value sits on a mapped tick. */
@Composable
internal fun RemoteThinkingControl(state: RemoteState, enabled: Boolean, onLevelChange: (String) -> Unit) {
    val choices = state.effortChoices
    val selected = state.selectedEffort
    val level = selected ?: remoteThinkingDisplayLevel(choices, state.settingsModel?.defaultReasoningEffort).orEmpty()
    ThinkingControlPanel(
        enabled = selected != "none", level = level,
        budgetEnabled = false, budgetTokens = 4096,
        onEnabledChange = {}, onLevelChange = onLevelChange,
        onBudgetEnabledChange = {}, onBudgetTokensChange = {},
        animateSections = true, availableEfforts = choices, controlsEnabled = enabled,
        showHeader = false, showEnabledToggle = false, showBudgetControls = false,
        settingsRevision = state.settingsRevision, knownSelection = level in choices,
    )
}

@Composable
internal fun RemoteServiceTierControl(
    state: RemoteState, enabled: Boolean, tierLabels: Map<String, String>, onTierChange: (String?) -> Unit,
) {
    val choices = state.settingsModel?.serviceTiers.orEmpty()
    val tier = state.selectedServiceTier
    OpenAiServiceTierControlPanel(
        enabled = tier != null, tier = tier.orEmpty(),
        onEnabledChange = {}, onTierChange = { onTierChange(it.takeIf(String::isNotEmpty)) },
        availableTiers = listOf("") + choices.filterNot { it.id == "default" }.map { it.id },
        tierLabels = tierLabels + ("" to stringResource(R.string.openai_service_tier_default)),
        controlsEnabled = enabled, showHeader = false, showEnabledToggle = false,
        settingsRevision = state.settingsRevision,
        // A null tier already means the leading "Default" entry, so the slider sits on it instead of
        // staying unselected; only a native tier unknown to the catalog keeps the blank panel.
        knownSelection = tier == null || (state.serviceTierKnown && choices.any { it.id == tier }),
    )
}
