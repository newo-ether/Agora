package com.newoether.agora.ui.remote

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import com.newoether.agora.R
import com.newoether.agora.remote.*
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "en-w400dp-h850dp-mdpi")
internal class RemoteComposerMenuTest : RemoteConversationFixture() {
    private val reset = RemoteGenerationParameters(null, null, null, null, null, null)
    private val controls = RemoteComposer(
        thinkingEnabled = true, canDisable = true, efforts = listOf("low", "high"), level = "high",
        tier = "fast", webSearch = true, shell = false,
        parameters = reset.copy(temperature = 0.5f), defaults = reset.copy(temperature = 0.9f),
    )
    private val caps = RemoteCapabilities(history = true, live = true, models = true, idleSend = true,
        settings = listOf("model", "effort", "serviceTier"), controls = RemoteControls(compact = true, composer = true))
    private val model = RemoteModel("relay:one", "One", true, listOf("none", "low", "high"), "high",
        listOf(RemoteServiceTier("default", "Default"), RemoteServiceTier("fast", "fast")), composer = controls)
    private val source = RemoteAdapter("agora-desktop", "agora", "desktop", "connected",
        nativeScopeId = "scope", capabilities = caps)
    private val patch = RemoteComposerPatch(model.id)
    private val key get() = state.accessOwner!!

    private fun setupChat(values: RemoteComposer? = controls, active: Boolean = false, chosen: RemoteModel = model) {
        state = state.copy(
            devices = state.devices.map { it.copy(multiAdapter = true, adapters = listOf(source)) },
            adapterSelections = mapOf("device" to source.id), models = listOf(chosen),
            session = RemoteSession("native", "", "", 0,
                access = RemoteSessionAccess("scope", "canonical", "binding", caps)),
            draftSessionId = null,
            runtime = RemoteRuntime(if (active) "active" else "idle", model = chosen.id, effort = "high",
                serviceTier = "fast", serviceTierKnown = true, composer = values,
                contextTokens = 1220, contextWindow = 4096,
                contextBreakdown = RemoteContextBreakdown(200, 120, 900, true, 80)),
        )
    }

    private fun openMenu() = compose.onNodeWithContentDescription(text(R.string.tools)).performClick()
    private fun item(id: Int) = compose.onNodeWithText(text(id))
    private fun slider() = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
    private fun verifyChange(change: RemoteSettings) {
        val owner = key
        verify(exactly = 1) { vm.updateComposer(owner, change) }
    }

