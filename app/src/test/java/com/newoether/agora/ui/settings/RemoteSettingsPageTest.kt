package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.*
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.R
import com.newoether.agora.remote.*
import com.newoether.agora.remote.tools.*
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RemoteSettingsPageTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun close() = scope.cancel()

    @Test @Config(qualifiers = "w360dp-h820dp-notnight")
    fun narrowLight() = checkGlobalPolicy(false)

    @Test @Config(qualifiers = "w840dp-h900dp-night")
    fun wideDark() = checkGlobalPolicy(true)

    @Test fun scopeKeepsRowsDuringPairingChangesAndReusesThemAcrossToggles() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val connections = mockk<RemoteConnectionStore>()
        val edits = MutableStateFlow(0L)
        val reading = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        every { connections.revision } returns edits
        coEvery { connections.load() } coAnswers {
            if (edits.value > 0) {
                reading.complete(Unit)
                release.await()
            }
            val name = if (edits.value == 0L) "Desk" else "Renamed"
            listOf(RemoteConnection(name, "https://desk.invalid/", "", cacheId = "desk"))
        }
        val store = RemoteToolStore(temp.root.resolve("scope"), connections, scope)
        runBlocking {
            store.awaitReady()
            store.save(store.state.value, RemoteToolSettings(enabled = true, deviceKeys = setOf("desk")))
        }
        compose.setContent { MaterialTheme { RemoteSettingsContent(store) {} } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Desk").fetchSemanticsNodes().isNotEmpty() }
        edits.value++
        compose.waitUntil(5_000) { reading.isCompleted }
        compose.onNode(SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate,
        )).assertDoesNotExist()
        compose.onNodeWithText("Desk").assertIsDisplayed()
        release.complete(Unit)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Renamed").fetchSemanticsNodes().isNotEmpty() }
        for (enabled in listOf(false, true)) {
            compose.onNodeWithText(app.getString(R.string.remote_tools_enable)).performClick()
            compose.waitUntil(5_000) { store.state.value.settings.enabled == enabled }
        }
        compose.onNodeWithText("Renamed").assertIsDisplayed()
        coVerify(exactly = 2) { connections.load() }
    }

    private fun checkGlobalPolicy(dark: Boolean) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val connections = mockk<RemoteConnectionStore>()
        every { connections.revision } returns MutableStateFlow(0L)
        coEvery { connections.load() } returns listOf(
            RemoteConnection("Desk", "https://desk.invalid/", "", cacheId = "desk"),
            RemoteConnection("Laptop", "https://laptop.invalid/", "", cacheId = "laptop"),
        )
        val store = RemoteToolStore(temp.root.resolve("prefs"), connections, scope)
        runBlocking { store.awaitReady() }
        compose.setContent {
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                RemoteSettingsContent(store) {}
            }
        }
        fun label(id: Int) = app.getString(id)
        fun click(id: Int) {
            compose.onNodeWithText(label(id)).performClick()
            compose.waitForIdle()
        }
        assertNull(store.revision())
        compose.onNodeWithText(label(R.string.remote_tools_permissions)).assertDoesNotExist()
        click(R.string.remote_tools_enable)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(label(R.string.remote_add_device)).fetchSemanticsNodes().isNotEmpty()
        }
        assertNull(store.revision())
        compose.onNodeWithText(label(R.string.remote_tools_permissions)).assertIsDisplayed()
        compose.onNodeWithContentDescription(label(R.string.remote_refresh)).assertDoesNotExist()
        compose.onNodeWithText(label(R.string.remote_tools_access)).assertIsDisplayed()
        compose.onAllNodesWithText(label(R.string.remote_tools_ask)).assertCountEquals(2)
        compose.onNodeWithText(label(R.string.remote_tools_allow)).assertIsDisplayed()
        assertEquals(RemotePolicy.ALLOW, store.state.value.settings.read)
        compose.onNodeWithText(label(R.string.remote_tools_send)).performScrollTo().performClick()
        compose.onNode(hasText(label(R.string.remote_tools_allow)) and hasAnyAncestor(isPopup())).performClick()
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(label(R.string.remote_tools_grant), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(FontWeight.Bold, layouts.single().layoutInput.style.fontWeight)
        click(R.string.cancel)
        assertEquals(RemotePolicy.ASK, store.state.value.settings.send)
        compose.onNodeWithText(label(R.string.remote_add_device)).performScrollTo().performClick()
        compose.onNodeWithText("Desk").performClick()
        click(R.string.provider_cancel)
        assertNull(store.revision())
        click(R.string.remote_add_device)
        compose.onNodeWithText("Desk").performClick()
        compose.onNodeWithText("Laptop").performClick()
        click(R.string.provider_add)
        compose.waitUntil(5_000) { store.state.value.settings.deviceKeys.size == 2 }
        assertNotNull(store.revision())
        compose.onNodeWithText(label(R.string.remote_add_device)).assertDoesNotExist()
        for ((index, name) in listOf("Desk", "Laptop").withIndex()) {
            compose.onNodeWithText(name).performScrollTo().performClick()
            click(R.string.remove)
            compose.waitUntil(5_000) { store.state.value.settings.deviceKeys.size == 1 - index }
            compose.onNodeWithText(name).assertDoesNotExist()
        }
        assertNull(store.revision())
        compose.onNodeWithText(label(R.string.remote_tools_enable)).performScrollTo().performClick()
        compose.waitUntil(5_000) { !store.state.value.settings.enabled }
        compose.onNodeWithText(label(R.string.remote_tools_permissions)).assertDoesNotExist()
        coVerify(exactly = 0) { connections.remove(any()) }
    }
}
