package com.newoether.agora.ui.remote

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.newoether.agora.remote.RemoteAdapter
import com.newoether.agora.remote.RemoteCapabilities
import com.newoether.agora.remote.RemoteDevice
import com.newoether.agora.remote.RemoteDeviceStatus
import com.newoether.agora.remote.RemoteRuntime
import com.newoether.agora.remote.RemoteSession
import com.newoether.agora.remote.RemoteSessionAccess
import com.newoether.agora.remote.RemoteState
import com.newoether.agora.ui.chat.message.ContextCompactPill
import com.newoether.agora.ui.chat.message.ContextCompactPillPresentation
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "en-w400dp-h700dp-mdpi")
class RemoteSourcePresentationTest {
    @get:Rule val compose = createComposeRule()
    private val desktop = RemoteAdapter("codex-desktop", "codex", "desktop", "connected")
    private val claude = RemoteAdapter("claude-code", "claude", "cli", "disconnected")

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun desktopCompactUsesTheMainChatThreeDotsAndOpensTheSameMenu() {
        lateinit var host: View
        var state by mutableStateOf(ContextCompactPillPresentation.IN_PROGRESS)
        var main by mutableStateOf(true)
        var opens = 0
        compose.setContent {
            host = LocalView.current
            MaterialTheme {
                key(main, state) {
                    ContextCompactPill(state, showDetails = true, actionsEnabled = main, onClick = { opens++ })
                }
            }
        }
        val more = compose.onNodeWithContentDescription("More")
        // Draw both variants at the exact same origin. Changing the screen
        // position can change antialiasing by one color level at a glyph edge.
        fun capture(isMain: Boolean, presentation: ContextCompactPillPresentation): IntArray {
            compose.runOnIdle { main = isMain; state = presentation }
            val center = more.fetchSemanticsNode().boundsInRoot.center
            return compose.runOnIdle {
                val frame = Bitmap.createBitmap(host.width, host.height, Bitmap.Config.ARGB_8888)
                host.draw(Canvas(frame))
                IntArray(18 * 18).also {
                    frame.getPixels(it, 0, 18, center.x.toInt() - 9, center.y.toInt() - 9, 18, 18)
                    frame.recycle()
                }
            }
        }
        for (presentation in ContextCompactPillPresentation.entries) {
            val expected = capture(true, presentation)
            assertTrue("Missing reference glyph", expected.toSet().size > 1)
            assertArrayEquals(presentation.name, expected, capture(false, presentation))
        }
        more.performClick()
        compose.onNodeWithText("Delete").assertIsNotEnabled()
        assertEquals(0, opens)
        compose.runOnIdle { main = true }
        more.performClick()
        compose.onNodeWithText("Delete").assertIsEnabled()
    }

