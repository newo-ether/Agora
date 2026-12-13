package com.newoether.agora.ui.remote

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import com.newoether.agora.remote.RemoteAdapter
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.remote.RemoteDevice
import com.newoether.agora.remote.RemoteSession
import com.newoether.agora.remote.RemoteState
import com.newoether.agora.remote.RemoteViewModel
import com.newoether.agora.ui.motion.AgoraMotionPolicy
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "en-w411dp-h1400dp")
class RemoteSessionSkeletonTest {
    @get:Rule val compose = createComposeRule()
    private val session = RemoteSession("session", "Native Task", "/native", 1)
    private val state = MutableStateFlow(RemoteState(
        restoring = false,
        deviceId = "device",
        devices = listOf(RemoteDevice("device", "Workstation", "http://localhost")),
        loading = true,
    ))
    private val vm = mockk<RemoteViewModel>(relaxed = true)
    private val settings = mockk<SettingsRepository>(relaxed = true)

    private fun showScreen() {
        every { vm.state } returns state
        compose.setContent {
            // reduceMotion keeps the shimmer static so the composition still reaches idle.
            CompositionLocalProvider(LocalAgoraMotionPolicy provides AgoraMotionPolicy(reduceMotion = true)) {
                MaterialTheme {
                    RemoteScreen(vm, settings, true, {}, { _, _ -> })
                }
            }
        }
    }

    @Test fun coldLoadShowsSkeletonRowsMatchingTheRealRowHeight() {
        showScreen()
        compose.waitForIdle()
        compose.onAllNodesWithTag("remote-session-skeleton", useUnmergedTree = true).assertCountEquals(6)
        val skeletonHeight = compose.onAllNodesWithTag("remote-session-skeleton", useUnmergedTree = true)
            .onFirst().fetchSemanticsNode().boundsInRoot.height
        compose.runOnIdle { state.value = state.value.copy(loading = false, sessions = listOf(session)) }
        compose.waitForIdle()
        compose.onAllNodesWithTag("remote-session-skeleton", useUnmergedTree = true).assertCountEquals(0)
        val rowHeight = compose.onAllNodesWithTag("remote-session-row", useUnmergedTree = true)
            .onFirst().fetchSemanticsNode().boundsInRoot.height
        // The swap must not move the layout: skeleton row and real row share one height.
        assertEquals(skeletonHeight, rowHeight)
    }

    @Test fun readOnlyActiveSessionStillHasSelectableDetails() {
        val adapter = RemoteAdapter("codex-desktop", "codex", "desktop", "connected")
        val device = state.value.devices.single().copy(multiAdapter = true, adapters = listOf(adapter))
        state.value = state.value.copy(
            loading = false, devices = listOf(device),
            sessions = listOf(session.copy(status = "active")),
        )
        showScreen()
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Rename").assertDoesNotExist()
        compose.onNodeWithText("Info").performClick()
        compose.onNodeWithText(session.id).assertExists()
        compose.onAllNodesWithText(session.cwd).assertCountEquals(2)
    }

    @Test fun skeletonCountFollowsTheLastRenderedRows() {
        assertEquals(6, remoteSessionSkeletonCount(0))
        assertEquals(1, remoteSessionSkeletonCount(1))
        assertEquals(5, remoteSessionSkeletonCount(5))
        assertEquals(8, remoteSessionSkeletonCount(12))
    }
}