package com.newoether.agora.speech

import android.app.Application
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecord
import com.newoether.agora.data.SpeechInputDevices
import com.newoether.agora.viewmodel.VoiceAudioDeviceCoordinator
import com.newoether.agora.viewmodel.VoiceChatUiState
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Suppress("DEPRECATION")
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VoiceCallAudioRoutingTest {
    private fun device(port: Int, kind: Int, address: String = ""): AudioDeviceInfo {
        val device = mockk<AudioDeviceInfo>()
        every { device.id } returns port
        every { device.type } returns kind
        every { device.address } returns address
        return device
    }

    private val phone = device(1, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
    private val speaker = device(2, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
    private val mic = device(3, AudioDeviceInfo.TYPE_BUILTIN_MIC)
    private var outputs = listOf(phone, speaker)
    private var inputs = listOf(mic)
    private var modeNow = AudioManager.MODE_NORMAL
    private var denied: AudioDeviceInfo? = null
    private var current: AudioDeviceInfo? = phone
    private val manager = mockk<AudioManager>(relaxUnitFun = true) {
        every { mode } answers { modeNow }
        every { mode = any() } answers { modeNow = firstArg() }
        every { getDevices(AudioManager.GET_DEVICES_INPUTS) } answers { inputs.toTypedArray() }
        every { getDevices(AudioManager.GET_DEVICES_OUTPUTS) } answers { outputs.toTypedArray() }
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            every { availableCommunicationDevices } answers { outputs }
            every { communicationDevice } answers { current }
            every { setCommunicationDevice(any()) } answers {
                val target = firstArg<AudioDeviceInfo>()
                (denied !== target).also { accepted -> if (accepted) current = target }
            }
        }
    }

    private fun route(preference: String = SpeechInputDevices.AUTO) =
        VoiceCallAudioRouter(manager, preference).apply { open() }

    @Test
    fun systemRecognizerCanSwitchAndRestoreAudioWithoutADuplexEngine() = runTest {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        every { context.mainExecutor } returns java.util.concurrent.Executor { it.run() }
        val listener = slot<AudioManager.OnCommunicationDeviceChangedListener>()
        every { manager.addOnCommunicationDeviceChangedListener(any(), capture(listener)) } returns Unit
        every { context.getSystemService(AudioManager::class.java) } returns manager
        val control = VoiceAudioDeviceCoordinator(context, MutableStateFlow(VoiceChatUiState()), backgroundScope)
        val call = control.begin(SpeechInputDevices.AUTO)
        control.setOutputRoute(VoiceCallOutputRoute.EARPIECE)
        control.activate(call)
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, modeNow)
        assertEquals(VoiceCallOutputRoute.EARPIECE, control.devices.value.outputRoute)
        verify { manager.setCommunicationDevice(phone) }
        control.setOutputRoute(VoiceCallOutputRoute.SPEAKER)
        assertEquals(speaker, current)
        assertEquals(VoiceCallOutputRoute.SPEAKER, control.devices.value.outputRoute)
        current = phone
        listener.captured.onCommunicationDeviceChanged(phone)
        assertEquals(VoiceCallOutputRoute.EARPIECE, control.devices.value.outputRoute)
        control.end()
        current = speaker
        listener.captured.onCommunicationDeviceChanged(speaker)
        control.end()
        control.setOutputRoute(VoiceCallOutputRoute.EARPIECE)
        assertEquals(VoiceAudioDeviceState(), control.devices.value)
        assertEquals(AudioManager.MODE_NORMAL, modeNow)
        assertFalse(call.attach(mockk()))
        verify(exactly = 1) { manager.clearCommunicationDevice() }
        verify(exactly = 1) { manager.unregisterAudioDeviceCallback(any()) }
        verify(exactly = 1) { manager.removeOnCommunicationDeviceChangedListener(listener.captured) }
        verify(exactly = 0) { manager.requestAudioFocus(any<android.media.AudioFocusRequest>()) }
    }

    @Test
    fun scoAndLeMicrophoneSelectionsRoutePairedOutputAndClearOnDisconnect() {
        for (kind in listOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)) {
            val wireless = device(10, kind, "headset")
            val wirelessInput = device(11, kind, "headset")
            outputs = listOf(phone, wireless, speaker)
            inputs = listOf(mic, device(12, kind, "other"), wirelessInput)
            val audio = mockk<AudioRecord> { every { setPreferredDevice(any()) } returns true }
            val call = route(SpeechInputDevices.BUILTIN)
            assertEquals(speaker, current)
            assertTrue(call.state.bluetoothConnected)
            call.setInputRoute(VoiceCallInputRoute.HEADSET_MIC)
            assertEquals(wireless, current)
            assertEquals(VoiceCallOutputRoute.BLUETOOTH, call.state.outputRoute)
            assertTrue(call.attach(audio))
            verify { audio.setPreferredDevice(wirelessInput) }
            call.setInputRoute(VoiceCallInputRoute.PHONE_MIC)
            assertEquals(phone, current)
            verify { audio.setPreferredDevice(mic) }
            call.setOutputRoute(VoiceCallOutputRoute.BLUETOOTH)
            assertEquals(wireless, current)
            outputs = listOf(speaker, phone)
            inputs = listOf(mic)
            call.refresh()
            assertEquals(speaker, current)
            assertFalse(call.state.headsetConnected)
            assertFalse(call.state.bluetoothConnected)
            assertEquals(VoiceCallInputRoute.PHONE_MIC, call.state.inputRoute)
            verify(exactly = 2) { audio.setPreferredDevice(mic) }
            call.detach(audio)
            call.setOutputRoute(VoiceCallOutputRoute.EARPIECE)
            verify(exactly = 2) { audio.setPreferredDevice(mic) }
            call.close()
        }
    }

    @Test
    fun rejectedTargetsAndAbsentEarpiecesDoNotReportSuccess() {
        val call = route()
        denied = phone
        call.setOutputRoute(VoiceCallOutputRoute.EARPIECE)
        assertEquals(VoiceCallOutputRoute.SPEAKER, call.state.outputRoute)
        outputs = listOf(speaker)
        call.refresh()
        assertFalse(call.state.earpieceAvailable)
        call.setOutputRoute(VoiceCallOutputRoute.BLUETOOTH)
        assertEquals(VoiceCallOutputRoute.SPEAKER, call.state.outputRoute)
        call.close()
    }

    @Test
    fun initialFailureLeavesOtherAppsRouteAndModeAlone() {
        modeNow = AudioManager.MODE_IN_COMMUNICATION
        denied = speaker
        val call = route()
        assertEquals(VoiceCallOutputRoute.EARPIECE, call.state.outputRoute)
        call.close()
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, modeNow)
        verify(exactly = 0) { manager.clearCommunicationDevice() }
        verify(exactly = 0) { manager.mode = any() }
    }

    @Test
    fun wiredDeviceIsAvailableAgainAfterASpeakerSwitch() {
        val wired = device(4, AudioDeviceInfo.TYPE_USB_HEADSET)
        outputs = listOf(speaker, wired)
        inputs = listOf(mic, device(5, AudioDeviceInfo.TYPE_USB_HEADSET))
        val call = route()
        assertTrue(call.state.headsetConnected)
        assertEquals(VoiceCallOutputRoute.WIRED_HEADSET, call.state.outputRoute)
        call.setOutputRoute(VoiceCallOutputRoute.SPEAKER)
        assertEquals(VoiceCallInputRoute.PHONE_MIC, call.state.inputRoute)
        call.setInputRoute(VoiceCallInputRoute.HEADSET_MIC)
        assertEquals(wired, current)
        call.close()
    }

    @Test
    @Config(sdk = [29])
    fun legacyCallDoesNotClaimAnExistingScoLink() {
        every { manager.isSpeakerphoneOn } returns false
        every { manager.isBluetoothScoOn } returns true
        outputs = outputs + device(6, AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        val call = route()
        assertEquals(VoiceCallOutputRoute.BLUETOOTH, call.state.outputRoute)
        call.close()
        verify(exactly = 0) { manager.startBluetoothSco() }
        verify(exactly = 0) { manager.stopBluetoothSco() }
        verify(exactly = 0) { manager.isBluetoothScoOn = any() }
    }

    @Test
    fun wiredHeadphonesWithNoMicKeepThePhoneMicAndReleaseOnDisconnect() {
        val headphones = device(12, AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
        outputs = outputs + headphones
        val call = route()
        assertEquals(headphones, current)
        assertFalse(call.state.headsetConnected)
        assertEquals(VoiceCallInputRoute.PHONE_MIC, call.state.inputRoute)
        outputs = listOf(speaker)
        call.refresh()
        assertFalse(call.state.wiredConnected)
        assertEquals(speaker, current)
        call.close()
    }

    @Test
    @Config(sdk = [29])
    fun legacySpeakerAndScoAreReleasedExactlyOnce() {
        var speakerOn = false
        var scoOn = false
        every { manager.isSpeakerphoneOn } answers { speakerOn }
        every { manager.isSpeakerphoneOn = any() } answers { speakerOn = firstArg() }
        every { manager.isBluetoothScoOn } answers { scoOn }
        every { manager.isBluetoothScoOn = any() } answers { scoOn = firstArg() }
        every { manager.isBluetoothScoAvailableOffCall } returns true
        val call = route()
        assertTrue(speakerOn)
        call.setOutputRoute(VoiceCallOutputRoute.EARPIECE)
        assertFalse(speakerOn)
        outputs = outputs + device(6, AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        call.refresh()
        call.setInputRoute(VoiceCallInputRoute.HEADSET_MIC)
        assertTrue(scoOn)
        call.close()
        call.close()
        assertFalse(speakerOn)
        assertFalse(scoOn)
        verify(exactly = 1) { manager.startBluetoothSco() }
        verify(exactly = 1) { manager.stopBluetoothSco() }
        assertEquals(AudioManager.MODE_NORMAL, modeNow)
    }
}
