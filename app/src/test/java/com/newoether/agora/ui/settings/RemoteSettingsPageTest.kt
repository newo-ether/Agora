package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.*
import androidx.compose.ui.test.*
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
    fun narrowLight() = selectConversation(false)

    @Test @Config(qualifiers = "w840dp-h900dp-night")
    fun wideDark() = selectConversation(true)

    private fun selectConversation(dark: Boolean) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val connections = mockk<RemoteConnectionStore>()
        every { connections.revision } returns MutableStateFlow(0L)
        coEvery { connections.load() } returns listOf(RemoteConnection("Desk", "https://host.invalid", "", cacheId = "pair"))
        val store = RemoteToolStore(temp.root.resolve("prefs"), connections, scope)
        runBlocking { store.awaitReady() }
        val dir = mockk<RemoteToolDirectory>()
        val adapter = RemoteAdapter("claude-code", "claude", "cli", "connected", nativeScopeId = "native",
            capabilities = RemoteCapabilities(history = true))
        val device = ToolDevice("pair", "Desk", listOf(adapter), true)
        coEvery { dir.devices(any(), any()) } returns listOf(device)
        val target = RemoteTarget("pair", adapter.id, remoteKey("native"), "id", "canonical")
        coEvery { dir.sessions("pair", adapter.id, target.scope, null) } returns SessionSlice(
            listOf(ToolSessionRow(target, "Only this chat", 1, "idle")), null)
        compose.setContent {
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                RemoteSettingsContent(store, dir) {}
            }
        }
        fun click(text: String) {
            compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(text).performClick()
            compose.waitForIdle()
        }
        assertNull(store.revision())
        click(app.getString(R.string.remote_tools_enable))
        click("Desk")
        click(app.getString(remoteSourceNameRes(adapter.id)))
        click("Only this chat")
        click(app.getString(R.string.save))
        assertNull(store.revision())
        click(app.getString(R.string.remote_tools_allow))
        compose.waitUntil(5_000) { store.revision() != null }
        assertTrue(target.allowed(store.state.value.settings))
        assertFalse(target.copy(canonical = "other").allowed(store.state.value.settings))
        assertEquals(RemotePolicy.DENY, store.state.value.settings.read)
    }
}
