package com.newoether.agora.ui.settings

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VerticalAlignBottom
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.model.ToolCallDisplayModes
import com.newoether.agora.model.ThinkingSegmentDisplayModes
import com.newoether.agora.ui.theme.ColorSchemePreset
import com.newoether.agora.ui.theme.SchemeStyle
import com.newoether.agora.ui.theme.colorSchemeForPreset
import com.newoether.agora.util.readFontName
import com.newoether.agora.viewmodel.ChatViewModel
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsAppearancePage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val themeMode by viewModel.settings.appearance.themeMode.state.collectAsState()
    val amoledEnabled by viewModel.settings.appearance.amoledEnabled.state.collectAsState()
    val colorSchemeName by viewModel.settings.appearance.colorScheme.state.collectAsState()
    val schemeStyleName by viewModel.settings.appearance.schemeStyle.state.collectAsState()
    val dynamicColor by viewModel.settings.appearance.dynamicColor.state.collectAsState()
    val blurEffectsEnabled by viewModel.settings.appearance.blurEffectsEnabled.state.collectAsState()
    val reduceMotion by viewModel.settings.appearance.reduceMotion.state.collectAsState()
    val stickToBottom by viewModel.settings.appearance.stickToBottom.state.collectAsState()
    val parseInlineDollarMath by viewModel.settings.appearance.parseInlineDollarMath.state.collectAsState()
    val autoWrapCodeBlocks by viewModel.settings.appearance.autoWrapCodeBlocks.state.collectAsState()
    val codeBlockFontSizeSp by viewModel.settings.fontScales.codeBlockFontSizeSp.collectAsState()
    val hapticsEnabled by viewModel.settings.appearance.hapticsEnabled.state.collectAsState()

    val toolCallDisplayMode by viewModel.settings.appearance.toolCallDisplayMode.state.collectAsState()
    val thinkingSegmentDisplayMode by viewModel.settings.appearance.thinkingSegmentDisplayMode.state.collectAsState()
    val autoExpandActiveGroup by viewModel.settings.appearance.autoExpandActiveGroup.state.collectAsState()
    val fontPreference by viewModel.settings.appearance.fontPreference.state.collectAsState()
    val customFontPath by viewModel.settings.appearance.customFontPath.state.collectAsState()
    val customFontName by viewModel.settings.appearance.customFontName.state.collectAsState()
    val showDocFab by viewModel.settings.application.showDocumentationFab.state.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val invalidFontMessage = stringResource(R.string.font_invalid_file)
    val normalizedToolCallDisplayMode = ToolCallDisplayModes.normalize(toolCallDisplayMode)
    val normalizedThinkingSegmentDisplayMode =
        ThinkingSegmentDisplayModes.normalize(thinkingSegmentDisplayMode)

    // Clear custom font when switching away from custom
    LaunchedEffect(fontPreference) {
        if (fontPreference != "custom" && customFontPath.isNotBlank()) {
            withContext(Dispatchers.IO) { File(customFontPath).delete() }
            viewModel.settings.appearance.customFontPath.set("")
            viewModel.settings.appearance.customFontName.set("")
        }
    }

    val fontPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    // Delete old custom font file if it exists
                    customFontPath.takeIf { it.isNotBlank() }?.let { File(it).delete() }
                    val dest = File(context.filesDir, "custom_font_${java.util.UUID.randomUUID()}")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    }
                    // Validate magic bytes (TTF: 0x00010000, OTTO, true, typ1)
                    val magic = ByteArray(4)
                    dest.inputStream().use { it.read(magic) }
                    val validFont = when {
                        magic[0] == 0.toByte() && magic[1] == 1.toByte() && magic[2] == 0.toByte() && magic[3] == 0.toByte() -> true
                        magic[0] == 'O'.code.toByte() && magic[1] == 'T'.code.toByte() && magic[2] == 'T'.code.toByte() && magic[3] == 'O'.code.toByte() -> true
                        magic[0] == 't'.code.toByte() && magic[1] == 'r'.code.toByte() && magic[2] == 'u'.code.toByte() && magic[3] == 'e'.code.toByte() -> true
                        magic[0] == 't'.code.toByte() && magic[1] == 'y'.code.toByte() && magic[2] == 'p'.code.toByte() && magic[3] == '1'.code.toByte() -> true
                        else -> false
                    }
                    if (!validFont) {
                        dest.delete()
                        withContext(Dispatchers.Main) {
                            viewModel.emitSnackbar(invalidFontMessage)
                        }
                        return@launch
                    }
                    val fontName = readFontName(dest)
                    withContext(Dispatchers.Main) {
                        viewModel.settings.appearance.customFontPath.set(dest.absolutePath)
                        viewModel.settings.appearance.customFontName.set(fontName)
                    }
                } catch (_: Exception) {}
            }
        }
    }

    val isDynamicAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val currentPreset = try { ColorSchemePreset.valueOf(colorSchemeName) } catch (_: Exception) { ColorSchemePreset.FOREST }
    val currentStyle = try { SchemeStyle.valueOf(schemeStyleName) } catch (_: Exception) { SchemeStyle.TONAL_SPOT }
    val systemDark = isSystemInDarkTheme()
    val isDark = when (themeMode) {
        "LIGHT" -> false
        "DARK" -> true
        else -> systemDark
    }
    CollapsingSettingsScaffold(
        title = stringResource(R.string.appearance_title),
        onBack = onBack,
        floatingActionButton = { if (showDocFab) DocumentationFab("appearance.md") }
    ) {
            SettingsGroupColumn {
                val schemeAlpha = if (dynamicColor && isDynamicAvailable) 0.38f else 1f
                // ── Theme & Color ──
                SettingsGroup(
                    title = stringResource(R.string.appearance_theme_color),
                    items = buildList {
                        add {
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
                                                    onClick = { viewModel.settings.appearance.themeMode.set(mode); expanded = false }
                                                )
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.clickable { expanded = true }
                            )
                        }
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
                                onValueChange = viewModel.settings.appearance.amoledEnabled::set,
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
                                        onCheckedChange = { viewModel.settings.appearance.dynamicColor.set(it) },
                                    )
                                },
                                modifier = Modifier.clickable {
                                    viewModel.settings.appearance.dynamicColor.set(!dynamicColor)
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
                                                onClick = { viewModel.settings.appearance.colorScheme.set(preset.name); expanded = false }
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
                                                onClick = { viewModel.settings.appearance.schemeStyle.set(style.name); expanded = false }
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

                SidebarWidthSettingsGroup(viewModel.settings)

                // ── Motion & Feedback ──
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
                                        onCheckedChange = { viewModel.settings.appearance.reduceMotion.set(it) }
                                    )
                                },
                                modifier = Modifier.clickable {
                                    viewModel.settings.appearance.reduceMotion.set(!reduceMotion)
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
                                        onCheckedChange = { viewModel.settings.appearance.hapticsEnabled.set(it) }
                                    )
                                },
                                modifier = Modifier.clickable {
                                    viewModel.settings.appearance.hapticsEnabled.set(!hapticsEnabled)
                                }
                            )
                        }
                    }
                )

                // ── Chat Display ──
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
                                        onCheckedChange = viewModel.settings.appearance.stickToBottom::set,
                                    )
                                },
                                modifier = Modifier.clickable {
                                    viewModel.settings.appearance.stickToBottom.set(!stickToBottom)
                                },
                            )
                        }
                        add { MessageNavigationSetting(viewModel.settings) }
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
                                        onCheckedChange = { viewModel.settings.appearance.blurEffectsEnabled.set(it) }
                                    )
                                },
                                modifier = Modifier.clickable { viewModel.settings.appearance.blurEffectsEnabled.set(!blurEffectsEnabled) }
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
                                        onCheckedChange = viewModel.settings.appearance.parseInlineDollarMath::set,
                                    )
                                },
                                modifier = Modifier.clickable {
                                    viewModel.settings.appearance.parseInlineDollarMath.set(!parseInlineDollarMath)
                                },
                            )
                        }
                        add {
                            SettingsItem(
                                headlineContent = { Text(stringResource(R.string.auto_wrap_code_blocks)) },
                                supportingContent = { Text(stringResource(R.string.auto_wrap_code_blocks_desc)) },
                                leadingContent = { Icon(Icons.AutoMirrored.Rounded.WrapText, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp)) },
                                trailingContent = {
                                    Switch(checked = autoWrapCodeBlocks, onCheckedChange = viewModel.settings.appearance.autoWrapCodeBlocks::set)
                                },
                                modifier = Modifier.clickable { viewModel.settings.appearance.autoWrapCodeBlocks.set(!autoWrapCodeBlocks) },
                            )
                        }
                        add {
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
                                                        viewModel.settings.appearance.toolCallDisplayMode.set(mode)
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
                        if (
                            ThinkingSegmentDisplayModes.isAvailableFor(normalizedToolCallDisplayMode)
                        ) {
                            add {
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
                                                            viewModel.settings
                                                                .appearance.thinkingSegmentDisplayMode.set(mode)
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
                                                viewModel.settings.appearance.autoExpandActiveGroup.set(it)
                                            },
                                        )
                                    },
                                    modifier = Modifier.clickable {
                                        viewModel.settings.appearance.autoExpandActiveGroup.set(
                                            !autoExpandActiveGroup
                                        )
                                    },
                                )
                            }
                        }
                    }
                )

                // ── Font ──
                SettingsGroup(
                    title = stringResource(R.string.font_title),
                    items = buildList {
                        add { UiFontSizeSlider(viewModel.settings) }
                        add { ChatFontSizeSlider(viewModel.settings) }
                        add {
                            CodeBlockFontSizeSlider(
                                value = codeBlockFontSizeSp,
                                readCurrent = viewModel.settings.fontScales::currentCodeBlockFontSizeSp,
                                onValueChange = viewModel.settings.fontScales::setCodeBlockFontSizeSp,
                            )
                        }
                        add {
                            var expanded by remember { mutableStateOf(false) }
                            val selectedLabel = when (fontPreference) {
                                "system" -> stringResource(R.string.font_system_default)
                                "custom" -> stringResource(R.string.font_custom)
                                else -> stringResource(R.string.font_app_default)
                            }
                            val options = listOf(
                                "app_default" to stringResource(R.string.font_app_default),
                                "system" to stringResource(R.string.font_system_default),
                                "custom" to stringResource(R.string.font_custom)
                            )
                            SettingsItem(
                                headlineContent = { Text(stringResource(R.string.font_title)) },
                                supportingContent = { Text(selectedLabel) },
                                leadingContent = {
                                    Icon(
                                        Icons.Rounded.TextFields,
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
                                            options.forEach { (value, label) ->
                                                AgoraDropdownMenuItem(
                                                    text = { Text(label) },
                                                    leadingIcon = {
                                                        if (fontPreference == value) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                                                    },
                                                    onClick = { viewModel.settings.appearance.fontPreference.set(value); expanded = false }
                                                )
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.clickable { expanded = true }
                            )
                        }
                        if (fontPreference == "custom") {
                            add {
                                val hasFont by produceState(
                                    initialValue = false,
                                    customFontName,
                                    customFontPath,
                                ) {
                                    value = customFontName.isNotBlank() &&
                                        customFontPath.isNotBlank() &&
                                        withContext(Dispatchers.IO) {
                                            File(customFontPath).isFile
                                        }
                                }
                                SettingsItem(
                                    headlineContent = {
                                        Text(
                                            text = if (hasFont) customFontName else stringResource(R.string.font_no_file_selected),
                                            fontWeight = if (hasFont) FontWeight.Medium else FontWeight.Normal,
                                            color = if (hasFont) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    },
                                    supportingContent = {
                                        Text(
                                            text = stringResource(R.string.font_custom_pick),
                                            color = if (hasFont) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                        )
                                    },
                                    leadingContent = {
                                        Icon(
                                            imageVector = Icons.Rounded.UploadFile,
                                            contentDescription = null,
                                            tint = if (hasFont) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f) else MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    },
                                    modifier = Modifier.clickable { fontPickerLauncher.launch(arrayOf("font/*", "*/*")) }
                                )
                            }
                        }
                    }
                )
            }
            if (showDocFab) { Spacer(modifier = Modifier.height(80.dp)) }
    }
}
