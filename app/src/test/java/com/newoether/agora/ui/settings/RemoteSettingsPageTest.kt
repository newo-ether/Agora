package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.*
import androidx.compose.ui.semantics.SemanticsActions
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

    private fun checkGlobalPolicy(dark: Boolean) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val connections = mockk<RemoteConnectionStore>()
        every { connections.revision } returns MutableStateFlow(0L)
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
        compose.waitUntil(5_000) { store.revision() != null }
        compose.onNodeWithText(label(R.string.remote_tools_permissions)).assertIsDisplayed()
        compose.onNodeWithContentDescription(label(R.string.remote_refresh)).assertDoesNotExist()
        compose.onNodeWithText(label(R.string.remote_add_device)).assertDoesNotExist()
        compose.onAllNodesWithText(label(R.string.remote_tools_ask)).assertCountEquals(2)
        compose.onNodeWithText(label(R.string.remote_tools_allow)).assertIsDisplayed()
        assertEquals(RemotePolicy.ALLOW, store.state.value.settings.read)
        click(R.string.remote_tools_send)
        compose.onNode(hasText(label(R.string.remote_tools_allow)) and hasAnyAncestor(isPopup())).performClick()
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(label(R.string.remote_tools_grant), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(FontWeight.Bold, layouts.single().layoutInput.style.fontWeight)
        click(R.string.cancel)
        assertEquals(RemotePolicy.ASK, store.state.value.settings.send)
        click(R.string.remote_tools_enable)
        compose.waitUntil(5_000) { store.revision() == null }
        compose.onNodeWithText(label(R.string.remote_tools_permissions)).assertDoesNotExist()
        coVerify(exactly = 0) { connections.load() }
    }
}
