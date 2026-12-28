package com.newoether.agora.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.HeadsetMic
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.speech.VoiceAudioDeviceState
import com.newoether.agora.speech.VoiceCallInputRoute
import com.newoether.agora.speech.VoiceCallOutputRoute
import com.newoether.agora.ui.chat.bottombar.CHAT_DROPDOWN_MENU_ICON_SIZE_DP
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem

/**
 * In-call audio device switcher in the chat top bar while Voice Chat is active: where the call
 * audio plays (earpiece, loudspeaker, Bluetooth) and which microphone captures (phone, headset).
 * The icon mirrors the effective output; rows stay enabled only while their device is available.
 */
@Composable
internal fun VoiceAudioDeviceControl(
    state: VoiceAudioDeviceState,
    buttonSize: Dp,
    onOutputRoute: (VoiceCallOutputRoute) -> Unit,
    onInputRoute: (VoiceCallInputRoute) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val haptics = LocalAgoraHaptics.current

    val effectiveOutput = state.outputRoute
    val effectiveInput = state.inputRoute
    val buttonIcon = when (effectiveOutput) {
        VoiceCallOutputRoute.EARPIECE -> Icons.Rounded.PhoneInTalk
        VoiceCallOutputRoute.BLUETOOTH -> Icons.Rounded.Bluetooth
        VoiceCallOutputRoute.WIRED_HEADSET -> Icons.Rounded.HeadsetMic
        else -> Icons.Rounded.SurroundSound
    }

    Box {
        IconButton(
            onClick = { expanded = true },
            modifier = Modifier.size(buttonSize),
        ) {
            Icon(
                buttonIcon,
                contentDescription = stringResource(R.string.voice_audio_devices),
                modifier = Modifier.size(26.dp),
            )
        }
        AgoraDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 16.dp,
        ) {
            AudioDeviceSectionHeader(stringResource(R.string.voice_audio_output))
            AudioDeviceRow(
                icon = Icons.Rounded.PhoneInTalk,
                label = stringResource(R.string.voice_audio_earpiece),
                selected = effectiveOutput == VoiceCallOutputRoute.EARPIECE,
                enabled = state.earpieceAvailable,
                onClick = {
                    expanded = false
                    haptics.selection()
                    onOutputRoute(VoiceCallOutputRoute.EARPIECE)
                },
            )
            AudioDeviceRow(
                icon = Icons.Rounded.SurroundSound,
                label = stringResource(R.string.voice_audio_speaker),
                selected = effectiveOutput == VoiceCallOutputRoute.SPEAKER,
                enabled = state.speakerAvailable,
                onClick = {
                    expanded = false
                    haptics.selection()
                    onOutputRoute(VoiceCallOutputRoute.SPEAKER)
                },
            )
            AudioDeviceRow(
                icon = Icons.Rounded.Bluetooth,
                label = stringResource(R.string.voice_audio_bluetooth),
                selected = effectiveOutput == VoiceCallOutputRoute.BLUETOOTH,
                enabled = state.bluetoothConnected,
                onClick = {
                    expanded = false
                    haptics.selection()
                    onOutputRoute(VoiceCallOutputRoute.BLUETOOTH)
                },
            )
            if (state.wiredConnected) {
                AudioDeviceRow(
                    icon = Icons.Rounded.HeadsetMic,
                    label = stringResource(R.string.voice_audio_wired_headset),
                    selected = effectiveOutput == VoiceCallOutputRoute.WIRED_HEADSET,
                    enabled = true,
                    onClick = {
                        expanded = false
                        haptics.selection()
                        onOutputRoute(VoiceCallOutputRoute.WIRED_HEADSET)
                    },
                )
            }
            AudioDeviceSectionHeader(stringResource(R.string.voice_audio_input))
            AudioDeviceRow(
                icon = Icons.Rounded.Mic,
                label = stringResource(R.string.voice_audio_phone_mic),
                selected = effectiveInput == VoiceCallInputRoute.PHONE_MIC,
                enabled = true,
                onClick = {
                    expanded = false
                    haptics.selection()
                    onInputRoute(VoiceCallInputRoute.PHONE_MIC)
                },
            )
            AudioDeviceRow(
                icon = Icons.Rounded.HeadsetMic,
                label = stringResource(R.string.voice_audio_headset_mic),
                selected = effectiveInput == VoiceCallInputRoute.HEADSET_MIC,
                enabled = state.headsetConnected,
                onClick = {
                    expanded = false
                    haptics.selection()
                    onInputRoute(VoiceCallInputRoute.HEADSET_MIC)
                },
            )
        }
    }
}

@Composable
private fun AudioDeviceSectionHeader(label: String) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
    )
}

@Composable
private fun AudioDeviceRow(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    AgoraDropdownMenuItem(
        text = { Text(label) },
        onClick = onClick,
        enabled = enabled,
        leadingIcon = {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp),
            )
        },
        trailingIcon = if (selected) {
            {
                Icon(
                    Icons.Rounded.Check,
                    contentDescription = null,
                    modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp),
                )
            }
        } else {
            null
        },
    )
}