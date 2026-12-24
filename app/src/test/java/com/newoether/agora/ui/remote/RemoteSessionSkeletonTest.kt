package com.newoether.agora.ui.remote

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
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
        val rawDirectory = """\\?\C:\Users\Example\Documents"""
        val directory = """C:\Users\Example\Documents"""
        val adapter = RemoteAdapter("codex-desktop", "codex", "desktop", "connected")
        val device = state.value.devices.single().copy(multiAdapter = true, adapters = listOf(adapter))
        state.value = state.value.copy(
            loading = false, devices = listOf(device),
            sessions = listOf(session.copy(status = "active", cwd = rawDirectory)),
        )
        showScreen()
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Rename").assertDoesNotExist()
        compose.onNodeWithText("Info").performClick()
        compose.onNodeWithText(session.id).assertDoesNotExist()
        compose.onNodeWithText(rawDirectory).assertDoesNotExist()
        compose.onAllNodesWithText(directory).assertCountEquals(2)
        fun dialogStyle(text: String) = mutableListOf<TextLayoutResult>().also { results ->
            compose.onNode(hasText(text) and hasAnyAncestor(isDialog()))
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        }.single().layoutInput.style
        assertEquals(FontWeight.Bold, dialogStyle("Info").fontWeight)
        for (line in listOf(session.title, directory)) {
            val style = dialogStyle(line)
            assertEquals(14.sp, style.fontSize)
            assertEquals(20.sp, style.lineHeight)
        }
        compose.onNodeWithText("Close").performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
    }

    @Test fun skeletonCountFollowsTheLastRenderedRows() {
        assertEquals(6, remoteSessionSkeletonCount(0))
        assertEquals(1, remoteSessionSkeletonCount(1))
        assertEquals(5, remoteSessionSkeletonCount(5))
        assertEquals(8, remoteSessionSkeletonCount(12))
    }
}
