package com.newoether.agora.ui.chat.bottombar

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.AgoraExposedDropdownMenu

internal enum class ComposerDialog { TOOLS, ADVANCED, COMPACT }
internal enum class ComposerPopup { MODEL, CONTEXT, TOOLS }

/** Each anchor has its own dismissal fence. Ignore a stale dismissal after handoff. */
internal class ComposerPopupState(private val now: () -> Long = System::currentTimeMillis) {
    val active = mutableStateOf<String?>(null)
    private val dismissed = mutableMapOf<ComposerPopup, Long>()

    fun showing(popup: ComposerPopup) = active.value == popup.name
    fun toggle(popup: ComposerPopup) {
        val closedAt = dismissed[popup]
        if (showing(popup)) active.value = null
        else if (closedAt == null || now() - closedAt > 200L) active.value = popup.name
    }

    fun dismiss(popup: ComposerPopup) {
        if (showing(popup)) {
            active.value = null
            dismissed[popup] = now()
        }
    }

    fun selectedModel() {
        active.value = null
        dismissed.remove(ComposerPopup.MODEL)
    }
}

@Composable
internal fun RowScope.LocalModelSelector(
    models: ComposerModelCatalog,
    menu: ComposerPopupState,
    onSelect: (String) -> Unit,
) {
    val haptics = LocalAgoraHaptics.current
    val accountTemplate = stringResource(R.string.provider_account_name)
    val label = when {
        models.valid -> models.label(models.selected, accountTemplate)
        models.empty -> stringResource(R.string.no_model_selected)
        else -> stringResource(R.string.select_model)
    }
    ComposerModelSelector(
        displayText = label,
        isModelValid = models.valid,
        expanded = menu.showing(ComposerPopup.MODEL),
        onClick = { menu.toggle(ComposerPopup.MODEL) },
        onDismissRequest = { menu.dismiss(ComposerPopup.MODEL) },
    ) {
        if (models.empty) {
            AgoraDropdownMenuItem(
                text = { Text(stringResource(R.string.models_no_models)) },
                onClick = menu::selectedModel,
                enabled = false,
            )
        } else {
            remember(models) { models.sortedModels() }.forEach { model ->
                ComposerModelMenuItem(
                    displayText = models.label(model, accountTemplate),
                    selected = model == models.selected,
                    onClick = {
                        haptics.selection()
                        onSelect(model)
                        menu.selectedModel()
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocalToolsMenu(
    menu: ComposerPopupState,
    editor: ComposerSettingsEditor,
    thinkingSheet: MutableState<Boolean>,
    tierSheet: MutableState<Boolean>,
    canCompact: Boolean,
    isCompacting: Boolean,
    open: (ComposerDialog) -> Unit,
) {
    val controls = editor.controls
    val expanded = menu.showing(ComposerPopup.TOOLS)
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = {}) {
        IconButton(
            onClick = { menu.toggle(ComposerPopup.TOOLS) },
            modifier = Modifier.size(32.dp).menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, true),
        ) {
            Icon(
                Icons.Rounded.MoreVert, stringResource(R.string.tools),
                modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AgoraExposedDropdownMenu(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            expanded = expanded,
            onDismissRequest = { menu.dismiss(ComposerPopup.TOOLS) },
            matchAnchorWidth = false,
        ) {
            ComposerToolsMenuContent(
                activeMenuState = menu.active,
                showThinkingSheetState = thinkingSheet,
                showOpenAiServiceTierSheetState = tierSheet,
                showLowContextMode = controls.showLowContextMode,
                lowContextModeEnabled = controls.lowContextModeEnabled,
                onLowContextModeToggle = editor::lowContext,
                thinking = editor.thinking,
                onThinkingToggle = editor::toggleThinking,
                selectedProvider = editor.models.provider,
                isModelValid = editor.models.valid,
                codeExecutionEnabled = controls.codeExecutionEnabled,
                onCodeExecutionToggle = editor::codeExecution,
                googleSearchEnabled = controls.googleSearchEnabled,
                onGoogleSearchToggle = editor::googleSearch,
                capabilityControlsEnabled = !controls.lowContextModeEnabled,
                openAiServiceTierAvailable = editor.serviceTier.available,
                openAiServiceTierEnabled = editor.serviceTier.enabled,
                openAiServiceTier = editor.displayedTier,
                onOpenAiServiceTierToggle = editor::toggleTier,
                deepSeekSearch = editor.models.deepSeekSearch,
                openAiWebSearchAvailable = controls.openAiWebSearchAvailable,
                openAiWebSearchEnabled = controls.openAiWebSearchEnabled,
                onOpenAiWebSearchToggle = editor::nativeSearch,
                showWebSearch = controls.webSearchAvailable,
                webSearchEnabled = controls.webSearchEnabled,
                onWebSearchToggle = editor::webSearch,
                showShell = editor.showShell,
                shellEnabled = controls.shellEnabled,
                onShellToggle = editor::shell,
                toolControlsEnabled = editor.toolsCapable,
                canCompact = canCompact,
                isCompacting = isCompacting,
                onCompactClick = { open(ComposerDialog.COMPACT) },
                onAdvancedClick = { open(ComposerDialog.ADVANCED) },
                onToolsClick = { open(ComposerDialog.TOOLS) },
            )
        }
    }
}

@Composable
internal fun LocalModelSheets(
    settings: ComposerSettingsEditor,
    thinkingSheet: MutableState<Boolean>,
    tierSheet: MutableState<Boolean>,
) {
    ComposerModelSheets(
        showThinkingSheet = thinkingSheet.value && settings.capability.supportsEffort,
        onDismissThinkingSheet = { thinkingSheet.value = false },
        thinkingEnabled = settings.thinking.enabled,
        thinkingLevel = settings.effort,
        thinkingCapability = settings.capability,
        thinkingBudgetEnabled = settings.thinking.budgetTokens != null,
        thinkingBudgetTokens = settings.thinking.budgetTokens ?: settings.controls.thinkingBudgetTokens,
        onThinkingToggle = settings::toggleThinking,
        onThinkingLevelChange = settings::level,
        onThinkingBudgetEnabledChange = settings::toggleBudget,
        onThinkingBudgetTokensChange = settings::tokens,
        showOpenAiServiceTierSheet = tierSheet.value,
        openAiServiceTierAvailable = settings.serviceTier.available,
        onDismissOpenAiServiceTierSheet = { tierSheet.value = false },
        openAiServiceTierEnabled = settings.serviceTier.enabled,
        openAiServiceTier = settings.displayedTier,
        availableServiceTiers = settings.models.tiers,
        onOpenAiServiceTierToggle = settings::toggleTier,
        onOpenAiServiceTierChange = settings::tier,
    )
}
