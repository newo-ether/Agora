package com.newoether.agora.viewmodel

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import com.newoether.agora.speech.DuplexVoiceEngine
import com.newoether.agora.speech.VoiceCallInputRoute
import com.newoether.agora.speech.VoiceCallOutputRoute
import com.newoether.agora.speech.VoiceEngineSlot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/**
 * Owns the in-call audio device state for the Voice Chat device switcher shown in the chat top
 * bar: the chosen output (earpiece / loudspeaker / Bluetooth) and input (phone / headset mic)
 * routes, whether a Bluetooth or headset endpoint is present, and the live session-active signal.
 * Route changes apply to the live engine for the rest of the call; a fresh engine starts from
 * system routing again after every hang-up.
 */
internal class VoiceAudioDeviceCoordinator(
    context: Context,
    private val engineSlot: VoiceEngineSlot<DuplexVoiceEngine>,
    uiState: StateFlow<VoiceChatUiState>,
    scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private val _devices = MutableStateFlow(VoiceAudioDeviceState())
    val devices: StateFlow<VoiceAudioDeviceState> = _devices.asStateFlow()

    /** Whether a Voice Chat session is open, without recomposing on every spectrum frame. */
    val isActive: StateFlow<Boolean> = uiState
        .map { it.isSessionOpen }
        .stateIn(scope, SharingStarted.Eagerly, false)

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) = refresh()
    }

    /** Starts a call: resets routing to system defaults and begins tracking device presence. */
    fun begin() {
        _devices.value = VoiceAudioDeviceState()
        refresh()
        runCatching {
            appContext.getSystemService(AudioManager::class.java)
                ?.registerAudioDeviceCallback(callback, null)
        }
    }

    /** Ends the call: stops tracking device presence and resets the switcher state. */
    fun end() {
        runCatching {
            appContext.getSystemService(AudioManager::class.java)
                ?.unregisterAudioDeviceCallback(callback)
        }
        _devices.value = VoiceAudioDeviceState()
    }

    /** Switches where call audio plays for the rest of this call. */
    fun setOutputRoute(route: VoiceCallOutputRoute) {
        engineSlot.current()?.setOutputRoute(route)
        _devices.update { it.copy(outputRoute = route) }
    }

    /** Switches which microphone captures for the rest of this call. */
    fun setInputRoute(route: VoiceCallInputRoute) {
        engineSlot.current()?.setInputRoute(route)
        _devices.update { it.copy(inputRoute = route) }
    }

    private fun refresh() {
        val am = appContext.getSystemService(AudioManager::class.java) ?: return
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val bluetooth = outputs.any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }
        // Speech-to-text treats "headset mic" as anything but the phone's own mic, so a
        // connected Bluetooth headset counts here too and the row stays available.
        val headset = bluetooth || outputs.any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
        _devices.update { it.copy(bluetoothConnected = bluetooth, headsetConnected = headset) }
    }
}
