package com.newoether.agora.viewmodel

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.annotation.RequiresApi
import com.newoether.agora.speech.VoiceAudioDeviceState
import com.newoether.agora.speech.VoiceCallAudioRouter
import com.newoether.agora.speech.VoiceCallInputRoute
import com.newoether.agora.speech.VoiceCallOutputRoute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Owns the call's device switcher independently of the selected speech recognizer. */
internal class VoiceAudioDeviceCoordinator(
    context: Context,
    uiState: StateFlow<VoiceChatUiState>,
    scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private var router: VoiceCallAudioRouter? = null
    private var manager: AudioManager? = null
    private var stopWatchingRoute: (() -> Unit)? = null
    private val _devices = MutableStateFlow(VoiceAudioDeviceState())
    val devices: StateFlow<VoiceAudioDeviceState> = _devices.asStateFlow()

    val isActive: StateFlow<Boolean> = uiState
        .map { it.isSessionOpen }
        .stateIn(scope, SharingStarted.Eagerly, false)

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) = update { refresh() }
        override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) = update { refresh() }
    }

    /** Collect pending selections even while the previous engine is releasing its recorder. */
    fun begin(inputPreference: String): VoiceCallAudioRouter {
        if (router != null) end()
        val am = appContext.getSystemService(AudioManager::class.java)
        manager = am
        val current = VoiceCallAudioRouter(am, inputPreference)
        router = current
        update { refresh() }
        runCatching { am?.registerAudioDeviceCallback(callback, null) }
        return current
    }

    fun activate(current: VoiceCallAudioRouter) {
        if (router !== current) return
        val am = manager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && stopWatchingRoute == null) {
            stopWatchingRoute = runCatching { watchRoute(am, current) }.getOrNull()
        }
        update { open() }
    }

    // A request can succeed before Android finishes switching. Also follow system-side
    // changes that do not add or remove a physical device, without fighting the OS.
    @RequiresApi(Build.VERSION_CODES.S)
    private fun watchRoute(am: AudioManager, call: VoiceCallAudioRouter): () -> Unit {
        val listener = AudioManager.OnCommunicationDeviceChangedListener {
            if (router === call) update { syncCommunicationDevice() }
        }
        am.addOnCommunicationDeviceChangedListener(appContext.mainExecutor, listener)
        return { am.removeOnCommunicationDeviceChangedListener(listener) }
    }

    fun end() {
        val previous = router
        router = null
        runCatching { stopWatchingRoute?.invoke() }
        stopWatchingRoute = null
        runCatching { manager?.unregisterAudioDeviceCallback(callback) }
        manager = null
        previous?.close()
        _devices.value = VoiceAudioDeviceState()
    }

    fun setOutputRoute(route: VoiceCallOutputRoute) = update { setOutputRoute(route) }

    fun setInputRoute(route: VoiceCallInputRoute) = update { setInputRoute(route) }

    private inline fun update(action: VoiceCallAudioRouter.() -> Unit) {
        val current = router ?: return
        current.action()
        _devices.value = current.state
    }
}
