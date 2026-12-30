package com.newoether.agora.ui.settings

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.WrapText
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Functions
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.MotionPhotosOff
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.SettingsBrightness
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material.icons.rounded.VerticalAlignBottom
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.model.ToolCallDisplayModes
import com.newoether.agora.model.ThinkingSegmentDisplayModes
import com.newoether.agora.ui.theme.ColorSchemePreset
import com.newoether.agora.ui.theme.SchemeStyle
import com.newoether.agora.ui.theme.colorSchemeForPreset
import com.newoether.agora.viewmodel.ChatViewModel
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.data.repository.AppearanceSettings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsAppearancePage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val showDocFab by viewModel.settings.application.showDocumentationFab.state.collectAsState()
    CollapsingSettingsScaffold(
        title = stringResource(R.string.appearance_title),
        onBack = onBack,
        floatingActionButton = { if (showDocFab) DocumentationFab("appearance.md") }
    ) {

        SettingsGroupColumn {
            ThemeAndColorGroup(viewModel.settings)
            SidebarWidthSettingsGroup(viewModel.settings)
            MotionAndFeedbackGroup(viewModel.settings.appearance)
            ChatDisplayGroup(viewModel.settings)
            AppearanceFontGroup(viewModel.settings) { viewModel.emitSnackbar(it) }
        }
        if (showDocFab) { Spacer(modifier = Modifier.height(80.dp)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThemeAndColorGroup(
    settings: SettingsRepository,
) {
    val themeMode by settings.appearance.themeMode.state.collectAsState()
    val amoledEnabled by settings.appearance.amoledEnabled.state.collectAsState()
    val colorSchemeName by settings.appearance.colorScheme.state.collectAsState()
    val schemeStyleName by settings.appearance.schemeStyle.state.collectAsState()
    val dynamicColor by settings.appearance.dynamicColor.state.collectAsState()
    val isDynamicAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val currentPreset = try { ColorSchemePreset.valueOf(colorSchemeName) } catch (_: Exception) { ColorSchemePreset.FOREST }
    val currentStyle = try { SchemeStyle.valueOf(schemeStyleName) } catch (_: Exception) { SchemeStyle.TONAL_SPOT }
    val systemDark = isSystemInDarkTheme()
    val isDark = when (themeMode) {
        "LIGHT" -> false
        "DARK" -> true
        else -> systemDark
    }
    val schemeAlpha = if (dynamicColor && isDynamicAvailable) 0.38f else 1f
    // ── Theme & Color ──
    SettingsGroup(
        title = stringResource(R.string.appearance_theme_color),
        items = buildList {
            add { ThemeModeItem(themeMode, settings.appearance.themeMode::set) }
            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.amoled_mode)) },
                    supportingContent = { Text(stringResource(R.string.amoled_mode_desc)) },
                    leadingContent = {
                        Icon(
                            Icons.Rounded.Contrast,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    },
                    trailingContent = { Switch(checked = amoledEnabled, onCheckedChange = null) },
                    modifier = Modifier.toggleable(
                        value = amoledEnabled,
                        role = Role.Switch,
                        onValueChange = settings.appearance.amoledEnabled::set,
                    ),
                )
            }
            if (isDynamicAvailable) {
                add {
                    SettingsItem(
                        headlineContent = { Text(stringResource(R.string.dynamic_color)) },
                        supportingContent = { Text(stringResource(R.string.dynamic_color_desc)) },
                        leadingContent = {
                            Icon(
                                Icons.Rounded.Palette,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp),
                            )
                        },
                        trailingContent = {
                            Switch(
                                checked = dynamicColor,
                                onCheckedChange = { settings.appearance.dynamicColor.set(it) },
                            )
                        },
                        modifier = Modifier.clickable {
                            settings.appearance.dynamicColor.set(!dynamicColor)
                        },
                    )
                }
            }
            add {
                var expanded by remember { mutableStateOf(false) }
                val currentLabel = presetDisplayName(currentPreset)
                val currentPrimary = remember(currentPreset, currentStyle, isDark) {
                    colorSchemeForPreset(currentPreset, currentStyle, isDark).primary
                }
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.color_scheme)) },
                    supportingContent = { Text(currentLabel) },
                    leadingContent = {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(currentPrimary)
                        )
                    },
                    trailingContent = {
                        Box {
                            Text(
                                currentLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.width(96.dp).padding(end = 4.dp),
                                textAlign = TextAlign.End,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            AgoraDropdownMenu(
                                expanded = expanded,
                                onDismissRequest = { expanded = false },
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                tonalElevation = 16.dp
                            ) {
                                ColorSchemePreset.entries.forEach { preset ->
                                    val presetPrimary = remember(preset, currentStyle, isDark) {
                                        colorSchemeForPreset(preset, currentStyle, isDark).primary
                                    }
                                    AgoraDropdownMenuItem(
                                        text = { Text(presetDisplayName(preset)) },
                                        leadingIcon = {
                                            if (preset == currentPreset) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                                        },
                                        trailingIcon = {
                                            Box(modifier = Modifier.size(20.dp).clip(CircleShape).background(presetPrimary))
                                        },
                                        onClick = { settings.appearance.colorScheme.set(preset.name); expanded = false }
                                    )
                                }
                            }
                        }
                    },
                    modifier = Modifier.alpha(schemeAlpha).clickable(enabled = schemeAlpha > 0.5f) { expanded = true }
                )
            }
            add {
                var expanded by remember { mutableStateOf(false) }
                val currentLabel = styleDisplayName(currentStyle)
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.scheme_style)) },
                    supportingContent = { Text(currentLabel) },
                    leadingContent = {
                        Icon(
                            Icons.Rounded.Style,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    },
                    trailingContent = {
                        Box {
                            Text(
                                currentLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.width(96.dp).padding(end = 4.dp),
                                textAlign = TextAlign.End,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            AgoraDropdownMenu(
                                expanded = expanded,
                                onDismissRequest = { expanded = false },
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                tonalElevation = 16.dp
                            ) {
                                SchemeStyle.entries.forEach { style ->
                                    AgoraDropdownMenuItem(
                                        text = { Text(styleDisplayName(style)) },
                                        leadingIcon = {
                                            if (style == currentStyle) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                                        },
                                        onClick = { settings.appearance.schemeStyle.set(style.name); expanded = false }
                                    )
                                }
                            }
                        }
                    },
                    modifier = Modifier.alpha(schemeAlpha).clickable(enabled = schemeAlpha > 0.5f) { expanded = true }
                )
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThemeModeItem(
    themeMode: String,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = when (themeMode) {
        "LIGHT" -> stringResource(R.string.theme_mode_light)
        "DARK" -> stringResource(R.string.theme_mode_dark)
        else -> stringResource(R.string.theme_mode_follow_device)
    }
    val selectedIcon = when (themeMode) {
        "LIGHT" -> Icons.Rounded.LightMode
        "DARK" -> Icons.Rounded.DarkMode
        else -> Icons.Rounded.SettingsBrightness
    }
    val options = listOf(
        "LIGHT" to Pair(stringResource(R.string.theme_mode_light), Icons.Rounded.LightMode),
        "DARK" to Pair(stringResource(R.string.theme_mode_dark), Icons.Rounded.DarkMode),
        "FOLLOW_DEVICE" to Pair(stringResource(R.string.theme_mode_follow_device), Icons.Rounded.SettingsBrightness)
    )
    SettingsItem(
        headlineContent = { Text(stringResource(R.string.theme_mode)) },
        supportingContent = { Text(selectedLabel) },
        leadingContent = {
            Icon(selectedIcon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        },
        trailingContent = {
            Box {
                Text(
                    selectedLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.width(96.dp).padding(end = 4.dp),
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                AgoraDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 16.dp
                ) {
                    options.forEach { (mode, pair) ->
                        val (label, icon) = pair
                        val isSelected = when (mode) {
                            "LIGHT" -> themeMode == "LIGHT"
                            "DARK" -> themeMode == "DARK"
                            else -> themeMode != "LIGHT" && themeMode != "DARK"
                        }
                        AgoraDropdownMenuItem(
                            text = { Text(label) },
                            leadingIcon = {
                                if (isSelected) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                            },
                            trailingIcon = { Icon(icon, null) },
                            onClick = { onSelect(mode); expanded = false }
                        )
                    }
                }
            }
        },
        modifier = Modifier.clickable { expanded = true }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MotionAndFeedbackGroup(
    appearance: AppearanceSettings,
) {
    val reduceMotion by appearance.reduceMotion.state.collectAsState()
    val hapticsEnabled by appearance.hapticsEnabled.state.collectAsState()
    SettingsGroup(
        title = stringResource(R.string.appearance_motion_feedback),
        items = buildList {
            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.reduce_motion)) },
                    supportingContent = { Text(stringResource(R.string.reduce_motion_desc)) },
                    leadingContent = {
                        Icon(
                            Icons.Rounded.MotionPhotosOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = reduceMotion,
                            onCheckedChange = { appearance.reduceMotion.set(it) }
                        )
                    },
                    modifier = Modifier.clickable {
                        appearance.reduceMotion.set(!reduceMotion)
                    }
                )
            }
            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.haptic_feedback)) },
                    supportingContent = { Text(stringResource(R.string.haptic_feedback_desc)) },
                    leadingContent = {
                        Icon(
                            Icons.Rounded.Vibration,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = hapticsEnabled,
                            onCheckedChange = { appearance.hapticsEnabled.set(it) }
                        )
                    },
                    modifier = Modifier.clickable {
                        appearance.hapticsEnabled.set(!hapticsEnabled)
                    }
                )
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatDisplayGroup(
    settings: SettingsRepository,
) {
    val blurEffectsEnabled by settings.appearance.blurEffectsEnabled.state.collectAsState()
    val stickToBottom by settings.appearance.stickToBottom.state.collectAsState()
    val parseInlineDollarMath by settings.appearance.parseInlineDollarMath.state.collectAsState()
    val autoWrapCodeBlocks by settings.appearance.autoWrapCodeBlocks.state.collectAsState()
    val toolCallDisplayMode by settings.appearance.toolCallDisplayMode.state.collectAsState()
    val thinkingSegmentDisplayMode by settings.appearance.thinkingSegmentDisplayMode.state.collectAsState()
    val autoExpandActiveGroup by settings.appearance.autoExpandActiveGroup.state.collectAsState()
    val normalizedToolCallDisplayMode = ToolCallDisplayModes.normalize(toolCallDisplayMode)
    val normalizedThinkingSegmentDisplayMode =
        ThinkingSegmentDisplayModes.normalize(thinkingSegmentDisplayMode)
    SettingsGroup(
        title = stringResource(R.string.appearance_chat_display),
        items = buildList {
            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.stick_to_bottom)) },
                    supportingContent = { Text(stringResource(R.string.stick_to_bottom_desc)) },
                    leadingContent = {
                        Icon(
                            Icons.Rounded.VerticalAlignBottom,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = stickToBottom,
                            onCheckedChange = settings.appearance.stickToBottom::set,
                        )
                    },
                    modifier = Modifier.clickable {
                        settings.appearance.stickToBottom.set(!stickToBottom)
                    },
                )
            }
            add { MessageNavigationSetting(settings) }
            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.blur_effects)) },
                    supportingContent = { Text(stringResource(R.string.blur_effects_desc)) },
                    leadingContent = {
                        Icon(
                            Icons.Rounded.BlurOn,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = blurEffectsEnabled,
                            onCheckedChange = { settings.appearance.blurEffectsEnabled.set(it) }
                        )
                    },
                    modifier = Modifier.clickable { settings.appearance.blurEffectsEnabled.set(!blurEffectsEnabled) }
                )
            }
            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.parse_inline_dollar_math)) },
                    supportingContent = { Text(stringResource(R.string.parse_inline_dollar_math_desc)) },
                    leadingContent = {
                        Icon(
                            Icons.Rounded.Functions,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = parseInlineDollarMath,
                            onCheckedChange = settings.appearance.parseInlineDollarMath::set,
                        )
                    },
                    modifier = Modifier.clickable {
                        settings.appearance.parseInlineDollarMath.set(!parseInlineDollarMath)
                    },
                )
            }
            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.auto_wrap_code_blocks)) },
                    supportingContent = { Text(stringResource(R.string.auto_wrap_code_blocks_desc)) },
                    leadingContent = { Icon(Icons.AutoMirrored.Rounded.WrapText, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp)) },
                    trailingContent = {
                        Switch(checked = autoWrapCodeBlocks, onCheckedChange = settings.appearance.autoWrapCodeBlocks::set)
                    },
                    modifier = Modifier.clickable { settings.appearance.autoWrapCodeBlocks.set(!autoWrapCodeBlocks) },
                )
            }
            add { ToolDisplayItem(normalizedToolCallDisplayMode, settings.appearance.toolCallDisplayMode::set) }
            if (
                ThinkingSegmentDisplayModes.isAvailableFor(normalizedToolCallDisplayMode)
            ) {
                add {
                    ThinkingDisplayItem(
                        normalizedThinkingSegmentDisplayMode,
                        settings.appearance.thinkingSegmentDisplayMode::set,
                    )
                }
            }
            if (
                ThinkingSegmentDisplayModes.allowsAutoExpand(
                    normalizedThinkingSegmentDisplayMode,
                    normalizedToolCallDisplayMode,
                )
            ) {
                add {
                    SettingsItem(
                        headlineContent = {
                            Text(stringResource(R.string.auto_expand_active_group))
                        },
                        supportingContent = {
                            Text(
                                stringResource(
                                    R.string.auto_expand_active_group_desc
                                )
                            )
                        },
                        leadingContent = {
                            Icon(
                                painter = painterResource(
                                    R.drawable.material_symbol_expand_content_24
                                ),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp),
                            )
                        },
                        trailingContent = {
                            Switch(
                                checked = autoExpandActiveGroup,
                                onCheckedChange = {
                                    settings.appearance.autoExpandActiveGroup.set(it)
                                },
                            )
                        },
                        modifier = Modifier.clickable {
                            settings.appearance.autoExpandActiveGroup.set(
                                !autoExpandActiveGroup
                            )
                        },
                    )
                }
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolDisplayItem(
    normalizedToolCallDisplayMode: String,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = when (normalizedToolCallDisplayMode) {
        ToolCallDisplayModes.GROUPED_TIMELINE -> stringResource(R.string.tool_call_display_mode_grouped_timeline)
        else -> stringResource(R.string.tool_call_display_mode_timeline)
    }
    val selectedDescription = when (normalizedToolCallDisplayMode) {
        ToolCallDisplayModes.GROUPED_TIMELINE -> stringResource(R.string.tool_call_display_mode_grouped_timeline_desc)
        else -> stringResource(R.string.tool_call_display_mode_timeline_desc)
    }
    val options = listOf(
        ToolCallDisplayModes.TIMELINE to stringResource(R.string.tool_call_display_mode_timeline),
        ToolCallDisplayModes.GROUPED_TIMELINE to stringResource(R.string.tool_call_display_mode_grouped_timeline)
    )
    SettingsItem(
        headlineContent = { Text(stringResource(R.string.tool_call_display_mode)) },
        supportingContent = { Text(selectedDescription) },
        leadingContent = {
            Icon(
                painter = painterResource(R.drawable.material_symbol_lists_24),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
        },
        trailingContent = {
            Box {
                Text(
                    selectedLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.width(72.dp).padding(end = 4.dp),
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                AgoraDropdownMenu(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 16.dp,
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    options.forEach { (mode, label) ->
                        AgoraDropdownMenuItem(
                            text = { Text(label) },
                            leadingIcon = {
                                if (normalizedToolCallDisplayMode == mode) {
                                    Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                                }
                            },
                            onClick = {
                                onSelect(mode)
                                expanded = false
                            }
                        )
                    }
                }
            }
        },
        modifier = Modifier.clickable { expanded = true }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThinkingDisplayItem(
    normalizedThinkingSegmentDisplayMode: String,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = if (
        normalizedThinkingSegmentDisplayMode ==
            ThinkingSegmentDisplayModes.BOTTOM_SHEET
    ) {
        stringResource(R.string.thinking_segment_display_bottom_sheet)
    } else {
        stringResource(R.string.thinking_segment_display_card)
    }
    SettingsItem(
        headlineContent = {
            Text(stringResource(R.string.thinking_segment_display_mode))
        },
        supportingContent = {
            Text(stringResource(R.string.thinking_segment_display_mode_desc))
        },
        leadingContent = {
            Icon(
                Icons.Rounded.ViewAgenda,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
        },
        trailingContent = {
            Box {
                Text(
                    selectedLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                AgoraDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 16.dp,
                ) {
                    listOf(
                        ThinkingSegmentDisplayModes.CARD to
                            stringResource(R.string.thinking_segment_display_card),
                        ThinkingSegmentDisplayModes.BOTTOM_SHEET to
                            stringResource(R.string.thinking_segment_display_bottom_sheet),
                    ).forEach { (mode, label) ->
                        AgoraDropdownMenuItem(
                            text = { Text(label) },
                            leadingIcon = {
                                if (
                                    normalizedThinkingSegmentDisplayMode ==
                                        mode
                                ) {
                                    Icon(
                                        Icons.Rounded.Check,
                                        null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            },
                            onClick = {
                                onSelect(mode)
                                expanded = false
                            },
                        )
                    }
                }
            }
        },
        modifier = Modifier.clickable { expanded = true },
    )
}
