package com.newoether.agora.ui.remote

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import com.newoether.agora.R
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.remote.RemoteDevice
import com.newoether.agora.remote.RemoteFailure
import com.newoether.agora.remote.RemoteSession
import com.newoether.agora.remote.RemoteState
import com.newoether.agora.remote.RemoteViewModel
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "en-w400dp-h700dp-mdpi")
class RemoteSessionCatalogTest {
    @get:Rule val compose = createComposeRule()
    private val state = MutableStateFlow(RemoteState(
        restoring = false,
        deviceId = "device",
        devices = listOf(RemoteDevice("device", "Workstation", "http://localhost")),
    ))
    private val vm = mockk<RemoteViewModel>(relaxed = true)
    private val settings = mockk<SettingsRepository>(relaxed = true)
    private val progress = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun showScreen() {
        every { vm.state } returns state
        compose.setContent { MaterialTheme { RemoteScreen(vm, settings, true, {}, { _, _ -> }) } }
    }

    @Test fun deviceDeleteHasBoldTitleAndRemovesOnlyAfterConfirmation() {
        state.value = state.value.copy(deviceId = null)
        showScreen()
        fun prompt() {
            compose.onNodeWithContentDescription(text(R.string.options)).performClick()
            compose.onNodeWithText(text(R.string.delete)).performClick()
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(text(R.string.remote_delete_title)).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertEquals(FontWeight.Bold, layouts.single().layoutInput.style.fontWeight)
        }
        prompt()
        compose.onNodeWithText(text(R.string.cancel)).performClick()
        compose.onNodeWithText(text(R.string.remote_delete_title)).assertDoesNotExist()
        verify(exactly = 0) { vm.removeDevice(any()) }
        prompt()
        compose.onNodeWithText(text(R.string.delete)).performClick()
        verify(exactly = 1) { vm.removeDevice("device") }
    }

