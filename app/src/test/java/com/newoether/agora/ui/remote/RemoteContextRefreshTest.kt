package com.newoether.agora.ui.remote

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import com.newoether.agora.R
import com.newoether.agora.remote.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "en-w400dp-h850dp-mdpi")
internal class RemoteContextRefreshTest : RemoteConversationFixture() {
    private val caps = RemoteCapabilities(history = true, live = true, idleSend = true, activeSend = "native-steer",
        controls = RemoteControls(compact = true))
    private val desktop = RemoteAdapter("agora-desktop", "agora", "desktop", "connected",
        nativeScopeId = "scope", capabilities = caps)
    private val chat = RemoteSession("native", "x", "", 0,
        access = RemoteSessionAccess("scope", "canonical", "binding", caps))
    private val initial = RemoteRuntime("active", "turn", "model", 2048, 4096,
        contextBreakdown = RemoteContextBreakdown(320, 128, 1600, true, 80))

    private fun open() {
        state = state.copy(
            devices = state.devices.map { it.copy(multiAdapter = true, adapters = listOf(desktop)) },
            adapterSelections = mapOf("device" to desktop.id),
            session = chat, draftSessionId = null, hydrationEnabled = true,
            runtime = initial, presentation = com.newoether.agora.remote.RemotePresentation(initial.model),
        )
        show()
        anchor().assertIsDisplayed().performClick()
    }

    private fun anchor() = compose.onNodeWithContentDescription(text(R.string.context_title))
    private fun legend(id: Int) = compose.onNodeWithText(text(id))
    private fun usage(used: String, window: String = "4K") {
        val label = text(R.string.context_usage_messages).format(used, window)
        anchor().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, label))
        compose.onNodeWithText(label).assertIsDisplayed()
    }

    private fun update(sample: RemoteRuntime) = compose.runOnIdle { state = state.copy(runtime = sample) }

    @Test fun openMenuAndGaugeFollowSameTurnSplitChangesAndSmallerPostCompactSample() {
        open()
        usage("2K")
        compose.onNodeWithText("1.6K").assertIsDisplayed()
        compose.onNodeWithText("819").assertIsDisplayed()
        update(initial.copy(contextTokens = 2560,
            contextBreakdown = RemoteContextBreakdown(320, 128, 2112, true, 80)))
        usage("2.5K")
        compose.onNodeWithText("2.1K").assertIsDisplayed()
        compose.onNodeWithText("1.6K").assertDoesNotExist()

        // The aggregate can stay unchanged while a new tools estimate replaces every category.
        update(initial.copy(contextTokens = 2560,
            contextBreakdown = RemoteContextBreakdown(256, 64, 2240, false, 80)))
        usage("2.5K")
        for (label in listOf("256", "64", "2.2K", "1.5K")) compose.onNodeWithText(label).assertIsDisplayed()
        for (old in listOf("320", "128", "2.1K")) compose.onNodeWithText(old).assertDoesNotExist()
        legend(R.string.context_part_reserved).assertDoesNotExist()

        update(RemoteRuntime("idle", model = "model", completedTurnId = "compact",
            contextTokens = 512, contextWindow = 4096, contextBreakdown = RemoteContextBreakdown(256, 64, 192, true, 75)))
        usage("512")
        compose.onNodeWithText("192").assertIsDisplayed()
        compose.onNodeWithText("1K").assertIsDisplayed()
        compose.onNodeWithText("2.2K").assertDoesNotExist()
        legend(R.string.context_part_reserved).assertIsDisplayed()
        legend(R.string.context_part_used).assertDoesNotExist()
    }

    @Test fun legacyTotalsDoNotInheritPartsAndReattachCannotCarryUsageToAnotherBinding() {
        open()
        usage("2K")
        update(initial.copy(contextWindow = 8192, contextTokens = 704, contextBreakdown = null))
        usage("704", "8K")
        legend(R.string.context_part_used).assertIsDisplayed()
        legend(R.string.context_part_system).assertDoesNotExist()
        legend(R.string.context_part_reserved).assertDoesNotExist()
        compose.runOnIdle { state = state.copy(runtime = null, loading = true, hydrationEnabled = false) }
        usage("704", "8K")
        compose.runOnIdle { state = state.copy(session = chat.copy(access = chat.access!!.copy(binding = "new"))) }
        anchor().assertDoesNotExist()
        legend(R.string.context_part_used).assertDoesNotExist()
        compose.runOnIdle { state = state.copy(runtime = initial, loading = false, hydrationEnabled = true) }
        anchor().assertIsDisplayed()
        legend(R.string.context_part_system).assertDoesNotExist()
    }
}
