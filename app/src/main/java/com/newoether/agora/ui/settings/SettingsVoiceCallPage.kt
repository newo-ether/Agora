package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.WavingHand
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.THINKING_SOUND_DELAY_MS_RANGE
import com.newoether.agora.data.THINKING_SOUND_DELAY_MS_STEP
import com.newoether.agora.data.TextToSpeechConfig
import com.newoether.agora.data.ThinkingSoundLanguage
import com.newoether.agora.data.ThinkingSoundMode
import com.newoether.agora.data.VoiceBargeInSensitivity
import com.newoether.agora.data.VoiceEndOfTurnDelay
import com.newoether.agora.speech.LatencyFillerAudio
import com.newoether.agora.ui.common.PersistedSliderFeedbackGate
import com.newoether.agora.ui.icons.AgoraMicFilledIcon
import com.newoether.agora.viewmodel.SpeechInputController
import com.newoether.agora.viewmodel.SpeechOutputController
import com.newoether.agora.viewmodel.VoiceChatController
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow

/**
 * Voice Call tuning. When Speech to Text or Text to Speech is not ready, a requirements group at
 * the top lists what is missing and links straight to that page.
 */
@Composable
internal fun SettingsVoiceCallPage(
    speechInput: SpeechInputController,
    speechOutput: SpeechOutputController,
    voiceChat: VoiceChatController,
    language: StateFlow<String>,
    onBack: () -> Unit,
    onOpenStt: () -> Unit,
    onOpenTts: () -> Unit,
) {
    val prefs = voiceChat.callPreferences
    val settings by prefs.settings.collectAsState()
    val sttSettings by speechInput.settings.collectAsState()
    val ttsSettings by speechOutput.settings.collectAsState()
    val appLanguage by language.collectAsState()
    val sttReady = speechInput.isReady(sttSettings)
    val ttsReady = speechOutput.isReady(ttsSettings)
    // Same resolution the live call uses, so pre-generated lines carry the signature it looks up.
    val fillerLanguageTag = prefs.waitingLineLanguageTag(sttSettings.active?.language, appLanguage)
    val fillerConfig = ttsSettings.active?.takeIf { it.type != SpeechEngineType.SYSTEM }
    val fillerAudioItems: List<@Composable () -> Unit> = fillerConfig?.let { config ->
        listOf<@Composable () -> Unit>({
            FillerAudioItem(
                audio = speechOutput.fillerAudio,
                config = config,
                languageTag = fillerLanguageTag,
            )
        })
    }.orEmpty()
    // The wait drives both the tone and the spoken line, so one slider covers both modes.
    val thinkingSoundDelayItems: List<@Composable () -> Unit> =
        if (settings.thinkingSound == ThinkingSoundMode.OFF) {
            emptyList()
        } else {
            listOf<@Composable () -> Unit>({
                ThinkingSoundDelaySlider(
                    value = settings.thinkingSoundDelayMs,
                    onValueChange = prefs::setThinkingSoundDelayMs,
                )
            })
        }

    // The language only reaches the spoken line: the tone carries no words.
    val thinkingSoundLanguageItems: List<@Composable () -> Unit> =
        if (settings.thinkingSound != ThinkingSoundMode.SENTENCE) {
            emptyList()
        } else {
            listOf<@Composable () -> Unit>({
                val systemLabel = stringResource(R.string.voice_call_thinking_sound_language_auto)
                val options = listOf(
                    ThinkingSoundLanguage.AUTO.name to systemLabel,
                    // Language names keep their own spelling, as the app language picker does.
                    ThinkingSoundLanguage.CHINESE.name to "简体中文",
                    ThinkingSoundLanguage.ENGLISH.name to "English",
                )
                SpeechDropdownItem(
                    title = stringResource(R.string.voice_call_thinking_sound_language),
                    description = stringResource(R.string.voice_call_thinking_sound_language_desc),
                    icon = Icons.Rounded.Language,
                    selectedLabel = options.first { it.first == settings.thinkingSoundLanguage.name }.second,
                    options = options,
                    selectedKey = settings.thinkingSoundLanguage.name,
                    onSelect = { key ->
                        ThinkingSoundLanguage.entries.firstOrNull { it.name == key }
                            ?.let(prefs::setThinkingSoundLanguage)
                    },
                )
            })
        }

    CollapsingSettingsScaffold(
        title = stringResource(R.string.voice_call_settings_title),
        onBack = onBack,
    ) {
        SettingsGroupColumn {
            if (!sttReady || !ttsReady) {
                SettingsGroup(
                    title = stringResource(R.string.voice_call_requirements),
                    items = buildList {
                        if (!sttReady) add {
                            RequirementItem(
                                title = stringResource(R.string.settings_stt_title),
                                description = stringResource(R.string.voice_call_requirement_not_ready),
                                icon = AgoraMicFilledIcon,
                                onClick = onOpenStt,
                            )
                        }
                        if (!ttsReady) add {
                            RequirementItem(
                                title = stringResource(R.string.settings_tts_title),
                                description = stringResource(R.string.voice_call_requirement_not_ready),
                                icon = Icons.Rounded.VolumeUp,
                                onClick = onOpenTts,
                            )
                        }
                    },
                )
            }
            SettingsGroup(
                title = stringResource(R.string.voice_call_group_conversation),
                items = listOf<@Composable () -> Unit>(
                    {
                        SwitchItem(
                            title = stringResource(R.string.voice_call_barge_in),
                            description = stringResource(R.string.voice_call_barge_in_desc),
                            icon = Icons.Rounded.WavingHand,
                            checked = settings.bargeInEnabled,
                            onCheckedChange = prefs::setBargeInEnabled,
                        )
                    },
                    {
                        val options = listOf(
                            VoiceBargeInSensitivity.LOW.name to stringResource(R.string.voice_call_sensitivity_low),
                            VoiceBargeInSensitivity.MEDIUM.name to stringResource(R.string.voice_call_sensitivity_medium),
                            VoiceBargeInSensitivity.HIGH.name to stringResource(R.string.voice_call_sensitivity_high),
                        )
                        SpeechDropdownItem(
                            title = stringResource(R.string.voice_call_barge_in_sensitivity),
                            description = stringResource(R.string.voice_call_barge_in_sensitivity_desc),
                            icon = Icons.Rounded.Hearing,
                            selectedLabel = options.first { it.first == settings.bargeInSensitivity.name }.second,
                            options = options,
                            selectedKey = settings.bargeInSensitivity.name,
                            onSelect = { key ->
                                VoiceBargeInSensitivity.entries.firstOrNull { it.name == key }
                                    ?.let(prefs::setBargeInSensitivity)
                            },
                        )
                    },
                    {
                        val options = listOf(
                            VoiceEndOfTurnDelay.FAST.name to stringResource(R.string.voice_call_end_of_turn_fast),
                            VoiceEndOfTurnDelay.BALANCED.name to stringResource(R.string.voice_call_end_of_turn_balanced),
                            VoiceEndOfTurnDelay.PATIENT.name to stringResource(R.string.voice_call_end_of_turn_patient),
                        )
                        SpeechDropdownItem(
                            title = stringResource(R.string.voice_call_end_of_turn),
                            description = stringResource(R.string.voice_call_end_of_turn_desc),
                            icon = Icons.Rounded.Timer,
                            selectedLabel = options.first { it.first == settings.endOfTurnDelay.name }.second,
                            options = options,
                            selectedKey = settings.endOfTurnDelay.name,
                            onSelect = { key ->
                                VoiceEndOfTurnDelay.entries.firstOrNull { it.name == key }
                                    ?.let(prefs::setEndOfTurnDelay)
                            },
                        )
                    },
                    {
                        val options = listOf(
                            ThinkingSoundMode.OFF.name to stringResource(R.string.voice_call_thinking_sound_off),
                            ThinkingSoundMode.CHIME.name to stringResource(R.string.voice_call_thinking_sound_chime),
                            ThinkingSoundMode.SENTENCE.name to stringResource(R.string.voice_call_thinking_sound_sentence),
                        )
                        SpeechDropdownItem(
                            title = stringResource(R.string.voice_call_thinking_sound),
                            description = stringResource(R.string.voice_call_thinking_sound_desc),
                            icon = Icons.Rounded.MusicNote,
                            selectedLabel = options.first { it.first == settings.thinkingSound.name }.second,
                            options = options,
                            selectedKey = settings.thinkingSound.name,
                            onSelect = { key ->
                                ThinkingSoundMode.entries.firstOrNull { it.name == key }
                                    ?.let(prefs::setThinkingSound)
                            },
                        )
                    },
                ) + thinkingSoundDelayItems + thinkingSoundLanguageItems +
                    if (settings.thinkingSound == ThinkingSoundMode.SENTENCE) fillerAudioItems else emptyList(),
            )
        }
    }
}