    @Test fun emptyLoadingSettlesToMemoryStyleEmptyStateAndKeepsCategoryOnFailure() {
        state.value = state.value.copy(loading = true)
        showScreen()
        compose.onNodeWithText(text(R.string.remote_sessions)).assertIsDisplayed()
        compose.onAllNodesWithTag("remote-session-skeleton", useUnmergedTree = true).onFirst().assertExists()
        compose.onNodeWithText(text(R.string.loading_label)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.remote_empty)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.remote_empty_hint)).assertDoesNotExist()
        compose.onAllNodes(progress, useUnmergedTree = true).assertCountEquals(0)

        compose.runOnIdle { state.value = state.value.copy(loading = false) }
        compose.onNodeWithText(text(R.string.remote_sessions)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.remote_empty)).assertIsDisplayed().assertHasNoClickAction()
        compose.onNodeWithText(text(R.string.remote_empty_hint)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.loading_label)).assertDoesNotExist()
        compose.onAllNodes(progress, useUnmergedTree = true).assertCountEquals(0)

        compose.runOnIdle { state.value = state.value.copy(failure = RemoteFailure.SERVICE) }
        compose.onNodeWithText(text(R.string.remote_sessions)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.remote_empty)).assertIsDisplayed()
        verify(exactly = 0) { vm.newSession() }
        verify(exactly = 0) { vm.selectSession(any()) }
        verify(exactly = 0) { vm.renameSession(any(), any()) }
        verify(exactly = 0) { vm.archiveSession(any()) }
    }

    @Test fun catalogHidesCreationUntilTheSourceAndItsModelCatalogAreReady() {
        val source = com.newoether.agora.remote.RemoteAdapter("claude-desktop", "claude", "desktop", "connected",
            nativeScopeId = "desktop-scope", capabilities = com.newoether.agora.remote.RemoteCapabilities(
                history = true, live = true, idleSend = true, activeSend = "native-steer", stop = true))
        state.value = state.value.copy(
            devices = state.value.devices.map { it.copy(multiAdapter = true, adapters = listOf(source)) },
            adapterSelections = mapOf("device" to source.id))
        showScreen()
        compose.onNodeWithContentDescription(text(R.string.new_chat)).assertDoesNotExist()
        val session = RemoteSession("native", "Existing Desktop Conversation", "/native", 1)
        compose.runOnIdle { state.value = state.value.copy(sessions = listOf(session)) }
        compose.onNodeWithContentDescription(text(R.string.new_chat)).assertDoesNotExist()
        compose.onNodeWithText(session.title).performClick()
        verify(exactly = 1) { vm.selectSession(session) }
        verify(exactly = 0) { vm.newSession() }
        compose.runOnIdle {
            val supported = source.copy(id = "codex-desktop", family = "codex", origin = "desktop",
                capabilities = source.capabilities.copy(create = true, models = true, settings = listOf("model")))
            state.value = state.value.copy(
                devices = state.value.devices.map { it.copy(adapters = listOf(supported),
                    status = com.newoether.agora.remote.RemoteDeviceStatus.CONNECTED) },
                adapterSelections = mapOf("device" to supported.id))
        }
        compose.onNodeWithContentDescription(text(R.string.new_chat)).assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(
            models = listOf(com.newoether.agora.remote.RemoteModel("available", "Available")), cachedModelsOnly = true) }
        compose.onNodeWithContentDescription(text(R.string.new_chat)).assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(cachedModelsOnly = false) }
        compose.onNodeWithContentDescription(text(R.string.new_chat)).assertIsDisplayed().assertIsEnabled().performClick()
        verify(exactly = 1) { vm.newSession() }
    }

    @Test fun cliSourcesHideCreationEvenWhenAnOlderServiceAdvertisesIt() {
        val sources = listOf(
            com.newoether.agora.remote.RemoteAdapter("codex-cli", "codex", "cli", "connected"),
            com.newoether.agora.remote.RemoteAdapter("claude-code", "claude", "cli", "connected"),
        ).map { it.copy(capabilities = com.newoether.agora.remote.RemoteCapabilities(create = true, history = true)) }
        state.value = state.value.copy(
            devices = state.value.devices.map { it.copy(multiAdapter = true, adapters = sources) },
            adapterSelections = mapOf("device" to sources.first().id))
        showScreen()
        for (source in sources) {
            compose.runOnIdle { state.value = state.value.copy(adapterSelections = mapOf("device" to source.id), sessions = emptyList()) }
            compose.onNodeWithContentDescription(text(R.string.new_chat)).assertDoesNotExist()
            val session = RemoteSession("native-${source.id}", "Existing ${source.id}", "/native", 1)
            compose.runOnIdle { state.value = state.value.copy(sessions = listOf(session)) }
            compose.onNodeWithContentDescription(text(R.string.new_chat)).assertDoesNotExist()
            compose.onNodeWithText(session.title).performClick()
            verify(exactly = 1) { vm.selectSession(session) }
        }
        verify(exactly = 0) { vm.newSession() }
    }

    @Test fun navigationBackRestoresCatalogViewportWhileCachedRowsRefresh() {
        val rows = (0 until 40).map { RemoteSession("session-$it", "Session $it", "/fixture", it.toLong()) }
        state.value = state.value.copy(sessions = rows)
        showScreen()
        compose.onNodeWithText("Session 20").performScrollTo().assertIsDisplayed()
        val top = compose.onNodeWithText("Session 20").getUnclippedBoundsInRoot().top
        val catalog = state.value
        compose.runOnIdle { state.value = state.value.copy(deviceId = null) }
        compose.onNodeWithText("Session 20").assertDoesNotExist()
        compose.runOnIdle { state.value = catalog.copy(loading = true) }
        compose.onNodeWithText("Session 20").assertIsDisplayed()
        assertEquals(top, compose.onNodeWithText("Session 20").getUnclippedBoundsInRoot().top)
        compose.onNodeWithText(text(R.string.loading_label)).assertDoesNotExist()
    }

    @Test fun populatedRefreshKeepsRowsWithOnlyBottomLinearProgress() {
        val session = RemoteSession("session", "Native Task", "/native", 1)
        state.value = state.value.copy(sessions = listOf(session), loading = true)
        showScreen()
        compose.onNodeWithText(text(R.string.remote_sessions)).assertIsDisplayed()
        compose.onNodeWithText(session.title).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.loading_label)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.remote_empty)).assertDoesNotExist()
        compose.onAllNodes(progress, useUnmergedTree = true).assertCountEquals(1)
        val bar = compose.onNode(progress, useUnmergedTree = true).fetchSemanticsNode()
        assertTrue("Populated refresh keeps a horizontal progress bar", bar.size.width > bar.size.height * 10)

        compose.runOnIdle { state.value = state.value.copy(loading = false) }
        compose.onAllNodes(progress, useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithText(session.title).assertIsDisplayed().performClick()
        verify(exactly = 1) { vm.selectSession(session) }
    }
}
