package com.newoether.agora.speech

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecord
import android.os.Build

/** In-call speaker routing. [AUTO] follows the system: Bluetooth when connected, else loudspeaker. */
enum class VoiceCallOutputRoute { AUTO, EARPIECE, SPEAKER, BLUETOOTH }

/** In-call microphone routing. [AUTO] follows the system: headset mic when connected, else phone mic. */
enum class VoiceCallInputRoute { AUTO, PHONE_MIC, HEADSET_MIC }

/**
 * Live audio routing for one voice call. Choices are per-call: a fresh engine starts at
 * [VoiceCallOutputRoute.AUTO] / [VoiceCallInputRoute.AUTO] after every hang-up, so the next
 * call begins from system routing again.
 */
internal class VoiceCallAudioRouter(private val audioManager: AudioManager?) {
    @Volatile var outputRoute: VoiceCallOutputRoute = VoiceCallOutputRoute.AUTO
    @Volatile var inputRoute: VoiceCallInputRoute = VoiceCallInputRoute.AUTO

    /** Points call playback at the current [outputRoute]; requires communication mode to be set. */
    fun applyOutput() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (outputRoute == VoiceCallOutputRoute.AUTO) {
            runCatching { am.clearCommunicationDevice() }
            return
        }
        val commDevices = am.availableCommunicationDevices
        val target = when (outputRoute) {
            VoiceCallOutputRoute.EARPIECE ->
                commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
            VoiceCallOutputRoute.SPEAKER ->
                commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            VoiceCallOutputRoute.BLUETOOTH ->
                commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            VoiceCallOutputRoute.AUTO -> null
        } ?: return
        runCatching { am.setCommunicationDevice(target) }
    }

    /** Points the live recorder at the current [inputRoute]; [VoiceCallInputRoute.AUTO] keeps the system default. */
    fun applyInput(record: AudioRecord?) {
        val am = audioManager ?: return
        val rec = record ?: return
        if (inputRoute == VoiceCallInputRoute.AUTO) return
        val inputs = am.getDevices(AudioManager.GET_DEVICES_INPUTS)
        val target = when (inputRoute) {
            VoiceCallInputRoute.PHONE_MIC ->
                inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
            VoiceCallInputRoute.HEADSET_MIC ->
                inputs.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                }
            VoiceCallInputRoute.AUTO -> null
        } ?: return
        runCatching { rec.setPreferredDevice(target) }
    }
}