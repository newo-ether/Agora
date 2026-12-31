package com.newoether.agora.ui.chat

import android.os.Looper
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.view.allViews
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class VideoScreenOnTest {
    @get:Rule val compose = createComposeRule()

    @Test fun onlyPlayingVideoKeepsItsOwnViewAwake() {
        val player = mockk<ExoPlayer>(relaxed = true)
        val listeners = mutableListOf<Player.Listener>()
        every { player.applicationLooper } returns Looper.getMainLooper()
        every { player.addListener(capture(listeners)) } returns Unit
        mockkConstructor(ExoPlayer.Builder::class)
        try {
            every { anyConstructed<ExoPlayer.Builder>().build() } returns player
            var closing by mutableStateOf(false)
            var mounted by mutableStateOf(true)
            lateinit var host: View
            compose.setContent {
                host = LocalView.current
                if (mounted) VideoPlayer("file:///fixture.mp4", {}, closing = closing)
            }
            val view = compose.runOnIdle { host.rootView.allViews.filterIsInstance<PlayerView>().single() }
            fun playing(value: Boolean) {
                compose.runOnIdle {
                    every { player.isPlaying } returns value
                    listeners.toList().forEach { it.onIsPlayingChanged(value) }
                }
                compose.waitForIdle()
            }
            assertFalse(view.keepScreenOn)
            playing(true)
            assertTrue(view.keepScreenOn)
            playing(false)
            assertFalse(view.keepScreenOn)
            playing(true)
            compose.runOnIdle { closing = true }
            compose.waitForIdle()
            assertFalse(view.keepScreenOn)
            compose.runOnIdle { closing = false }
            compose.waitForIdle()
            assertTrue(view.keepScreenOn)
            compose.runOnIdle { mounted = false }
            compose.waitForIdle()
            assertFalse(view.keepScreenOn)
        } finally {
            unmockkConstructor(ExoPlayer.Builder::class)
        }
    }
}
