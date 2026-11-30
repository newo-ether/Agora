package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.WavingHand
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.data.VoiceBargeInSensitivity
import com.newoether.agora.data.VoiceEndOfTurnDelay
import com.newoether.agora.ui.icons.AgoraMicFilledIcon
import com.newoether.agora.viewmodel.ChatViewModel

/**
 * Voice Call tuning. When Speech to Text or Text to Speech is not ready, a requirements group at
 * the top lists what is missing and links straight to that page.
 */
@Composable
fun SettingsVoiceCallPage(
    viewModel: ChatViewModel,
    onBack: () -> Unit,
    onOpenStt: () -> Unit,
    onOpenTts: () -> Unit,
) {
    val prefs = viewModel.voiceChat.callPreferences
    val settings by prefs.settings.collectAsState()
    val sttSettings by viewModel.speechInput.settings.collectAsState()
    val ttsSettings by viewModel.speechOutput.settings.collectAsState()
    val sttReady = viewModel.speechInput.isReady(sttSettings)
    val ttsReady = viewModel.speechOutput.isReady(ttsSettings)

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
                items = listOf(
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
                        SwitchItem(
                            title = stringResource(R.string.voice_call_thinking_chime),
                            description = stringResource(R.string.voice_call_thinking_chime_desc),
                            icon = Icons.Rounded.MusicNote,
                            checked = settings.thinkingChime,
                            onCheckedChange = prefs::setThinkingChime,
                        )
                    },
                    {
                        SwitchItem(
                            title = stringResource(R.string.voice_call_thinking_filler),
                            description = stringResource(R.string.voice_call_thinking_filler_desc),
                            icon = Icons.Rounded.RecordVoiceOver,
                            checked = settings.thinkingFiller,
                            onCheckedChange = prefs::setThinkingFiller,
                        )
                    },
                ),
            )
        }
    }
}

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