    @Test fun desktopMenuShowsLocalControlsFastLabelAndTheNativeThinkingSlider() {
        setupChat()
        show()
        openMenu()
        item(R.string.tools).assertIsEnabled()
        item(R.string.advanced_settings).assertIsEnabled()
        item(R.string.shell_title).assertIsEnabled().performClick()
        verifyChange(RemoteSettings(composer = patch.copy(shell = true)))
        item(R.string.web_search).assertIsEnabled()
        item(R.string.context_compact).assertExists()
        item(R.string.openai_service_tier_fast).assertExists()
        compose.onNodeWithText("fast").assertDoesNotExist()
        item(R.string.thinking).performClick()
        item(R.string.gen_thinking_enabled).assertIsDisplayed()
        slider().assertIsEnabled().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(0f)) }
        verifyChange(RemoteSettings(effort = "low", composer = patch))
        verify { feedback.toggle(true) }
        verify { feedback.selection() }
    }

    @Test fun serviceTierSheetRetainsExplicitDefaultAsDistinctFromOff() {
        setupChat()
        show()
        openMenu()
        item(R.string.openai_service_tier_title).performClick()
        slider().assertIsEnabled().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(0f)) }
        verifyChange(RemoteSettings(serviceTier = "default", updateServiceTier = true, composer = patch))
        compose.onNode(isOn()).performClick()
        verifyChange(RemoteSettings(updateServiceTier = true, composer = patch))
    }

    @Test fun noTierOnOtherModelAndRunningChatDisablesOnlyIdleControls() {
        setupChat(values = controls.copy(tier = null, nativeSearch = true, searchProvider = "deepseek",
            shell = null, webSearch = null), active = true, chosen = model.copy(serviceTiers = emptyList()))
        show()
        openMenu()
        item(R.string.openai_service_tier_title).assertDoesNotExist()
        item(R.string.advanced_settings).assertIsNotEnabled()
        item(R.string.context_compact).assertIsNotEnabled()
        item(R.string.tools).assertIsEnabled()
        item(R.string.thinking).assertIsEnabled()
        item(R.string.shell_title).assertDoesNotExist()
    }

    @Test fun olderHostFastLabelIsCorrectedWithoutGrantingNewControls() {
        setupChat(values = null)
        show()
        openMenu()
        item(R.string.openai_service_tier_fast).assertIsDisplayed()
        item(R.string.tools).assertDoesNotExist()
        item(R.string.advanced_settings).assertDoesNotExist()
    }

    @Test fun contextLegendRequiresAllPartsFromThisTotal() {
        setupChat()
        show()
        compose.onNodeWithContentDescription(text(R.string.context_title)).performClick()
        for (part in listOf(R.string.context_part_system, R.string.context_part_tools, R.string.context_part_messages,
            R.string.context_part_free, R.string.context_part_reserved)) item(part).assertIsDisplayed()
        compose.runOnIdle { state = state.copy(runtime = state.runtime!!.copy(contextTokens = 1221)) }
        item(R.string.context_part_used).assertIsDisplayed()
        item(R.string.context_part_system).assertDoesNotExist()
    }

    @Test fun incompleteContextHasNoAnchorAndRestoringUsageNeverReopensADismissedPopup() {
        setupChat()
        val complete = requireNotNull(state.runtime).copy(contextBreakdown = null, contextWindow = 1_048_576)
        state = state.copy(runtime = complete.copy(contextTokens = null))
        show()
        val anchor = compose.onNodeWithContentDescription(text(R.string.context_title))
        anchor.assertDoesNotExist()
        compose.onNodeWithText("— / 1M", substring = true).assertDoesNotExist()
        for (sample in listOf(complete.copy(contextWindow = null), complete.copy(contextWindow = 0),
                complete.copy(contextTokens = -1), null)) {
            compose.runOnIdle { state = state.copy(runtime = sample) }
            anchor.assertDoesNotExist()
        }
        compose.runOnIdle { state = state.copy(runtime = complete.copy(contextTokens = 0)) }
        anchor.assertIsDisplayed().assertIsEnabled().performClick()
        item(R.string.context_part_used).assertIsDisplayed()
        compose.runOnIdle { state = state.copy(runtime = complete.copy(contextTokens = null)) }
        anchor.assertDoesNotExist()
        item(R.string.context_part_used).assertDoesNotExist()
        compose.runOnIdle { state = state.copy(runtime = complete) }
        anchor.assertIsDisplayed()
        item(R.string.context_part_used).assertDoesNotExist()
    }

    @Test fun changingModelsDiscardsOpenAdvancedOverrides() {
        setupChat()
        show()
        openMenu()
        item(R.string.advanced_settings).performClick()
        item(R.string.advanced_generation_title).assertIsDisplayed()
        compose.runOnIdle { setupChat(chosen = model.copy(id = "relay:two")) }
        item(R.string.advanced_generation_title).assertDoesNotExist()
        verify(exactly = 0) { vm.updateComposer(any(), any()) }
    }

    @Test fun budgetOnlyModelShowsOnlyTheSupportedSlider() {
        setupChat(values = controls.copy(efforts = emptyList(), budgetEnabled = true,
            budgetTokens = 4096, requiredBudget = true), chosen = model.copy(reasoningEfforts = listOf("none", "high")))
        show()
        openMenu()
        item(R.string.thinking).performClick()
        item(R.string.thinking_use_budget).assertIsDisplayed()
        slider().assertIsEnabled()
        compose.onAllNodes(isOn() and (isNotEnabled())).assertCountEquals(1)
    }

    @Test fun advancedResetReturnsSixNullOverrides() {
        setupChat()
        show()
        openMenu()
        item(R.string.advanced_settings).performClick()
        item(R.string.advanced_generation_title).assertIsDisplayed()
        compose.onAllNodesWithText(text(R.string.gen_reset)).onLast().performClick()
        item(R.string.provider_save).performClick()
        verifyChange(RemoteSettings(composer = patch.copy(parameters = reset)))
        item(R.string.advanced_generation_title).assertDoesNotExist()
    }

    @Test fun loadToolsOnlyOnDemandAndKeepExpansionThroughSelectionAndRollback() {
        setupChat()
        val loaded = CompletableDeferred<RemoteComposerTools>()
        coEvery { vm.composerTools(any(), any()) } coAnswers { loaded.await() }
        show()
        openMenu()
        coVerify(exactly = 0) { vm.composerTools(any(), any()) }
        item(R.string.tools).performClick()
        item(R.string.session_tools_failed).assertDoesNotExist()
        loaded.complete(RemoteComposerTools(model.id, 5, listOf(
            RemoteComposerGroup("todo", catalogEnabled = true, tools = listOf(RemoteComposerTool("write_plan", "Updates steps", 35))),
            RemoteComposerGroup("mcp", "no_tools", true, emptyList()),
        )))
        item(R.string.settings_todo).assertIsDisplayed().performClick()
        compose.onNodeWithText("write_plan").assertIsDisplayed().performClick()
        compose.onNodeWithText("Updates steps").assertIsDisplayed()
        compose.onNode(isOn()).performClick()
        verifyChange(RemoteSettings(composer = patch.copy(groups = mapOf("todo" to false))))
        compose.runOnIdle { setupChat(values = controls.copy(disabledGroups = listOf("todo"))) }
        compose.onNode(isOff()).assertExists()
        compose.runOnIdle { setupChat() }
        compose.onNode(isOn()).assertExists()
        compose.onNodeWithText("Updates steps").assertIsDisplayed()
        val owner = key
        coVerify(exactly = 1) { vm.composerTools(owner, model.id) }
        compose.runOnIdle { setupChat(chosen = model.copy(id = "other")) }
        compose.onNodeWithText("Updates steps").assertDoesNotExist()
    }
}