@Composable
private fun FillerAudioItem(
    audio: LatencyFillerAudio,
    config: TextToSpeechConfig,
    languageTag: String,
) {
    val state by audio.state.collectAsState()
    // Re-entry, a voice change or a language change each re-read the disk for the current signature.
    LaunchedEffect(config, languageTag) { audio.refresh(config, languageTag) }
    DisposableEffect(audio) { onDispose { audio.stopPreview() } }

    val generating = state is LatencyFillerAudio.State.Generating
    SettingsItem(
        headlineContent = { Text(stringResource(R.string.voice_call_filler_audio)) },
        supportingContent = {
            Column {
                when (val current = state) {
                    is LatencyFillerAudio.State.NotGenerated -> {
                        Text(
                            if (current.cached > 0) {
                                stringResource(
                                    R.string.voice_call_filler_audio_partial,
                                    current.cached,
                                    current.total,
                                )
                            } else {
                                stringResource(R.string.voice_call_filler_audio_not_generated, current.total)
                            },
                        )
                    }
                    is LatencyFillerAudio.State.Generating -> {
                        val fraction = if (current.total > 0) {
                            (current.completed.toFloat() / current.total).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).height(4.dp),
                        )
                        Text(
                            stringResource(
                                R.string.voice_call_filler_audio_progress,
                                current.completed,
                                current.total,
                            ),
                        )
                    }
                    is LatencyFillerAudio.State.Ready -> {
                        Text(stringResource(R.string.voice_call_filler_audio_ready, current.total))
                    }
                }
            }
        },
        leadingContent = {
            Icon(Icons.Rounded.VolumeUp, null, tint = MaterialTheme.colorScheme.primary)
        },
        trailingContent = {
            // Every state carries a visible control, so the row never looks inert.
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (state) {
                    is LatencyFillerAudio.State.NotGenerated -> TextButton(
                        onClick = { audio.generate(config, languageTag) },
                        contentPadding = FILLER_BUTTON_PADDING,
                    ) {
                        Text(stringResource(R.string.voice_call_filler_audio_generate))
                    }
                    // Progress lives in the linear bar above; this slot stays empty on purpose.
                    is LatencyFillerAudio.State.Generating -> Unit
                    is LatencyFillerAudio.State.Ready -> {
                        IconButton(
                            onClick = { audio.preview(config, languageTag) },
                            modifier = Modifier.size(FILLER_CONTROL_SIZE),
                        ) {
                            Icon(
                                Icons.Rounded.PlayArrow,
                                contentDescription = stringResource(R.string.voice_call_filler_audio_preview),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        IconButton(
                            onClick = { audio.regenerate(config, languageTag) },
                            modifier = Modifier.size(FILLER_CONTROL_SIZE),
                        ) {
                            Icon(
                                Icons.Rounded.Refresh,
                                contentDescription = stringResource(R.string.voice_call_filler_audio_regenerate),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        },
        modifier = Modifier.clickable(enabled = !generating) {
            when (state) {
                is LatencyFillerAudio.State.Ready -> audio.preview(config, languageTag)
                else -> audio.generate(config, languageTag)
            }
        },
    )
}

/** Compact padding so the generate control still fits the trailing slot on a narrow screen. */
private val FILLER_BUTTON_PADDING = PaddingValues(horizontal = 8.dp, vertical = 0.dp)

/** Shared 40 dp touch target for the preview and regenerate buttons. */
private val FILLER_CONTROL_SIZE = 40.dp

@Composable
private fun SwitchItem(
    title: String,
    description: String,
    icon: ImageVector,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    SettingsItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(description) },
        leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onCheckedChange) },
        modifier = Modifier.clickable { onCheckedChange(!checked) },
    )
}

/**
 * How long Voice Chat waits before the thinking sound. The same value drives the tone and the
 * spoken line, so this row sits right under the mode picker and persists on release.
 */
@Composable
private fun ThinkingSoundDelaySlider(
    value: Int,
    onValueChange: (Int) -> Unit,
) {
    val range = THINKING_SOUND_DELAY_MS_RANGE
    val persisted = value.coerceIn(range)
    val sliderGate = remember(range) {
        PersistedSliderFeedbackGate(initialPersisted = persisted, toDisplay = { it.toFloat() })
    }
    LaunchedEffect(persisted) { sliderGate.reconcile(persisted) }
    val selected = sliderGate.displayed.roundToInt().coerceIn(range)

    SettingsItem(
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.voice_call_thinking_sound_delay),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(R.string.voice_call_thinking_sound_delay_value, selected),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        supportingContent = {
            Column {
                Text(stringResource(R.string.voice_call_thinking_sound_delay_desc))
                Slider(
                    value = selected.toFloat(),
                    onValueChange = sliderGate::updateFromGesture,
                    onValueChangeFinished = {
                        val committed = sliderGate.displayed.roundToInt().coerceIn(range)
                        if (committed != persisted) {
                            sliderGate.expectPersisted(committed, committed.toFloat())
                            onValueChange(committed)
                        } else {
                            sliderGate.settleWithoutWrite(persisted)
                        }
                    },
                    valueRange = range.first.toFloat()..range.last.toFloat(),
                    steps = (range.last - range.first) / THINKING_SOUND_DELAY_MS_STEP - 1,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        leadingContent = { Icon(Icons.Rounded.Timer, null, tint = MaterialTheme.colorScheme.primary) },
    )
}

@Composable
private fun RequirementItem(
    title: String,
    description: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    SettingsItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(description, color = MaterialTheme.colorScheme.error) },
        leadingContent = {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f))
        },
        trailingContent = { Icon(Icons.Rounded.ChevronRight, null) },
        modifier = Modifier.clickable(onClick = onClick),
    )
}
