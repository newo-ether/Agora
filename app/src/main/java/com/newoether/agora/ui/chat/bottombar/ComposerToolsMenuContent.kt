package com.newoether.agora.ui.chat.bottombar

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.model.ResolvedThinking
import com.newoether.agora.ui.common.openAiServiceTierShortLabel
import com.newoether.agora.ui.common.thinkingControlShortLabel
import com.newoether.agora.ui.components.AgoraDropdownMenuItem

@Composable
internal fun ThinkingMenuItem(
    thinking: ResolvedThinking,
    onToggle: (Boolean) -> Unit,
    controlsEnabled: Boolean = true,
    hasPanel: Boolean = thinking.capability.supportsEffort,
    onOpenSheet: () -> Unit,
) {
    val canToggle = thinking.capability.canDisableThinking || !thinking.enabled
    AgoraDropdownMenuItem(
        enabled = controlsEnabled && (hasPanel || canToggle),
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.neurology_24), null, Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(stringResource(R.string.thinking))
                    Text(
                        text = thinkingControlShortLabel(
                            thinking.enabled, thinking.effort,
                            budgetEnabled = thinking.budgetTokens != null,
                            budgetTokens = thinking.budgetTokens ?: 0,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        trailingIcon = {
            Switch(
                checked = thinking.enabled,
                onCheckedChange = onToggle,
                enabled = controlsEnabled && canToggle,
                modifier = Modifier.scale(0.7f),
            )
        },
        onClick = {
            if (hasPanel) onOpenSheet() else onToggle(!thinking.enabled)
        },
    )
}

/** Shared menu. Each chat supplies the controls and values available to its current model. */
@Composable
internal fun ComposerToolsMenuContent(
    activeMenuState: MutableState<String?>,
    showThinkingSheetState: MutableState<Boolean>,
    showOpenAiServiceTierSheetState: MutableState<Boolean>,
    showLowContextMode: Boolean,
    lowContextModeEnabled: Boolean,
    onLowContextModeToggle: (Boolean) -> Unit,
    thinking: ResolvedThinking,
    onThinkingToggle: (Boolean) -> Unit,
    selectedProvider: String,
    isModelValid: Boolean,
    codeExecutionEnabled: Boolean,
    onCodeExecutionToggle: (Boolean) -> Unit,
    googleSearchEnabled: Boolean,
    onGoogleSearchToggle: (Boolean) -> Unit,
    capabilityControlsEnabled: Boolean,
    openAiServiceTierAvailable: Boolean,
    openAiServiceTierEnabled: Boolean,
    openAiServiceTier: String,
    onOpenAiServiceTierToggle: (Boolean) -> Unit,
    deepSeekSearch: Boolean = false,
    openAiWebSearchAvailable: Boolean,
    openAiWebSearchEnabled: Boolean,
    onOpenAiWebSearchToggle: (Boolean) -> Unit,
    showWebSearch: Boolean,
    webSearchEnabled: Boolean,
    onWebSearchToggle: (Boolean) -> Unit,
    showShell: Boolean,
    shellEnabled: Boolean,
    onShellToggle: (Boolean) -> Unit,
    /** False when the selected model's template cannot express tools (#218). */
    toolControlsEnabled: Boolean = true,
    canCompact: Boolean,
    isCompacting: Boolean,
    onCompactClick: () -> Unit,
    onAdvancedClick: () -> Unit,
    onToolsClick: () -> Unit,
    thinkingControlsEnabled: Boolean = true,
    showThinkingPanel: Boolean = thinking.capability.supportsEffort,
    toolsEnabled: Boolean = true,
    advancedEnabled: Boolean = true,
) {
    var activeMenu by activeMenuState
    var showThinkingSheet by showThinkingSheetState
    var showOpenAiServiceTierSheet by showOpenAiServiceTierSheetState
    if (showLowContextMode) {
        AgoraDropdownMenuItem(
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.Memory,
                        contentDescription = null,
                        modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp),
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(stringResource(R.string.low_context_mode))
                }
            },
            trailingIcon = {
                Switch(
                    checked = lowContextModeEnabled,
                    onCheckedChange = onLowContextModeToggle,
                    modifier = Modifier.scale(0.7f),
                )
            },
            onClick = { onLowContextModeToggle(!lowContextModeEnabled) },
        )
    }
    ThinkingMenuItem(thinking, onThinkingToggle, thinkingControlsEnabled, showThinkingPanel) {
        activeMenu = null
        showThinkingSheet = true
    }
    val isGemini = selectedProvider.equals("google", ignoreCase = true) && isModelValid
    if (isGemini) {
        AgoraDropdownMenuItem(
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Terminal, null, modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(stringResource(R.string.code_execution))
                    Spacer(modifier = Modifier.width(10.dp))
                    ProviderBadge("Gemini")
                }
            },
            trailingIcon = {
                Switch(
                    checked = codeExecutionEnabled,
                    onCheckedChange = { onCodeExecutionToggle(it) },
                    enabled = capabilityControlsEnabled,
                    modifier = Modifier.scale(0.7f)
                )
            },
            enabled = capabilityControlsEnabled,
            onClick = { onCodeExecutionToggle(!codeExecutionEnabled) }
        )
        AgoraDropdownMenuItem(
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = androidx.compose.ui.res.painterResource(R.drawable.provider_google),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(LocalContentColor.current),
                        modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp),
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(stringResource(R.string.google_search))
                    Spacer(modifier = Modifier.width(10.dp))
                    ProviderBadge("Gemini")
                }
            },
            trailingIcon = {
                Switch(
                    checked = googleSearchEnabled,
                    onCheckedChange = { onGoogleSearchToggle(it) },
                    enabled = capabilityControlsEnabled,
                    modifier = Modifier.scale(0.7f)
                )
            },
            enabled = capabilityControlsEnabled,
            onClick = { onGoogleSearchToggle(!googleSearchEnabled) }
        )
    }
    if (openAiServiceTierAvailable && isModelValid) {
        AgoraDropdownMenuItem(
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.Speed,
                        contentDescription = null,
                        modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp),
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(stringResource(R.string.openai_service_tier_title))
                        Text(
                            text = openAiServiceTierShortLabel(
                                openAiServiceTierEnabled,
                                openAiServiceTier,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            trailingIcon = {
                Switch(
                    checked = openAiServiceTierEnabled,
                    onCheckedChange = onOpenAiServiceTierToggle,
                    enabled = capabilityControlsEnabled,
                    modifier = Modifier.scale(0.7f),
                )
            },
            enabled = capabilityControlsEnabled,
            onClick = {
                activeMenu = null
                showOpenAiServiceTierSheet = true
            },
        )
    }
    if (openAiWebSearchAvailable && isModelValid) {
        val needsThinking = deepSeekSearch && !thinking.enabled
        NativeSearchMenuItem(
            checked = openAiWebSearchEnabled && !needsThinking,
            provider = if (deepSeekSearch) "DeepSeek" else "OpenAI",
            hint = if (needsThinking) stringResource(R.string.deepseek_search_requires_thinking) else null,
            enabled = capabilityControlsEnabled && !needsThinking,
            onCheckedChange = onOpenAiWebSearchToggle,
        )
    }
    if (showWebSearch) {
        AgoraDropdownMenuItem(
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Language, null, modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(stringResource(R.string.web_search))
                }
            },
            trailingIcon = {
                Switch(
                    checked = webSearchEnabled,
                    onCheckedChange = { onWebSearchToggle(it) },
                    enabled = toolControlsEnabled,
                    modifier = Modifier.scale(0.7f)
                )
            },
            enabled = toolControlsEnabled,
            onClick = { onWebSearchToggle(!webSearchEnabled) }
        )
    }
    if (showShell) {
        AgoraDropdownMenuItem(
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Terminal, null, modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(stringResource(R.string.shell_title))
                }
            },
            trailingIcon = {
                Switch(
                    checked = shellEnabled,
                    onCheckedChange = { onShellToggle(it) },
                    enabled = toolControlsEnabled,
                    modifier = Modifier.scale(0.7f)
                )
            },
            enabled = toolControlsEnabled,
            onClick = { onShellToggle(!shellEnabled) }
        )
    }
    // Tools sits with the other session controls, above Context Compact: it edits what the next
    // request sends, while compacting only cuts down what was already sent.
    AgoraDropdownMenuItem(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Build, null, modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
                Spacer(modifier = Modifier.width(12.dp))
                Text(stringResource(R.string.tools))
            }
        },
        enabled = toolsEnabled,
        onClick = { activeMenu = null; onToolsClick() }
    )
    AgoraDropdownMenuItem(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Compress, null, modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
                Spacer(modifier = Modifier.width(12.dp))
                Text(stringResource(R.string.context_compact))
            }
        },
        enabled = canCompact && !isCompacting,
        onClick = { activeMenu = null; onCompactClick() },
    )
    AgoraDropdownMenuItem(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Tune, null, modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
                Spacer(modifier = Modifier.width(12.dp))
                Text(stringResource(R.string.advanced_settings))
            }
        },
        // Unlike the toggle rows, this opens a dialog — collapse the menu first.
        enabled = advancedEnabled,
        onClick = { activeMenu = null; onAdvancedClick() }
    )
}
