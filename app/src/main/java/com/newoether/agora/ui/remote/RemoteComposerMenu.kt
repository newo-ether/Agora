package com.newoether.agora.ui.remote

import androidx.compose.runtime.*
import com.newoether.agora.model.ModelThinkingCapability
import com.newoether.agora.model.ResolvedThinking
import com.newoether.agora.remote.*
import com.newoether.agora.ui.chat.bottombar.ComposerToolsMenuContent
import com.newoether.agora.ui.common.AgoraHaptics

internal class RemoteComposerPanels {
    val thinking = mutableStateOf(false)
    val tier = mutableStateOf(false)
    var tools by mutableStateOf(false)
    var advanced by mutableStateOf(false)
    var prompt by mutableStateOf(false)
    val visible get() = thinking.value || tier.value || tools || advanced || prompt
    fun close() {
        thinking.value = false
        tier.value = false
        tools = false
        advanced = false
        prompt = false
    }
}

/** Bind every callback, including delayed sheet actions, to the displayed native model and grant. */
internal class RemoteComposerEditor(
    val state: RemoteState, val values: RemoteComposer, val vm: RemoteViewModel, private val haptics: AgoraHaptics,
) {
    val owner = checkNotNull(state.accessOwner)
    val model = checkNotNull(state.settingsModel)
    val patch = RemoteComposerPatch(model.id)
    val tiers = model.serviceTiers.orEmpty().map { it.id }
    val hasTier = values.tier != null && tiers.isNotEmpty() && "serviceTier" in state.capabilities.settings
    val tier = state.selectedServiceTier ?: values.tier?.takeIf { it in tiers } ?: tiers.firstOrNull().orEmpty()
    val tierEnabled = state.selectedServiceTier != null
    private val efforts = values.efforts.filter { it != "none" && it in state.effortChoices }.distinct()
    val level = state.selectedEffort?.takeIf { it in efforts } ?: values.level.takeIf { it in efforts }
        ?: efforts.firstOrNull()
    val thinking = ResolvedThinking(
        enabled = state.selectedEffort?.let { it != "none" } ?: (values.thinkingEnabled == true),
        effort = level,
        budgetTokens = values.budgetTokens?.takeIf { values.budgetEnabled == true },
        capability = ModelThinkingCapability(
            canDisableThinking = values.canDisable && "none" in state.effortChoices,
            supportedEfforts = efforts,
            supportsThinkingBudget = values.budgetEnabled != null && values.budgetTokens != null,
        ),
    )
    val canThink = state.canEditSettings && values.thinkingEnabled != null && "effort" in state.capabilities.settings

    fun save(next: RemoteComposerPatch, toggle: Boolean? = null) {
        apply(RemoteSettings(composer = next), toggle)
    }

    fun toggleThinking(enabled: Boolean) {
        if (enabled == thinking.enabled) return
        // Toggle-only models use the native transport's on-value without a synthetic effort slider.
        val effort = if (enabled) level ?: state.effortChoices.firstOrNull { it != "none" } ?: return else "none"
        apply(RemoteSettings(effort = effort, composer = patch), enabled)
    }

    fun setLevel(effort: String) {
        if (effort != state.selectedEffort) apply(RemoteSettings(effort = effort, composer = patch))
    }

    fun toggleTier(enabled: Boolean) = setTier(tier.takeIf { enabled }, enabled)

    fun setTier(value: String?, toggle: Boolean? = null) {
        if (state.selectedServiceTier != value) {
            apply(RemoteSettings(serviceTier = value, updateServiceTier = true, composer = patch), toggle)
        }
    }

    private fun apply(change: RemoteSettings, toggle: Boolean? = null) {
        if (!state.composerSettingAllowed(owner, change)) return
        if (toggle == null) haptics.selection() else haptics.toggle(toggle)
        vm.updateComposer(owner, change)
    }
}

@Composable
internal fun RemoteComposerMenu(
    editor: RemoteComposerEditor, active: Boolean, activeMenuState: MutableState<String?>, panels: RemoteComposerPanels,
) {
    val state = editor.state
    val controls = editor.values
    val editable = active && state.canEditSettings
    ComposerToolsMenuContent(
        activeMenuState = activeMenuState,
        showThinkingSheetState = panels.thinking,
        showOpenAiServiceTierSheetState = panels.tier,
        showLowContextMode = false,
        lowContextModeEnabled = false,
        onLowContextModeToggle = {},
        thinking = editor.thinking,
        thinkingControlsEnabled = active && editor.canThink,
        showThinkingPanel = editor.thinking.capability.run { supportsEffort || supportsThinkingBudget },
        onThinkingToggle = editor::toggleThinking,
        selectedProvider = if (controls.googleSearch != null && controls.codeExecution != null) "google" else "",
        isModelValid = true,
        codeExecutionEnabled = controls.codeExecution == true,
        onCodeExecutionToggle = { editor.save(editor.patch.copy(codeExecution = it), it) },
        googleSearchEnabled = controls.googleSearch == true,
        onGoogleSearchToggle = { editor.save(editor.patch.copy(googleSearch = it), it) },
        capabilityControlsEnabled = editable,
        openAiServiceTierAvailable = editor.hasTier,
        openAiServiceTierEnabled = editor.tierEnabled,
        openAiServiceTier = editor.tier,
        onOpenAiServiceTierToggle = editor::toggleTier,
        deepSeekSearch = controls.searchProvider == "deepseek",
        openAiWebSearchAvailable = controls.nativeSearch != null,
        openAiWebSearchEnabled = controls.nativeSearch == true,
        onOpenAiWebSearchToggle = { editor.save(editor.patch.copy(nativeSearch = it), it) },
        showWebSearch = controls.webSearch != null,
        webSearchEnabled = controls.webSearch == true,
        onWebSearchToggle = { editor.save(editor.patch.copy(webSearch = it), it) },
        showShell = controls.shell != null,
        shellEnabled = controls.shell == true,
        onShellToggle = { editor.save(editor.patch.copy(shell = it), it) },
        toolControlsEnabled = editable,
        toolsEnabled = active,
        advancedEnabled = active && state.canEditAdvanced,
        canCompact = active && state.canCompact,
        isCompacting = state.controlling,
        onCompactClick = { editor.vm.desktopControl(null) },
        onAdvancedClick = { panels.advanced = true },
        onToolsClick = { panels.tools = true },
    )
}
