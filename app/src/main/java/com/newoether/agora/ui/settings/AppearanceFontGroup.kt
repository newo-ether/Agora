package com.newoether.agora.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.repository.AppearanceSettings
import com.newoether.agora.data.repository.FontScaleSettings
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.theme.ColorSchemePreset
import com.newoether.agora.ui.theme.colorSchemeForPreset
import com.newoether.agora.util.readFontName
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppearanceFontGroup(
    appearance: AppearanceSettings,
    fontScales: FontScaleSettings,
    onInvalidFont: (String) -> Unit,
) {
    val codeBlockFontSizeSp by fontScales.codeBlockFontSizeSp.collectAsState()
    val fontPreference by appearance.fontPreference.state.collectAsState()
    val customFontPath by appearance.customFontPath.state.collectAsState()
    val customFontName by appearance.customFontName.state.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val invalidFontMessage = stringResource(R.string.font_invalid_file)

    // Clear custom font when switching away from custom
    LaunchedEffect(fontPreference) {
        if (fontPreference != "custom" && customFontPath.isNotBlank()) {
            withContext(Dispatchers.IO) { File(customFontPath).delete() }
            appearance.customFontPath.set("")
            appearance.customFontName.set("")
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
                            onInvalidFont(invalidFontMessage)
                        }
                        return@launch
                    }
                    val fontName = readFontName(dest)
                    withContext(Dispatchers.Main) {
                        appearance.customFontPath.set(dest.absolutePath)
                        appearance.customFontName.set(fontName)
                    }
                } catch (_: Exception) {}
            }
        }
    }

    SettingsGroup(
        title = stringResource(R.string.font_title),
        items = buildList {
            add { UiFontSizeSlider(fontScales) }
            add { ChatFontSizeSlider(fontScales) }
            add {
                CodeBlockFontSizeSlider(
                    value = codeBlockFontSizeSp,
                    readCurrent = fontScales::currentCodeBlockFontSizeSp,
                    onValueChange = fontScales::setCodeBlockFontSizeSp,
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
                                        onClick = { appearance.fontPreference.set(value); expanded = false }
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
