package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Api
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.speechBase
import com.newoether.agora.data.speechKey
import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.TextToSpeechConfig
import com.newoether.agora.data.TtsProtocols
import com.newoether.agora.speech.LocalSpeechModelStatus
import com.newoether.agora.data.ModelDownloadSource
import com.newoether.agora.speech.LocalTtsModels
import com.newoether.agora.speech.SpeechLanguages
import com.newoether.agora.speech.SystemTtsVoiceOption
import com.newoether.agora.speech.TtsCloudPresets
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.rememberUnsavedChangesBack
import com.newoether.agora.viewmodel.ChatViewModel
import kotlinx.coroutines.launch

/** Everything editable on the page; compared with its start value to guard back navigation. */
private data class TtsDraft(
    val presetId: String,
    val baseUrl: String,
    val model: String,
    val useSavedKey: Boolean,
    val apiKey: String,
    val name: String,
    val voice: String,
    val language: String,
    val speed: Float,
    val downloadSource: String,
)

/**
 * Full-page editor for one TTS synthesizer. Cloud entries configure a vendor preset, endpoint,
 * API key, model and voice; local entries pick and download an ONNX voice model; system entries
 * pick an installed Android TTS voice, language hint and playback speed.
 */
@Composable
internal fun TextToSpeechEditor(
    initial: TextToSpeechConfig,
    isNew: Boolean,
    viewModel: ChatViewModel,
    onBack: () -> Unit,
) {
    val isCloud = initial.type == SpeechEngineType.CLOUD
    val isLocal = initial.type == SpeechEngineType.LOCAL
    val isSystem = initial.type == SpeechEngineType.SYSTEM
    val connections by viewModel.settings.providers.connections.collectAsState()
    val start = remember(initial.id) {
        val preset = TtsCloudPresets.byId(initial.presetId)
        val saved = connections.speechKey(preset.savedKeyProvider, preset.baseUrl, initial.baseUrl)
        val local = if (isLocal) LocalTtsModels.byId(initial.presetId) ?: LocalTtsModels.all.first() else null
        TtsDraft(
            presetId = local?.id ?: preset.id,
            baseUrl = initial.baseUrl,
            model = initial.model,
            useSavedKey = saved != null && (isNew || initial.apiKey == saved.key),
            apiKey = initial.apiKey,
            name = initial.name,
            voice = initial.voice.ifBlank { local?.defaultVoiceId.orEmpty() },
            language = initial.language,
            speed = initial.speed,
            downloadSource = ModelDownloadSource.fromId(initial.downloadSource).id,
        )
    }
    var draft by remember(initial.id) { mutableStateOf(start) }
    var systemVoices by remember(initial.id) { mutableStateOf<List<SystemTtsVoiceOption>>(emptyList()) }
    if (isSystem) {
        LaunchedEffect(initial.id) {
            systemVoices = viewModel.speechOutput.listSystemVoices()
        }
    }

    val preset = TtsCloudPresets.byId(draft.presetId)
    val localModel = if (isLocal) LocalTtsModels.byId(draft.presetId) ?: LocalTtsModels.all.first() else null
    val localStatuses by viewModel.speechOutput.localModels.status.collectAsState()
    val localInstalled = localModel != null && localStatuses[localModel.id] == LocalSpeechModelStatus.Installed
    val showLanguage = isSystem || (isCloud && preset.supportsLanguageHint) || (localModel?.languages?.isNotEmpty() == true)
    val showSpeed = !isCloud || preset.protocol == TtsProtocols.OPENAI || preset.protocol == TtsProtocols.ELEVENLABS
    val savedKey = connections.speechKey(preset.savedKeyProvider, preset.baseUrl, draft.baseUrl)
    val usingSavedKey = savedKey != null && draft.useSavedKey
    val effectiveKey = if (usingSavedKey) savedKey.key else draft.apiKey.trim()
    val systemName = stringResource(R.string.tts_type_system)
    val defaultName = when {
        isCloud -> preset.configName ?: draft.model.trim().ifBlank { preset.displayName }
        localModel != null -> localModel.displayName
        else -> systemName
    }
    val page = rememberCoroutineScope()
    var expected by remember(initial.id) { mutableStateOf(initial.takeUnless { isNew }) }
    var saving by remember(initial.id) { mutableStateOf(false) }
    val canSave = !saving && when {
        isCloud -> draft.baseUrl.isNotBlank() && draft.model.isNotBlank() &&
            (!preset.keyRequired || effectiveKey.isNotBlank())
        isLocal -> localInstalled
        else -> true
    }

    val guardedBack = rememberUnsavedChangesBack(hasUnsavedChanges = draft != start, onBack = onBack)

    fun buildConfig(): TextToSpeechConfig = initial.copy(
        name = draft.name.trim().ifBlank { defaultName },
        protocol = if (isCloud) preset.protocol else TtsProtocols.OPENAI,
        presetId = when {
            isCloud -> preset.id
            localModel != null -> localModel.id
            else -> ""
        },
        baseUrl = if (isCloud) draft.baseUrl.trim() else "",
        model = when {
            isCloud -> draft.model.trim()
            localModel != null -> localModel.displayName
            else -> ""
        },
        apiKey = if (isCloud) effectiveKey else "",
        voice = draft.voice.trim(),
        language = if (showLanguage) draft.language else "",
        speed = if (showSpeed) draft.speed else 1.0f,
        downloadSource = if (isLocal) draft.downloadSource else "",
    )

    fun save() {
        if (!canSave) return
        if (saving) return
        saving = true
        val submitted = draft
        val config = buildConfig()
        val operation = viewModel.speechOutput.profiles.save(expected, config, savedKey.takeIf { usingSavedKey })
        page.launch {
            val saved = operation.await()
            saving = false
            if (saved) {
                expected = config
                if (draft == submitted) onBack()
            }
        }
    }

    CollapsingSettingsScaffold(
        title = stringResource(if (isNew) R.string.tts_add else R.string.tts_edit),
        onBack = guardedBack,
        scrollState = rememberSettingsScrollState(),
        actions = {
            IconButton(onClick = ::save, enabled = canSave) {
                Icon(Icons.Rounded.Save, stringResource(R.string.save))
            }
        },
    ) {
        SettingsGroupColumn {
            if (localModel != null) {
                LocalTtsModelGroup(
                    store = viewModel.speechOutput.localModels,
                    model = localModel,
                    source = ModelDownloadSource.fromId(draft.downloadSource),
                    onModelChange = { next ->
                        draft = draft.copy(
                            presetId = next.id,
                            voice = next.defaultVoiceId,
                            language = draft.language.takeIf { it in next.languages }.orEmpty(),
                        )
                    },
                    onSourceChange = { draft = draft.copy(downloadSource = it.id) },
                )
            }
            if (isCloud) {
                SettingsGroup(
                    title = stringResource(R.string.speech_connection),
                    items = buildList {
                        add {
                            val customLabel = stringResource(R.string.speech_preset_custom)
                            SpeechDropdownItem(
                                title = stringResource(R.string.speech_provider),
                                description = stringResource(R.string.speech_provider_desc),
                                icon = Icons.Rounded.Api,
                                selectedLabel = if (preset.custom) customLabel else preset.displayName,
                                options = TtsCloudPresets.all.map { p ->
                                    p.id to (if (p.custom) customLabel else p.displayName)
                                },
                                selectedKey = preset.id,
                                onSelect = { id ->
                                    if (id != draft.presetId) {
                                        val next = TtsCloudPresets.byId(id)
                                        draft = draft.copy(
                                            presetId = next.id,
                                            baseUrl = next.baseUrl,
                                            model = next.defaultModel,
                                            voice = next.defaultVoice,
                                            useSavedKey = true,
                                            apiKey = "",
                                        )
                                    }
                                },
                            )
                        }
                        add {
                            SettingsIconContent(icon = Icons.Rounded.Link) {
                                McpLabeledField(
                                    label = stringResource(R.string.speech_base_url),
                                    value = draft.baseUrl,
                                    onValueChange = { url ->
                                        draft = if (draft.baseUrl.speechBase() == url.speechBase()) {
                                            draft.copy(baseUrl = url)
                                        } else {
                                            draft.copy(baseUrl = url, apiKey = "", useSavedKey = false)
                                        }
                                    },
                                    keyboardType = KeyboardType.Uri,
                                    placeholder = "https://api.example.com/v1",
                                )
                            }
                        }
                        if (savedKey != null) {
                            add {
                                SettingsItem(
                                    headlineContent = {
                                        Text(stringResource(R.string.embedding_use_saved_key, preset.savedKeyProvider.orEmpty()))
                                    },
                                    supportingContent = { Text(stringResource(R.string.speech_use_saved_key_desc)) },
                                    leadingContent = {
                                        Icon(Icons.Rounded.VpnKey, null, tint = MaterialTheme.colorScheme.primary)
                                    },
                                    trailingContent = {
                                        Switch(
                                            checked = draft.useSavedKey,
                                            onCheckedChange = { draft = draft.copy(useSavedKey = it) },
                                        )
                                    },
                                    modifier = Modifier.clickable { draft = draft.copy(useSavedKey = !draft.useSavedKey) },
                                )
                            }
                        }
                        if (!usingSavedKey) {
                            add {
                                SettingsIconContent(icon = Icons.Rounded.VpnKey) {
                                    McpLabeledField(
                                        label = stringResource(R.string.embedding_api_key),
                                        value = draft.apiKey,
                                        onValueChange = { draft = draft.copy(apiKey = it) },
                                        password = true,
                                        placeholder = stringResource(R.string.embedding_api_key_hint),
                                    )
                                }
                            }
                        }
                        add {
                            SettingsIconContent(icon = Icons.Rounded.Tag) {
                                var modelMenu by remember { mutableStateOf(false) }
                                McpLabeledField(
                                    label = stringResource(R.string.model_id_label),
                                    value = draft.model,
                                    onValueChange = { draft = draft.copy(model = it) },
                                    placeholder = preset.defaultModel.ifBlank { "gpt-4o-mini-tts" },
                                    trailingContent = if (preset.models.size > 1) {
                                        {
                                            Box {
                                                IconButton(onClick = { modelMenu = true }) {
                                                    Icon(Icons.Rounded.ArrowDropDown, stringResource(R.string.speech_model_presets))
                                                }
                                                AgoraDropdownMenu(
                                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                                    tonalElevation = 16.dp,
                                                    expanded = modelMenu,
                                                    onDismissRequest = { modelMenu = false },
                                                ) {
                                                    preset.models.forEach { model ->
                                                        AgoraDropdownMenuItem(
                                                            text = { Text(model) },
                                                            onClick = {
                                                                draft = draft.copy(model = model)
                                                                modelMenu = false
                                                            },
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                        null
                                    },
                                )
                            }
                        }
                    },
                )
            }
            SettingsGroup(
                title = stringResource(R.string.tts_options),
                items = buildList {
                    when {
                        isCloud -> add {
                            SettingsIconContent(icon = Icons.Rounded.RecordVoiceOver) {
                                var voiceMenu by remember { mutableStateOf(false) }
                                McpLabeledField(
                                    label = stringResource(R.string.tts_voice),
                                    value = draft.voice,
                                    onValueChange = { draft = draft.copy(voice = it) },
                                    placeholder = preset.defaultVoice.ifBlank { "alloy" },
                                    trailingContent = if (preset.voices.isNotEmpty()) {
                                        {
                                            Box {
                                                IconButton(onClick = { voiceMenu = true }) {
                                                    Icon(Icons.Rounded.ArrowDropDown, stringResource(R.string.tts_voice_presets))
                                                }
                                                AgoraDropdownMenu(
                                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                                    tonalElevation = 16.dp,
                                                    expanded = voiceMenu,
                                                    onDismissRequest = { voiceMenu = false },
                                                ) {
                                                    preset.voices.forEach { v ->
                                                        val itemText = if (v.label != v.id) "${v.label} (${v.id})" else v.label
                                                        AgoraDropdownMenuItem(
                                                            text = { Text(itemText) },
                                                            onClick = {
                                                                draft = draft.copy(voice = v.id)
                                                                voiceMenu = false
                                                            },
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                        null
                                    },
                                )
                            }
                        }
                        localModel != null && localModel.voices.size > 1 -> add {
                            val selectedLabel = localModel.voices.firstOrNull { it.id == draft.voice }?.label
                                ?: localModel.voices.first().label
                            SpeechDropdownItem(
                                title = stringResource(R.string.tts_voice),
                                description = stringResource(R.string.tts_voice_desc),
                                icon = Icons.Rounded.RecordVoiceOver,
                                selectedLabel = selectedLabel,
                                options = localModel.voices.map { it.id to it.label },
                                selectedKey = draft.voice,
                                onSelect = { draft = draft.copy(voice = it) },
                            )
                        }
                        isSystem -> add {
                            val defaultLabel = stringResource(R.string.tts_voice_system_default)
                            val options = listOf("" to defaultLabel) + systemVoices.map { it.id to it.label }
                            val selectedLabel = options.firstOrNull { it.first == draft.voice }?.second
                                ?: draft.voice.ifBlank { defaultLabel }
                            SpeechDropdownItem(
                                title = stringResource(R.string.tts_voice),
                                description = stringResource(R.string.tts_voice_desc),
                                icon = Icons.Rounded.RecordVoiceOver,
                                selectedLabel = selectedLabel,
                                options = options,
                                selectedKey = draft.voice,
                                onSelect = { draft = draft.copy(voice = it) },
                            )
                        }
                    }
                    if (showSpeed) add {
                        SpeechDropdownItem(
                            title = stringResource(R.string.tts_speed),
                            description = stringResource(R.string.tts_speed_desc),
                            icon = Icons.Rounded.Speed,
                            selectedLabel = TtsCloudPresets.formatSpeed(draft.speed),
                            options = TtsCloudPresets.speedOptions.map { it.toString() to TtsCloudPresets.formatSpeed(it) },
                            selectedKey = draft.speed.toString(),
                            onSelect = { draft = draft.copy(speed = it.toFloatOrNull() ?: 1.0f) },
                        )
                    }
                    if (showLanguage) add {
                        val autoLabel = stringResource(R.string.speech_language_auto)
                        val choices = localModel?.let { m -> SpeechLanguages.choices.filter { it.first in m.languages } }
                            ?: SpeechLanguages.choices
                        val options = listOf("" to autoLabel) + choices
                        val current = options.firstOrNull { it.first == draft.language }?.second ?: draft.language
                        SpeechDropdownItem(
                            title = stringResource(R.string.speech_language),
                            description = stringResource(R.string.tts_language_desc),
                            icon = Icons.Rounded.Translate,
                            selectedLabel = current,
                            options = options,
                            selectedKey = draft.language,
                            onSelect = { draft = draft.copy(language = it) },
                        )
                    }
                    add {
                        SettingsIconContent(icon = Icons.AutoMirrored.Rounded.Label) {
                            McpLabeledField(
                                label = stringResource(R.string.model_name_label),
                                value = draft.name,
                                onValueChange = { draft = draft.copy(name = it) },
                                placeholder = defaultName.ifBlank { null },
                            )
                        }
                    }
                    add {
                        TtsTestSettingsItem(
                            viewModel = viewModel,
                            config = buildConfig(),
                            previewId = "tts_editor_test_${initial.id}",
                            enabled = canSave,
                        )
                    }
                },
            )
        }
    }
}
