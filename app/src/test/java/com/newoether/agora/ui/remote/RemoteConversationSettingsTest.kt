package com.newoether.agora.ui.remote

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.newoether.agora.remote.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class RemoteConversationSettingsTest {
    @get:Rule val compose = createComposeRule()
    private val model = RemoteModel("native", "Native", reasoningEfforts = listOf("none", "high", "ultra"),
        serviceTiers = listOf(RemoteServiceTier("priority", "Priority")))
    private fun state() = RemoteState(session = RemoteSession("session", "Task", "/native", 1),
        models = listOf(model), runtime = RemoteRuntime("notLoaded", model = "native"))
    private val slider = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
    private fun assertUnknown() {
        compose.onNode(slider).assert(SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate))
    }

    @Test fun thinkingDisplayMappingPrefersCatalogDefaultThenMediumThenMiddle() {
        assertNull(remoteThinkingDisplayLevel(emptyList(), "high"))
        assertEquals("high", remoteThinkingDisplayLevel(listOf("none", "high", "ultra"), "high"))
        // A catalog default the choices do not offer falls through to "medium", then to the middle tick.
        assertEquals("high", remoteThinkingDisplayLevel(listOf("none", "high", "ultra"), "retired"))
        assertEquals("medium", remoteThinkingDisplayLevel(listOf("low", "medium", "high"), "ultra"))
        assertEquals("medium", remoteThinkingDisplayLevel(listOf("low", "medium", "high"), null))
        assertEquals("high", remoteThinkingDisplayLevel(listOf("none", "high", "ultra"), null))
    }

    @Test fun nullEffortSitsOnTheMappedTickAndDragStillWritesExplicitValues() {
        var state by mutableStateOf(state())
        val changes = mutableListOf<String>()
        compose.setContent {
            MaterialTheme { Column { RemoteThinkingControl(state, true) { changes += it } } }
        }
        // No catalog default and no "medium" among the choices, so the middle tick ("high") shows.
        compose.onNodeWithText("High").assertExists()
        compose.onNodeWithText("Ultra").assertDoesNotExist()
        compose.onNode(slider).assert(SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(1f, 0f..2f, 1)))
        compose.onNode(slider).performTouchInput { click(Offset(width * 0.9f, height * 0.5f)) }
        compose.runOnIdle { assertEquals(listOf("ultra"), changes); assertNull(state.selectedEffort) }
        compose.onNodeWithText("Ultra").assertExists()
        compose.runOnIdle { state = state.copy(runtime = state.runtime!!.copy(effort = "ultra"), settingsRevision = 1) }
        compose.onNode(slider).assert(SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(2f, 0f..2f, 1)))
        compose.onNodeWithText("Ultra").assertExists()
    }

    @Test fun nullTierSitsOnDefaultAndGesturesStillWriteExplicitValues() {
        var state by mutableStateOf(state())
        val changes = mutableListOf<String?>()
        compose.setContent {
            MaterialTheme { Column {
                RemoteServiceTierControl(state, true, mapOf("priority" to "Priority")) { changes += it }
            } }
        }
        // The null tier already means the leading "Default" entry, so the slider sits on it.
        compose.onNodeWithText("Default").assertExists()
        compose.onNode(slider).assert(SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(0f, 0f..1f, 0)))
        // Dragging back onto the tick the null value already displays is a no-op, not a write.
        compose.onNode(slider).performTouchInput { click(Offset(width * 0.1f, height * 0.5f)) }
        compose.runOnIdle { assertTrue(changes.isEmpty()); assertFalse(state.serviceTierKnown) }
        compose.onNode(slider).performTouchInput { click(Offset(width * 0.9f, height * 0.5f)) }
        compose.runOnIdle { assertEquals(listOf("priority"), changes); assertNull(state.selectedServiceTier) }
        compose.onNodeWithText("Priority").assertExists()
        compose.runOnIdle {
            state = state.copy(runtime = state.runtime!!.copy(serviceTier = "priority", serviceTierKnown = true), settingsRevision = 2)
        }
        compose.onNodeWithText("Priority").assertExists()
        compose.onNode(slider).assert(SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(1f, 0f..1f, 0)))
    }

    @Test fun singletonThinkingMapsNullToTheOnlyTickAndStaysReadOnly() {
        var state by mutableStateOf(state().copy(models = listOf(model.copy(reasoningEfforts = listOf("ultra")))))
        val changes = mutableListOf<String>()
        compose.setContent {
            MaterialTheme { Column { RemoteThinkingControl(state, true) { changes += it } } }
        }
        // The single tick is both the mapped value and the only choice, so the panel follows its
        // existing rule and locks the slider instead of leaving it blank.
        compose.onNodeWithText("Ultra").assertExists()
        compose.onNode(slider).assertIsNotEnabled()
        compose.onNode(slider).assert(SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(0f, 0f..1f, 0)))
        compose.onNode(slider).performTouchInput { click(Offset(width * 0.9f, height * 0.5f)) }
        compose.runOnIdle { assertTrue(changes.isEmpty()); assertNull(state.selectedEffort) }
        compose.runOnIdle { state = state.copy(runtime = state.runtime!!.copy(effort = "ultra"), settingsRevision = 1) }
        compose.runOnIdle { assertTrue(changes.isEmpty()); assertEquals("ultra", state.selectedEffort) }
        compose.onNodeWithText("Ultra").assertExists()
        compose.onNode(slider).assertIsNotEnabled()
    }

    @Test fun defaultOnlyTierMapsNullToTheDefaultTickAndStaysReadOnly() {
        var state by mutableStateOf(state().copy(models = listOf(model.copy(serviceTiers = emptyList()))))
        val changes = mutableListOf<String?>()
        compose.setContent {
            MaterialTheme { Column {
                RemoteServiceTierControl(state, true, emptyMap()) { changes += it }
            } }
        }
        compose.onNodeWithText("Default").assertExists()
        compose.onNode(slider).assertIsNotEnabled()
        compose.onNode(slider).assert(SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(0f, 0f..1f, 0)))
        compose.onNode(slider).performTouchInput { click(Offset(width * 0.9f, height * 0.5f)) }
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
        compose.runOnIdle {
            state = state.copy(runtime = state.runtime!!.copy(serviceTierKnown = true), settingsRevision = 1)
        }
        compose.onNodeWithText("Default").assertExists()
        compose.onNode(slider).assertIsNotEnabled()
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
    }

    @Test fun disabledControlsMapNullToTicksButCannotWrite() {
        val state = state().copy(models = listOf(model.copy(
            reasoningEfforts = listOf("ultra"), serviceTiers = emptyList(),
        )))
        val effortChanges = mutableListOf<String>()
        val tierChanges = mutableListOf<String?>()
        compose.setContent {
            MaterialTheme { Column {
                RemoteThinkingControl(state, false) { effortChanges += it }
                RemoteServiceTierControl(state, false, emptyMap()) { tierChanges += it }
            } }
        }
        val sliders = compose.onAllNodes(slider)
        sliders.assertCountEquals(2)
        for (index in 0..1) {
            sliders[index].assertIsNotEnabled().assert(SemanticsMatcher.expectValue(
                SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(0f, 0f..1f, 0)))
                .performTouchInput { click(Offset(width * 0.9f, height * 0.5f)) }
        }
        compose.runOnIdle { assertTrue(effortChanges.isEmpty()); assertTrue(tierChanges.isEmpty()) }
        compose.onNodeWithText("Ultra").assertExists()
        compose.onNodeWithText("Default").assertExists()
    }

    @Test fun optimisticChoicesRemainEditableAndFailureRestoresConfirmedValues() {
        var state by mutableStateOf(state().copy(deviceId = "device",
            runtime = RemoteRuntime("idle", model = "native", effort = "high", serviceTier = "default")))
        val effortChanges = mutableListOf<String>()
        val tierChanges = mutableListOf<String?>()
        compose.setContent {
            MaterialTheme { Column {
                RemoteThinkingControl(state, state.canEditSettings) { effortChanges += it }
                RemoteServiceTierControl(state, state.canEditSettings, mapOf("priority" to "Priority")) { tierChanges += it }
            } }
        }
        compose.runOnIdle {
            state = state.copy(optimisticSettings = mapOf(state.owner!! to RemoteSettings(
                effort = "ultra", serviceTier = "priority", updateServiceTier = true)))
        }
        compose.onNodeWithText("Ultra").assertExists()
        compose.onNodeWithText("Priority").assertExists()
        val sliders = compose.onAllNodes(slider)
        sliders[0].assertIsEnabled().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(1f)) }
        sliders[1].assertIsEnabled().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(0f)) }
        compose.runOnIdle {
            assertEquals(listOf("high"), effortChanges)
            assertEquals(listOf<String?>(null), tierChanges)
            state = state.copy(optimisticSettings = emptyMap(), settingsRevision = 1)
        }
        sliders[0].assertIsEnabled().assert(SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(1f, 0f..2f, 1)))
        sliders[1].assertIsEnabled().assert(SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(0f, 0f..1f, 0)))
        compose.onNodeWithText("Default").assertExists()
    }

    @Test fun antigravityPendingModelLimitsTheSliderBeforeTheNextTurn() {
        val caps = RemoteCapabilities(history = true, live = true, models = true, settings = listOf("model", "effort"))
        val adapter = RemoteAdapter("antigravity-cli", "antigravity", "cli", "connected",
            nativeScopeId = "scope", capabilities = caps)
        val device = RemoteDevice("device", "PC", "", adapters = listOf(adapter), multiAdapter = true)
        val neon = RemoteModel("gemini-4-neon", "Gemini 4 Neon",
            reasoningEfforts = listOf("low", "medium", "high", "xhigh"), defaultReasoningEffort = "high")
        val pro = RemoteModel("gemini-3.1-pro", "Gemini 3.1 Pro",
            reasoningEfforts = listOf("low", "high"), defaultReasoningEffort = "high")
        val flash = RemoteModel("gemini-3.8-flash", "Gemini 3.8 Flash",
            reasoningEfforts = listOf("low", "medium", "high"), defaultReasoningEffort = "high")
        val runtime = RemoteRuntime("idle", model = neon.id, effort = "xhigh")
        var state by mutableStateOf(RemoteState(
            deviceId = device.id, devices = listOf(device), adapterSelections = mapOf(device.id to adapter.id),
            session = RemoteSession("session", "Task", "/native", 1,
                access = RemoteSessionAccess("scope", "canonical", "binding", caps)),
            models = listOf(neon, pro, flash), runtime = runtime,
        ))
        val changes = mutableListOf<String>()
        compose.setContent {
            MaterialTheme { RemoteThinkingControl(state, state.canEditSettings) { changes += it } }
        }
        fun checkTick(last: Int, to: Int) {
            compose.onNode(slider).assertIsEnabled().assert(SemanticsMatcher.expectValue(
                SemanticsProperties.ProgressBarRangeInfo,
                ProgressBarRangeInfo(last.toFloat(), 0f..last.toFloat(), last - 1),
            )).performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(to.toFloat())) }
        }
        fun select(model: RemoteModel) = compose.runOnIdle {
            val requested = state.settingsForModel(model)
            assertEquals("high", requested.effort)
            state = state.copy(runtime = runtime.copy(settingsChange = RemoteSettingsChange(
                model.id, "pending", RemoteSettings(model.id, requested.effort))))
        }

        checkTick(3, 0)
        select(pro)
        checkTick(1, 0)
        select(flash)
        checkTick(2, 1)
        compose.runOnIdle {
            assertEquals(listOf("low", "low", "medium"), changes)
            assertEquals("xhigh", state.runtime?.effort)
        }
    }

    @Test fun retiredThinkingStaysUnselectedAndDisabledPanelCannotWrite() {
        val state = state().copy(runtime = state().runtime!!.copy(effort = "retired"))
        val changes = mutableListOf<String>()
        compose.setContent {
            MaterialTheme { Column { RemoteThinkingControl(state, false) { changes += it } } }
        }
        assertUnknown()
        compose.onNodeWithText("retired").assertDoesNotExist()
        compose.onNode(slider).assertIsNotEnabled().performTouchInput { click(Offset(width * 0.9f, height * 0.5f)) }
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
        assertUnknown()
    }
}