    @Test fun interruptedRemoteCompactCrossfadesInOnePillAndLeavesLocalStoppedAlone() {
        var presentation by mutableStateOf(ContextCompactPillPresentation.IN_PROGRESS)
        var main by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.testTag("compact-bounds")) {
                    ContextCompactPill(presentation, showDetails = main, actionsEnabled = main)
                }
            }
        }
        val bounds = compose.onNodeWithTag("compact-bounds")
        val old = compose.onNodeWithText("Compacting context…", useUnmergedTree = true)
        val failed = compose.onNodeWithText("Compact failed", useUnmergedTree = true)
        old.assertExists()
        val before = bounds.getUnclippedBoundsInRoot().let { it.right - it.left }
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { presentation = ContextCompactPillPresentation.STOPPED }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(112)
        old.assertExists()
        failed.assertExists()
        val mid = bounds.getUnclippedBoundsInRoot().let { it.right - it.left }
        compose.mainClock.advanceTimeBy(320)
        old.assertDoesNotExist()
        failed.assertHasNoClickAction()
        val after = bounds.getUnclippedBoundsInRoot().let { it.right - it.left }
        assertTrue(before > mid && mid > after)
        compose.mainClock.autoAdvance = true
        compose.runOnIdle { presentation = ContextCompactPillPresentation.ERROR }
        failed.assertExists()
        compose.onNodeWithText("Compact error").assertDoesNotExist()
        compose.runOnIdle { main = true; presentation = ContextCompactPillPresentation.STOPPED }
        compose.onNodeWithText("Compact stopped").assertExists()
        failed.assertDoesNotExist()
    }

    @Test fun readOnlyCompactKeepsLeadingIconAndCompactEndInsetWithoutMenuOrClick() {
        var main by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.testTag("compact-bounds")) {
                    ContextCompactPill(ContextCompactPillPresentation.IN_PROGRESS, showDetails = main, actionsEnabled = main)
                }
            }
        }
        val label = compose.onNodeWithText("Compacting context…", useUnmergedTree = true)
        val pill = compose.onNodeWithTag("compact-bounds").getUnclippedBoundsInRoot()
        val text = label.assertHasNoClickAction().getUnclippedBoundsInRoot()
        assertEquals(42f, (pill.bottom - pill.top).value, 0.1f)
        assertEquals(24.dp, pill.right - text.right)
        compose.onNodeWithContentDescription("More").assertDoesNotExist()
        compose.runOnIdle { main = true }
        compose.onNodeWithContentDescription("More").assertExists()
        val mainPill = compose.onNodeWithTag("compact-bounds").getUnclippedBoundsInRoot()
        val mainText = label.getUnclippedBoundsInRoot()
        assertEquals(mainText.left - mainPill.left, text.left - pill.left)
        assertEquals(46.dp, mainPill.right - mainText.right)
    }

    @Test fun harnessHasOneProductNameAndSelectsOnlyTheVisibleOwner() {
        val old = RemoteAdapter("deepseek-harness", "deepseek", "cli", "connected")
        val full = RemoteAdapter("deepseek-desktop", "deepseek", "desktop", "connected")
        var sources by mutableStateOf(listOf(old, full, desktop))
        var selected by mutableStateOf(desktop.id)
        compose.setContent { MaterialTheme { RemoteAgentChipRow(sources, selected, { selected = it }) } }
        compose.onNodeWithContentDescription("DeepSeek Harness, Online").assertExists()
        compose.onAllNodesWithTag("remote-agent-status-dot", useUnmergedTree = true).assertCountEquals(2)
        compose.onNodeWithTag("remote-agent-chip-deepseek-desktop").performClick().assertIsSelected()
        assertEquals(full.id, selected)
        compose.runOnIdle { sources = listOf(old, full.copy(state = "disconnected")) }
        compose.onNodeWithTag("remote-agent-chip-deepseek-harness").assertExists()
        // Discovery alone must never rebind a selected conversation.
        assertEquals(full.id, selected)
        compose.onNodeWithTag("remote-agent-chip-deepseek-harness").performClick().assertIsSelected()
        compose.runOnIdle { sources = listOf(old, full) }
        compose.onNodeWithTag("remote-agent-chip-deepseek-harness").assertIsSelected()
        compose.runOnIdle { sources = listOf(full) }
        compose.onNodeWithTag("remote-agent-chip-deepseek-desktop").assertExists()
        compose.onNodeWithText("DeepSeek Harness").assertExists()
    }

    @Test fun harnessPositionDoesNotDependOnInstanceOrItsOnlineState() {
        val app = RemoteAdapter("deepseek-desktop", "deepseek", "desktop", "connected")
        val service = RemoteAdapter("deepseek-service", "deepseek", "service", "disconnected")
        val other = RemoteAdapter("opencode-desktop", "opencode", "desktop", "connected")
        var selected by mutableStateOf(app.id)
        compose.setContent {
            MaterialTheme { RemoteAgentChipRow(listOf(other, service, app), selected, { selected = it }) }
        }
        fun left(id: String) = compose.onNodeWithTag("remote-agent-chip-$id").getUnclippedBoundsInRoot().left
        val before = left(app.id)
        assertTrue(before < left(other.id))
        compose.onNodeWithTag("remote-instance-deepseek-service").performClick().assertIsSelected()
        assertEquals(before, left(service.id))
        compose.onNodeWithTag("remote-instance-deepseek-desktop").performClick().assertIsSelected()
        assertEquals(before, left(app.id))
    }

    @Test fun userAppAndServiceStaySeparateUnderOneProductEvenWhenOneDisconnects() {
        val app = RemoteAdapter("deepseek-desktop", "deepseek", "desktop", "connected")
        val service = RemoteAdapter("deepseek-service", "deepseek", "service", "connected")
        var selected by mutableStateOf(desktop.id)
        var sources by mutableStateOf(listOf(service, app, desktop))
        compose.setContent { MaterialTheme { RemoteAgentChipRow(sources, selected, { selected = it }) } }
        compose.onNodeWithTag("remote-instance-deepseek-service").assertDoesNotExist()
        compose.onNodeWithTag("remote-agent-chip-deepseek-desktop").performClick()
        compose.onNodeWithText("DeepSeek Harness").assertExists()
        compose.onNodeWithTag("remote-instance-deepseek-desktop").assertIsSelected()
        compose.onNodeWithText("DSH App").assertExists()
        compose.onNodeWithText("DSH Service").assertExists()
        compose.onNodeWithTag("remote-instance-deepseek-service").performClick().assertIsSelected()
        assertEquals(service.id, selected)
        compose.runOnIdle { sources = listOf(service.copy(state = "disconnected"), app, desktop) }
        compose.onNodeWithTag("remote-agent-chip-deepseek-service").assertIsSelected()
        compose.onNodeWithTag("remote-instance-deepseek-service").assertIsSelected()
        compose.onNodeWithTag("remote-instance-deepseek-desktop").performClick().assertIsSelected()
        assertEquals(app.id, selected)
        compose.runOnIdle { sources = listOf(app, desktop) }
        compose.onNodeWithTag("remote-instance-deepseek-desktop").assertDoesNotExist()
        compose.runOnIdle { sources = listOf(app, app.copy(id = "deepseek-harness")) }
        compose.onNodeWithText("DSH App").assertDoesNotExist()
        compose.runOnIdle { sources = listOf(service); selected = service.id }
        compose.onNodeWithTag("remote-agent-chip-deepseek-service").assertIsSelected()
        compose.onNodeWithText("DeepSeek Harness").assertIsDisplayed()
        compose.onNodeWithTag("remote-instance-deepseek-service").assertDoesNotExist()
        compose.onNodeWithText("DSH Service").assertDoesNotExist()
        compose.onNodeWithText("DSH App").assertDoesNotExist()
        compose.runOnIdle { sources = listOf(app, service) }
        compose.onNodeWithTag("remote-instance-deepseek-service").assertIsSelected()
        compose.onNodeWithText("DSH App").assertIsDisplayed()
    }

    @Test fun openCodeHasOneCliTabAndKeepsDesktopIndependent() {
        val ordinary = RemoteAdapter("opencode", "opencode", "cli", "disconnected")
        val elevated = RemoteAdapter("opencode-admin", "opencode", "cli", "connected")
        val desktop = RemoteAdapter("opencode-desktop", "opencode", "desktop", "connected")
        var selected by mutableStateOf(desktop.id)
        var sources by mutableStateOf(listOf(ordinary, elevated, desktop))
        compose.setContent { MaterialTheme { RemoteAgentChipRow(sources, selected, { selected = it }) } }
        compose.onNodeWithText("OpenCode CLI").assertExists()
        compose.onNodeWithTag("remote-agent-chip-opencode-admin").performClick().assertIsSelected()
        assertEquals(elevated.id, selected)
        compose.onNodeWithText("OpenCode Desktop").assertExists()
        compose.runOnIdle { sources = listOf(ordinary.copy(state = "connected"), elevated, desktop) }
        compose.onNodeWithText("OpenCode CLI").assertExists()
        compose.onNodeWithTag("remote-agent-chip-opencode-admin").assertIsSelected()
        compose.onNodeWithTag("remote-agent-chip-opencode").assertDoesNotExist()
        compose.onNodeWithTag("remote-instance-opencode-admin").assertDoesNotExist()
    }

    @Test fun fourInstalledChipsExposeIndependentStatusesAndHideOnlyRemovedSources() {
        val cli = desktop.copy(id = "codex-cli", origin = "cli", state = "connecting")
        val claudeDesktop = claude.copy(id = "claude-desktop", origin = "desktop", state = "unavailable")
        val installed = listOf(desktop, cli, claude, claudeDesktop)
        var sources by mutableStateOf(installed)
        var selected by mutableStateOf(desktop.id)
        compose.setContent { MaterialTheme { RemoteAgentChipRow(sources, selected, { selected = it }) } }
        for ((name, status) in listOf("Codex Desktop" to "Online", "Codex CLI" to "Connecting",
            "Claude Code" to "Offline", "Claude Desktop" to "Offline")) {
            compose.onNodeWithContentDescription("$name, $status").assertExists()
        }
        compose.onAllNodesWithTag("remote-agent-status-dot", useUnmergedTree = true).assertCountEquals(4)
        compose.runOnIdle { sources = installed.map { it.copy(state = "disconnected") } }
        for (name in listOf("Codex Desktop", "Codex CLI", "Claude Code", "Claude Desktop")) {
            compose.onNodeWithContentDescription("$name, Offline").assertExists()
        }
        compose.runOnIdle { sources = sources.filterNot { it.id == claudeDesktop.id } }
        compose.onNodeWithTag("remote-agent-chip-claude-desktop").assertDoesNotExist()
        for (source in installed.filterNot { it.id == claudeDesktop.id }) {
            compose.onNodeWithTag("remote-agent-chip-${source.id}").assertExists()
        }
        assertEquals(desktop.id, selected)
        for (label in listOf("Online", "Offline", "Connecting")) {
            compose.onNodeWithText(label, useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test fun onlineSourcesLeadWithFixedOrderWithinEachGroupAndPreserveSelection() {
        val cli = desktop.copy(id = "codex-cli", origin = "cli", state = "connecting")
        val claudeDesktop = claude.copy(id = "claude-desktop", origin = "desktop", state = "connected")
        var sources by mutableStateOf(listOf(claudeDesktop, claude, cli, desktop.copy(state = "disconnected")))
        var selected by mutableStateOf(claude.id)
        var selections = 0
        compose.setContent { MaterialTheme {
            RemoteAgentChipRow(sources, selected, { selected = it; selections++ })
        } }
        fun assertOrder(vararg ids: String) {
            val positions = ids.map { id ->
                compose.onNodeWithTag("remote-agent-chip-$id").fetchSemanticsNode()
                    .positionInRoot.x
            }
            assertTrue("Online chips must lead; source priority applies within each group",
                positions.zipWithNext().all { (left, right) -> left < right })
            compose.onNodeWithTag("remote-agent-chip-$selected").assertIsSelected()
        }
        assertOrder(claudeDesktop.id, desktop.id, cli.id, claude.id)
        compose.runOnIdle {
            sources = sources.reversed().map {
                it.copy(state = if (it.id == cli.id || it.id == claude.id) "connected" else "disconnected")
            }
        }
        assertOrder(cli.id, claude.id, desktop.id, claudeDesktop.id)
        compose.runOnIdle {
            sources = sources.reversed().map { it.copy(state = "disconnected") }
            selected = cli.id
        }
        assertOrder(desktop.id, cli.id, claude.id, claudeDesktop.id)
        compose.runOnIdle { sources = sources.map { it.copy(state = "connected") } }
        assertOrder(desktop.id, cli.id, claude.id, claudeDesktop.id)
        assertEquals(0, selections)
    }

    @Test fun offlineSourceRemainsSelectableAndFreshRemovalRemovesOnlyItsChip() {
        var sources by mutableStateOf(listOf(desktop, claude))
        var selected by mutableStateOf(desktop.id)
        var selections = 0
        compose.setContent { MaterialTheme {
            RemoteAgentChipRow(sources, selected, { selected = it; selections++ })
        } }
        val target = compose.onNodeWithTag("remote-agent-chip-claude-code")
        val bounds = target.getUnclippedBoundsInRoot()
        assertEquals(40f, (bounds.bottom - bounds.top).value, 0.01f)
        target.performClick().assertIsSelected()
        assertEquals(claude.id, selected)
        assertEquals(1, selections)
        target.performClick()
        assertEquals(1, selections)
        compose.runOnIdle { sources = listOf(desktop) }
        compose.onNodeWithTag("remote-agent-chip-claude-code").assertDoesNotExist()
        compose.onNodeWithText("Codex Desktop").assertExists()
        assertEquals(claude.id, selected)
    }

    @Test fun claudeWelcomeUsesItsIdentityWithoutCodexModelOrCompleteHistoryClaims() {
        val source = claude.copy(state = "connected", nativeScopeId = "claude-scope",
            capabilities = RemoteCapabilities(history = true, historyMode = "bounded"))
        var state by mutableStateOf(RemoteState(deviceId = "device", restoring = false, hydrationEnabled = true,
            devices = listOf(RemoteDevice("device", "Computer", "address", RemoteDeviceStatus.CONNECTED,
                adapters = listOf(source), multiAdapter = true)),
            session = RemoteSession("native", "", "", 1, access = RemoteSessionAccess(
                "claude-scope", "native", "binding", source.capabilities)), runtime = RemoteRuntime("idle")))
        compose.setContent { MaterialTheme {
            RemoteEmptyConversation(state, true, 64.dp, 180.dp, {})
        } }
        compose.onNodeWithTag("remote-welcome-headline").assertExists()
        compose.onNodeWithText("Claude Code").assertExists()
        compose.onNodeWithText("Computer").assertExists()
        compose.onNodeWithText("Codex Desktop").assertDoesNotExist()
        compose.onNodeWithText("Shows only text captured after the Claude Mod registered. Earlier history, tool activity, media, and thinking are not included.").assertDoesNotExist()
        assertFalse(state.canSend)
        assertTrue(state.historyBounded)
        compose.runOnIdle {
            state = state.copy(devices = state.devices.map { device -> device.copy(
                adapters = listOf(source.copy(id = "claude-desktop", origin = "desktop"))) })
        }
        compose.onNodeWithText("Claude Desktop").assertExists()
        compose.onNodeWithText("Claude Code").assertDoesNotExist()
        compose.onNodeWithText("Shows only text captured after the Claude Mod registered. Earlier history, tool activity, media, and thinking are not included.").assertDoesNotExist()
        assertFalse(state.canCreate)
        assertFalse(state.canSend)
        assertFalse(state.canStop)
        assertTrue(state.historyBounded)
    }
}
