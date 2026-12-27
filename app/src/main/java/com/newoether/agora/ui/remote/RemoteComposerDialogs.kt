package com.newoether.agora.ui.remote

import androidx.compose.runtime.*
import com.newoether.agora.remote.*
import com.newoether.agora.tool.SessionToolGroup
import com.newoether.agora.ui.chat.AdvancedSettingsDialog
import com.newoether.agora.ui.chat.SessionToolsDialog
import com.newoether.agora.ui.chat.bottombar.ComposerModelSheets
import com.newoether.agora.viewmodel.SessionToolCatalog
import com.newoether.agora.viewmodel.SessionToolEntry
import com.newoether.agora.viewmodel.SessionToolGroupTools
import com.newoether.agora.viewmodel.SessionToolUnavailable
import kotlinx.coroutines.CancellationException

@Composable
internal fun RemoteComposerDialogs(editor: RemoteComposerEditor, active: Boolean, panels: RemoteComposerPanels) {
    val state = editor.state
    val controls = editor.values
    LaunchedEffect(editor.hasTier, state.canEditAdvanced) {
        if (!editor.hasTier) panels.tier.value = false
        if (!state.canEditAdvanced) panels.advanced = false
    }
    ComposerModelSheets(
        showThinkingSheet = panels.thinking.value,
        onDismissThinkingSheet = { panels.thinking.value = false },
        thinkingEnabled = editor.thinking.enabled,
        thinkingLevel = editor.level.orEmpty(),
        thinkingCapability = editor.thinking.capability,
        thinkingBudgetEnabled = controls.budgetEnabled == true,
        thinkingBudgetTokens = controls.budgetTokens ?: 0,
        onThinkingToggle = editor::toggleThinking,
        onThinkingLevelChange = editor::setLevel,
        onThinkingBudgetEnabledChange = { editor.save(editor.patch.copy(budgetEnabled = it), it) },
        onThinkingBudgetTokensChange = { editor.save(editor.patch.copy(budgetTokens = it)) },
        showOpenAiServiceTierSheet = panels.tier.value,
        openAiServiceTierAvailable = editor.hasTier,
        onDismissOpenAiServiceTierSheet = { panels.tier.value = false },
        openAiServiceTierEnabled = editor.tierEnabled,
        openAiServiceTier = editor.tier,
        availableServiceTiers = editor.tiers,
        onOpenAiServiceTierToggle = editor::toggleTier,
        onOpenAiServiceTierChange = { editor.setTier(it) },
        thinkingControlsEnabled = active && editor.canThink,
        budgetRequired = controls.requiredBudget,
        tierControlsEnabled = active && state.canEditSettings,
        settingsRevision = state.settingsRevision,
    )
    if (panels.tools) {
        RemoteToolsSheet(editor, active) { panels.tools = false }
    }
    if (panels.advanced && active && state.canEditAdvanced && controls.parameters != null && controls.defaults != null) {
        AdvancedSettingsDialog(
            overrides = controls.parameters.settings(),
            globalDefaults = controls.defaults.settings(),
            onSave = {
                editor.save(editor.patch.copy(parameters = it.remoteParameters()))
                panels.advanced = false
            },
            onDismiss = { panels.advanced = false },
        )
    }
}

@Composable
private fun RemoteToolsSheet(editor: RemoteComposerEditor, active: Boolean, onDismiss: () -> Unit) {
    var catalog by remember { mutableStateOf<SessionToolCatalog?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(editor.owner, editor.model.id) {
        try {
            catalog = editor.vm.composerTools(editor.owner, editor.model.id).toSessionCatalog()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
        }
    }
    SessionToolsDialog(
        catalog = catalog,
        failed = failed,
        loading = catalog == null && !failed,
        onDismiss = onDismiss,
        controlledEnabled = catalog?.let { editor.values.enabledGroups(it) },
        editable = active && editor.state.canEditSettings,
        onToggle = { group, enabled ->
            val on = group in enabled
            val next = when (group) {
                SessionToolGroup.WEB -> editor.patch.copy(webSearch = on)
                SessionToolGroup.TERMINAL -> editor.patch.copy(shell = on)
                else -> editor.patch.copy(groups = mapOf(group.id to on))
            }
            editor.save(next, on)
        },
    )
}

internal fun RemoteComposerTools.toSessionCatalog(): SessionToolCatalog {
    val rows = groups.mapNotNull { group ->
        val key = SessionToolGroup.fromId(group.id) ?: return@mapNotNull null
        val entries = group.tools.map { SessionToolEntry(it.name, it.description, it.tokens) }
        val reason = when (group.unavailable) {
            null -> null
            "switch_off" -> SessionToolUnavailable.SWITCH_OFF
            else -> SessionToolUnavailable.NO_TOOLS
        }
        SessionToolGroupTools(key, entries, entries.sumOf { it.tokens }, reason)
    }
    val enabled = groups.filter { it.catalogEnabled }.mapNotNullTo(mutableSetOf()) { SessionToolGroup.fromId(it.id) }
    val disabled = groups.filter { !it.catalogEnabled }.mapTo(mutableSetOf()) { it.id }
    return SessionToolCatalog(rows, enabled, disabled, toolSetTokens)
}

private fun RemoteComposer.enabledGroups(catalog: SessionToolCatalog): Set<SessionToolGroup> =
    catalog.groups.map { it.group }.filterTo(mutableSetOf()) { group ->
        when (group) {
            SessionToolGroup.WEB -> webSearch == true
            SessionToolGroup.TERMINAL -> shell == true
            else -> group.id !in disabledGroups
        }
    }
