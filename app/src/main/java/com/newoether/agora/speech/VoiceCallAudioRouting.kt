package com.newoether.agora.speech

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecord
import android.os.Build
import com.newoether.agora.data.SpeechInputDevices
import com.newoether.agora.util.DebugLog

enum class VoiceCallOutputRoute { AUTO, EARPIECE, SPEAKER, BLUETOOTH, WIRED_HEADSET }
enum class VoiceCallInputRoute { AUTO, PHONE_MIC, HEADSET_MIC }

/** Both the menu and the recorder use the communication path accepted for this call. */
internal data class VoiceAudioDeviceState(
    val outputRoute: VoiceCallOutputRoute = VoiceCallOutputRoute.AUTO,
    val inputRoute: VoiceCallInputRoute = VoiceCallInputRoute.AUTO,
    val bluetoothConnected: Boolean = false,
    val headsetConnected: Boolean = false,
    val wiredConnected: Boolean = false,
    val earpieceAvailable: Boolean = false,
    val speakerAvailable: Boolean = false,
)

/**
 * One call owns communication mode from connecting through hang-up, including calls whose
 * microphone is owned by Android SpeechRecognizer. The duplex recorder may attach off-main
 * or finish startup after a hang-up, so attaching and closing share the same lock.
 */
internal class VoiceCallAudioRouter(
    private val manager: AudioManager?,
    inputPreference: String,
) {
    private val preferPhone = SpeechInputDevices.normalize(inputPreference) == SpeechInputDevices.BUILTIN
    private var requested = VoiceCallOutputRoute.AUTO
    private var live = false
    private var closed = false
    private var ownsMode = false
    private var ownsSelection = false
    private var savedSpeaker: Boolean? = null
    private var startedSco = false
    private var selected: AudioDeviceInfo? = null
    private var recorder: AudioRecord? = null
    private var choices = emptyMap<VoiceCallOutputRoute, AudioDeviceInfo>()
    private var inputs = emptyList<AudioDeviceInfo>()
    var state = VoiceAudioDeviceState()
        private set

    @Synchronized
    fun open() {
        if (closed || live) return
        val am = manager ?: return
        live = true
        runCatching {
            if (am.mode == AudioManager.MODE_NORMAL) {
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                ownsMode = true
            }
        }.onFailure { DebugLog.w(TAG, "Could not request communication mode") }
        refresh()
    }

    /** On Android 12+ only communication sinks can be selected, even if A2DP is connected. */
    @Synchronized
    fun refresh() {
        if (closed) return
        val am = manager ?: return
        val outputs = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) am.availableCommunicationDevices
            else am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        }.getOrNull() ?: return
        inputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_INPUTS).toList() }.getOrDefault(emptyList())
        choices = buildMap {
            for (sink in outputs) {
                val route = sink.outputRoute() ?: continue
                if (route !in this || sink.id == selected?.id) put(route, sink)
            }
        }
        if (requested !in choices) requested = VoiceCallOutputRoute.AUTO
        val actual = selected
        if (actual != null && outputs.none { it.id == actual.id }) {
            selected = null
            if (startedSco) stopOwnSco(am)
        }
        state = state.copy(
            bluetoothConnected = VoiceCallOutputRoute.BLUETOOTH in choices,
            wiredConnected = VoiceCallOutputRoute.WIRED_HEADSET in choices,
            headsetConnected = headsetRoute() != null,
            earpieceAvailable = VoiceCallOutputRoute.EARPIECE in choices,
            speakerAvailable = VoiceCallOutputRoute.SPEAKER in choices,
        )
        val target = choices[requested] ?: automaticDevice()
        if (live && target != null) applyDevice(target)
        publishDevice()
    }

    /** Read the latest device, since an earlier callback may arrive after a second selection. */
    @Synchronized
    fun syncCommunicationDevice() {
        if (closed || !live || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val device = runCatching { manager?.communicationDevice }.getOrNull() ?: return
        if (selected?.id == device.id) return
        selected = device
        publishDevice()
    }

    @Synchronized
    fun setOutputRoute(route: VoiceCallOutputRoute) {
        if (closed) return
        val target = if (route == VoiceCallOutputRoute.AUTO) automaticDevice() else choices[route]
        if (target == null || (live && !applyDevice(target))) return
        requested = route
        publishDevice()
    }

    @Synchronized
    fun setInputRoute(route: VoiceCallInputRoute) {
        if (closed) return
        // A Bluetooth mic needs its matching communication sink (SCO or LE). Asking only
        // AudioRecord for a preferred source cannot establish that path for either recognizer.
        val output = when (route) {
            VoiceCallInputRoute.AUTO -> VoiceCallOutputRoute.AUTO
            VoiceCallInputRoute.HEADSET_MIC -> headsetRoute() ?: return
            VoiceCallInputRoute.PHONE_MIC -> when {
                state.outputRoute == VoiceCallOutputRoute.SPEAKER -> VoiceCallOutputRoute.SPEAKER
                state.earpieceAvailable -> VoiceCallOutputRoute.EARPIECE
                else -> VoiceCallOutputRoute.SPEAKER
            }
        }
        setOutputRoute(output)
    }

    private fun headsetRoute(): VoiceCallOutputRoute? {
        val current = selected?.outputRoute()
        if (current != null && current in choices && current.hasHeadsetMic()) return current
        return choices.keys.firstOrNull { it.hasHeadsetMic() }
    }

    private fun VoiceCallOutputRoute.hasHeadsetMic(): Boolean = when (this) {
        VoiceCallOutputRoute.BLUETOOTH -> true
        VoiceCallOutputRoute.WIRED_HEADSET -> inputs.any { it.outputRoute() == this }
        else -> false
    }

    private fun automaticDevice(): AudioDeviceInfo? {
        if (!preferPhone) {
            choices[VoiceCallOutputRoute.WIRED_HEADSET]?.let { return it }
            choices[VoiceCallOutputRoute.BLUETOOTH]?.let { return it }
        }
        return choices[VoiceCallOutputRoute.SPEAKER] ?: choices[VoiceCallOutputRoute.EARPIECE]
            ?: choices.values.firstOrNull()
    }

    private fun publishDevice() {
        val sink = selected ?: if (live && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { manager?.communicationDevice }.getOrNull()
        } else null
        val output = sink?.outputRoute() ?: VoiceCallOutputRoute.AUTO
        val input = when {
            output == VoiceCallOutputRoute.AUTO -> VoiceCallInputRoute.AUTO
            output.hasHeadsetMic() -> VoiceCallInputRoute.HEADSET_MIC
            else -> VoiceCallInputRoute.PHONE_MIC
        }
        state = state.copy(outputRoute = output, inputRoute = input)
        recorder?.let(::applyRecorderPreference)
    }

    private fun applyDevice(target: AudioDeviceInfo): Boolean {
        val am = manager ?: return false
        if (selected?.id == target.id) return true
        val wasUsingSco = startedSco
        val accepted = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.setCommunicationDevice(target).also { if (it) ownsSelection = true }
            } else {
                selectLegacy(am, target)
            }
        }.getOrDefault(false)
        if (accepted) {
            selected = target
        } else {
            if (!wasUsingSco && startedSco) stopOwnSco(am)
            DebugLog.w(TAG, "Communication device rejected type=${target.type}")
        }
        return accepted
    }

    @Suppress("DEPRECATION")
    private fun selectLegacy(am: AudioManager, target: AudioDeviceInfo): Boolean {
        if (savedSpeaker == null) savedSpeaker = am.isSpeakerphoneOn
        val bluetooth = target.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        if (bluetooth && !am.isBluetoothScoOn) {
            if (!am.isBluetoothScoAvailableOffCall) return false
            am.startBluetoothSco()
            startedSco = true
            am.isBluetoothScoOn = true
        } else if (!bluetooth) {
            stopOwnSco(am)
        }
        am.isSpeakerphoneOn = target.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        return true
    }

    @Suppress("DEPRECATION")
    private fun stopOwnSco(am: AudioManager) {
        if (!startedSco) return
        startedSco = false
        runCatching { am.isBluetoothScoOn = false }
        runCatching { am.stopBluetoothSco() }
    }

    /** Attach before startRecording, including a selection made during model warm-up. */
    @Synchronized
    fun attach(record: AudioRecord): Boolean {
        if (closed) return false
        recorder = record
        applyRecorderPreference(record)
        return true
    }

    @Synchronized
    fun detach(record: AudioRecord) {
        if (recorder === record) recorder = null
    }

    private fun applyRecorderPreference(record: AudioRecord) {
        val sink = selected
        val mic = if (state.inputRoute == VoiceCallInputRoute.HEADSET_MIC && sink != null) {
            val matching = inputs.filter { it.type == sink.type }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                matching.firstOrNull { runCatching { it.address == sink.address }.getOrDefault(false) }
                    ?: matching.singleOrNull()
            } else matching.singleOrNull()
        } else if (state.inputRoute == VoiceCallInputRoute.PHONE_MIC) {
            inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        } else null
        // A null device also clears a previous preference after a disconnect. Android can
        // finish pairing a Bluetooth input later, when its audio-device callback fires.
        if (!runCatching { record.setPreferredDevice(mic) }.getOrDefault(false)) {
            runCatching { record.setPreferredDevice(null) }
        }
    }

    @Synchronized
    @Suppress("DEPRECATION")
    fun close() {
        if (closed) return
        closed = true
        recorder = null
        state = VoiceAudioDeviceState()
        val am = manager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ownsSelection) runCatching { am.clearCommunicationDevice() }
        } else {
            stopOwnSco(am)
            savedSpeaker?.let { runCatching { am.isSpeakerphoneOn = it } }
        }
        if (ownsMode) runCatching {
            if (am.mode == AudioManager.MODE_IN_COMMUNICATION) am.mode = AudioManager.MODE_NORMAL
        }
    }

    private fun AudioDeviceInfo.outputRoute(): VoiceCallOutputRoute? = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> VoiceCallOutputRoute.EARPIECE
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> VoiceCallOutputRoute.SPEAKER
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET -> VoiceCallOutputRoute.BLUETOOTH
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_HEADSET -> VoiceCallOutputRoute.WIRED_HEADSET
        else -> null
    }

    private companion object { const val TAG = "VoiceCallAudioRouter" }
}
