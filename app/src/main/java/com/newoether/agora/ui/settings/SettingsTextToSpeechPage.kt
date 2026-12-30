package com.newoether.agora.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.TextToSpeechConfig
import com.newoether.agora.data.repository.ProviderSettings
import com.newoether.agora.speech.LocalTtsModels
import com.newoether.agora.speech.SpeechLanguages
import com.newoether.agora.speech.TtsCloudPresets
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.DialogWindowEdgeToEdge
import com.newoether.agora.ui.components.sheetOptionClickable
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.ui.motion.MotionAwareModalBottomSheet as ModalBottomSheet
import com.newoether.agora.viewmodel.SpeechOutputController
import kotlinx.coroutines.launch

/** Which synthesizer the editor shows; a null route is the list page itself. */
internal data class TtsEditorRoute(val initial: TextToSpeechConfig, val isNew: Boolean)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsTextToSpeechPage(
    speechOutput: SpeechOutputController,
    providers: ProviderSettings,
    onBack: () -> Unit,
) {
    var editorRoute by remember { mutableStateOf<TtsEditorRoute?>(null) }
    var pendingDelete by remember { mutableStateOf<TextToSpeechConfig?>(null) }
    var showTypePicker by remember { mutableStateOf(false) }
    var typeActionInFlight by remember { mutableStateOf(false) }
    var typeActionGeneration by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val motionPolicy = LocalAgoraMotionPolicy.current
    val typeSheetState = rememberModalBottomSheetState()

    val pickType: (SpeechEngineType) -> Unit = { type ->
        if (!typeActionInFlight) {
            typeActionInFlight = true
            val generation = ++typeActionGeneration
            editorRoute = TtsEditorRoute(newTtsConfig(type), isNew = true)
            if (motionPolicy.allowSpatialTransitions) {
                scope.launch {
                    try {
                        typeSheetState.hide()
                    } finally {
                        if (typeActionGeneration == generation) {
                            showTypePicker = false
                            typeActionInFlight = false
                        }
                    }
                }
            } else {
                showTypePicker = false
                typeActionInFlight = false
            }
        }
    }

    BackHandler(enabled = editorRoute != null) { editorRoute = null }

    GuardedAnimatedContent(
        targetState = editorRoute,
        forward = editorRoute != null,
        contentKey = { route -> route?.initial?.id },
    ) { route ->
        if (route != null) {
            SettingsSecondaryPane {
                TextToSpeechEditor(
                    initial = route.initial,
                    isNew = route.isNew,
                    speechOutput = speechOutput,
                    providers = providers,
                    onBack = { if (editorRoute === route) editorRoute = null },
                )
            }
        } else {
            TextToSpeechList(
                speechOutput = speechOutput,
                onBack = onBack,
                onAdd = {
                    typeActionGeneration += 1
                    typeActionInFlight = false
                    showTypePicker = true
                },
                onEdit = { editorRoute = TtsEditorRoute(it, isNew = false) },
                onDelete = { pendingDelete = it },
            )
        }
    }

    if (showTypePicker) {
        ModalBottomSheet(
            onDismissRequest = {
                typeActionGeneration += 1
                typeActionInFlight = false
                showTypePicker = false
            },
            sheetState = typeSheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            DialogWindowEdgeToEdge()
            Text(
                text = stringResource(R.string.tts_choose_type),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            Spacer(modifier = Modifier.height(8.dp))
            listOf(
                Triple(SpeechEngineType.CLOUD, R.string.speech_type_cloud, R.string.tts_type_cloud_desc),
                Triple(SpeechEngineType.LOCAL, R.string.speech_type_local, R.string.tts_type_local_desc),
                Triple(SpeechEngineType.SYSTEM, R.string.tts_type_system, R.string.tts_type_system_desc),
            ).forEach { (type, titleRes, descRes) ->
                SettingsItem(
                    headlineContent = { Text(stringResource(titleRes), fontWeight = FontWeight.Medium) },
                    supportingContent = {
                        Text(stringResource(descRes), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    leadingContent = {
                        Icon(speechTypeIcon(type), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    },
                    startPadding = SETTINGS_ITEM_SHEET_PADDING,
                    endPadding = SETTINGS_ITEM_SHEET_PADDING,
                    modifier = Modifier.fillMaxWidth().sheetOptionClickable(enabled = !typeActionInFlight) {
                        pickType(type)
                    },
                )
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    pendingDelete?.let { config ->
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.tts_delete_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.speech_delete_confirm, config.name)) },
            confirmButton = {
                TextButton(onClick = {
                    speechOutput.profiles.delete(config)
                    pendingDelete = null
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

internal fun newTtsConfig(type: SpeechEngineType): TextToSpeechConfig = when (type) {
    SpeechEngineType.CLOUD -> {
        val preset = TtsCloudPresets.all.first()
        TextToSpeechConfig(
            name = "",
            type = type,
            protocol = preset.protocol,
            presetId = preset.id,
            baseUrl = preset.baseUrl,
            model = preset.defaultModel,
            voice = preset.defaultVoice,
        )
    }
    SpeechEngineType.LOCAL -> {
        val model = LocalTtsModels.all.first()
        TextToSpeechConfig(
            name = "",
            type = type,
            presetId = model.id,
            model = model.displayName,
            voice = model.defaultVoiceId,
        )
    }
    SpeechEngineType.SYSTEM -> TextToSpeechConfig(name = "", type = type)
}

@Composable
private fun TextToSpeechList(
    speechOutput: SpeechOutputController,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (TextToSpeechConfig) -> Unit,
    onDelete: (TextToSpeechConfig) -> Unit,
) {
    val settings by speechOutput.settings.collectAsState()
    var menuFor by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(settings.configs.size) { menuFor = null }
    val activeId = settings.active?.id

    CollapsingSettingsScaffold(
        title = stringResource(R.string.settings_tts_title),
        onBack = onBack,
    ) {
        SettingsGroupColumn {
            SettingsGroup(
                title = stringResource(R.string.settings_tts_title),
                items = listOf(
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.tts_enable)) },
                            supportingContent = { Text(stringResource(R.string.tts_enable_desc)) },
                            leadingContent = { Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, tint = MaterialTheme.colorScheme.primary) },
                            trailingContent = {
                                Switch(checked = settings.enabled, onCheckedChange = speechOutput::setEnabled)
                            },
                            modifier = Modifier.clickable { speechOutput.setEnabled(!settings.enabled) },
                        )
                    },
                    {
                        TtsTestSettingsItem(
                            speechOutput = speechOutput,
                            config = settings.active,
                            previewId = "tts_settings_test",
                        )
                    },
                ),
            )
            SettingsGroup(
                title = stringResource(R.string.tts_synthesizers),
                items = buildList {
                    if (settings.configs.isEmpty()) {
                        add {
                            SettingsItem(
                                headlineContent = {
                                    Text(
                                        stringResource(R.string.tts_no_synthesizers),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                leadingContent = {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.VolumeOff,
                                        null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                    )
                                },
                                modifier = Modifier.heightIn(min = 64.dp),
                            )
                        }
                    }
                    settings.configs.forEach { config ->
                        add {
                            SettingsItem(
                                headlineContent = { Text(config.name) },
                                supportingContent = { Text(ttsConfigSummary(config)) },
                                leadingContent = {
                                    RadioButton(
                                        selected = config.id == activeId,
                                        onClick = { speechOutput.profiles.select(config) },
                                    )
                                },
                                trailingContent = {
                                    Box {
                                        IconButton(onClick = { menuFor = config.id }) {
                                            Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.options))
                                        }
                                        AgoraDropdownMenu(
                                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                            tonalElevation = 16.dp,
                                            expanded = menuFor == config.id,
                                            onDismissRequest = { menuFor = null },
                                        ) {
                                            AgoraDropdownMenuItem(
                                                text = { Text(stringResource(R.string.edit)) },
                                                leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                                                onClick = {
                                                    menuFor = null
                                                    onEdit(config)
                                                },
                                            )
                                            AgoraDropdownMenuItem(
                                                text = {
                                                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                                                },
                                                leadingIcon = {
                                                    Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error)
                                                },
                                                onClick = {
                                                    menuFor = null
                                                    onDelete(config)
                                                },
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier.clickable { speechOutput.profiles.select(config) },
                            )
                        }
                    }
                    add { SettingsAddItem(label = stringResource(R.string.tts_add), onClick = onAdd) }
                },
            )
        }
    }
}

@Composable
private fun ttsConfigSummary(config: TextToSpeechConfig): String = when (config.type) {
    SpeechEngineType.CLOUD -> {
        val preset = TtsCloudPresets.byId(config.presetId)
        val vendor = if (preset.custom) stringResource(R.string.speech_preset_custom) else preset.displayName
        val voiceLabel = preset.voices.firstOrNull { it.id == config.voice }?.label ?: config.voice
        listOf(vendor, config.model, voiceLabel).filter { it.isNotBlank() }.joinToString(" · ")
    }
    SpeechEngineType.LOCAL -> {
        val local = LocalTtsModels.byId(config.presetId)
        val voiceLabel = local?.voices?.takeIf { it.size > 1 }?.firstOrNull { it.id == config.voice }?.label.orEmpty()
        listOf(stringResource(R.string.speech_type_local), local?.displayName ?: config.model, voiceLabel)
            .filter { it.isNotBlank() }.joinToString(" · ")
    }
    SpeechEngineType.SYSTEM -> {
        val base = stringResource(R.string.tts_type_system)
        val langLabel = config.language.takeIf { it.isNotBlank() }?.let { code ->
            SpeechLanguages.choices.firstOrNull { it.first == code }?.second ?: code
        }.orEmpty()
        listOf(base, langLabel).filter { it.isNotBlank() }.joinToString(" · ")
    }
}
