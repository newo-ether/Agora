package com.newoether.agora.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.data.repository.ProviderSettings
import com.newoether.agora.ui.icons.AgoraMicFilledIcon
import com.newoether.agora.ui.icons.VoiceWaveformIcon
import com.newoether.agora.viewmodel.SpeechInputController
import com.newoether.agora.viewmodel.SpeechOutputController
import com.newoether.agora.viewmodel.VoiceChatController
import kotlinx.coroutines.flow.StateFlow

private enum class VoiceSection { STT, TTS, CALL }

/**
 * Two-level hub for voice capabilities. The overview lists Speech to Text and Text to Speech
 * with live status summaries and leaves room for upcoming Voice Chat controls.
 */
@Composable
internal fun SettingsVoicePage(
    speechInput: SpeechInputController,
    speechOutput: SpeechOutputController,
    voiceChat: VoiceChatController,
    providers: ProviderSettings,
    language: StateFlow<String>,
    onBack: () -> Unit,
) {
    var activeSection by remember { mutableStateOf<VoiceSection?>(null) }
    // STT/TTS opened from the Voice Call requirements list return to Voice Call, not the overview.
    var openedFromCall by remember { mutableStateOf(false) }
    var forward by remember { mutableStateOf(true) }
    val open: (VoiceSection) -> Unit = { section ->
        openedFromCall = activeSection == VoiceSection.CALL
        forward = true
        activeSection = section
    }
    val back: () -> Unit = {
        forward = false
        activeSection = if (openedFromCall && activeSection != VoiceSection.CALL) VoiceSection.CALL else null
        openedFromCall = false
    }

    BackHandler(enabled = activeSection != null, onBack = back)

    GuardedAnimatedContent(
        targetState = activeSection,
        forward = forward,
        contentKey = { it },
    ) { section ->
        when (section) {
            VoiceSection.STT -> SettingsSecondaryPane {
                SettingsSpeechRecognitionPage(speechInput, providers, back)
            }
            VoiceSection.TTS -> SettingsSecondaryPane {
                SettingsTextToSpeechPage(speechOutput, providers, back)
            }
            VoiceSection.CALL -> SettingsSecondaryPane {
                SettingsVoiceCallPage(
                    speechInput = speechInput,
                    speechOutput = speechOutput,
                    voiceChat = voiceChat,
                    language = language,
                    onBack = back,
                    onOpenStt = { open(VoiceSection.STT) },
                    onOpenTts = { open(VoiceSection.TTS) },
                )
            }
            null -> VoiceOverview(
                speechInput = speechInput,
                speechOutput = speechOutput,
                voiceChat = voiceChat,
                onBack = onBack,
                onOpenStt = { open(VoiceSection.STT) },
                onOpenTts = { open(VoiceSection.TTS) },
                onOpenCall = { open(VoiceSection.CALL) },
            )
        }
    }
}

@Composable
private fun VoiceOverview(
    speechInput: SpeechInputController,
    speechOutput: SpeechOutputController,
    voiceChat: VoiceChatController,
    onBack: () -> Unit,
    onOpenStt: () -> Unit,
    onOpenTts: () -> Unit,
    onOpenCall: () -> Unit,
) {
    val sttSettings by speechInput.settings.collectAsState()
    val ttsSettings by speechOutput.settings.collectAsState()
    val callAvailable by voiceChat.isAvailable.collectAsState()

    val sttStatus = voiceStatusSummary(
        enabled = sttSettings.enabled,
        activeName = sttSettings.active?.name,
    )
    val ttsStatus = voiceStatusSummary(
        enabled = ttsSettings.enabled,
        activeName = ttsSettings.active?.name,
    )

    CollapsingSettingsScaffold(
        title = stringResource(R.string.settings_voice),
        onBack = onBack,
    ) {
        SettingsGroupColumn {
            SettingsGroup(
                title = stringResource(R.string.settings_voice),
                items = listOf(
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.settings_stt_title)) },
                            supportingContent = { Text(sttStatus) },
                            leadingContent = {
                                Icon(AgoraMicFilledIcon, null, tint = voiceEntryTint(sttSettings.enabled))
                            },
                            modifier = Modifier.clickable(onClick = onOpenStt),
                        )
                    },
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.settings_tts_title)) },
                            supportingContent = { Text(ttsStatus) },
                            leadingContent = {
                                Icon(Icons.Rounded.VolumeUp, null, tint = voiceEntryTint(ttsSettings.enabled))
                            },
                            modifier = Modifier.clickable(onClick = onOpenTts),
                        )
                    },
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.voice_call_settings_title)) },
                            supportingContent = {
                                Text(
                                    stringResource(
                                        if (callAvailable) R.string.voice_call_settings_desc
                                        else R.string.voice_call_requires_both,
                                    ),
                                )
                            },
                            leadingContent = {
                                Icon(VoiceWaveformIcon, null, tint = voiceEntryTint(callAvailable))
                            },
                            modifier = Modifier.clickable(onClick = onOpenCall),
                        )
                    },
                ),
            )
        }
    }
}

@Composable
private fun voiceEntryTint(enabled: Boolean) = if (enabled) {
    MaterialTheme.colorScheme.primary
} else {
    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
}

@Composable
private fun voiceStatusSummary(enabled: Boolean, activeName: String?): String = when {
    !enabled -> stringResource(R.string.voice_status_off)
    !activeName.isNullOrBlank() -> stringResource(R.string.voice_status_on_with_config, activeName)
    else -> stringResource(R.string.voice_status_on_unconfigured)
}
