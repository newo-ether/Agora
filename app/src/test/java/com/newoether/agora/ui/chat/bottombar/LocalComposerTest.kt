package com.newoether.agora.ui.chat.bottombar

import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.presentation.resolveEffectiveConversationControls
import com.newoether.agora.ui.common.AgoraHaptics
import com.newoether.agora.ui.common.NoOpAgoraHaptics
import com.newoether.agora.viewmodel.ComposerSubmissionPhase
import com.newoether.agora.viewmodel.ConversationComposerSubmissionSnapshot
import com.newoether.agora.viewmodel.QueuedSend
import org.junit.Assert.*
import org.junit.Test

class LocalComposerTest {
    @Test
    fun actionPriorityMatchesAllDraftQueueAndVoiceStates() {
        for (bits in 0 until 512) {
            fun flag(index: Int) = bits and (1 shl index) != 0
            val empty = flag(0)
            val loaded = flag(1)
            val model = flag(2)
            val busy = flag(3)
            val switching = flag(4)
            val stopping = flag(5)
            val queued = flag(6)
            val voice = flag(7)
            val connecting = flag(8)
            val pending = if (queued) listOf(QueuedSend("id", "first", "model", emptyList(), "run")) else emptyList()
            val run = ComposerRun(busy, switching, stopping, pending, {}, {}, {})
            assertFalse(run.canCompact(null))
            assertEquals(!busy && !switching && !stopping, run.canCompact("active"))
            for (phase in ComposerSubmissionPhase.entries) {
                val submission = ConversationComposerSubmissionSnapshot(phase)
                val available = !switching && !stopping && !submission.isFrozen && model
                assertEquals(loaded && available, run.canSubmit(loaded, model, submission))
                val expected = when {
                    connecting || switching || stopping -> ComposerAction.NONE
                    submission.isWaiting -> ComposerAction.CANCEL_WAIT
                    busy && empty && !submission.isFrozen -> ComposerAction.STOP
                    available && loaded && !empty -> ComposerAction.SEND
                    available && queued && empty && !busy -> ComposerAction.DRAIN
                    available && loaded && empty && !busy && voice -> ComposerAction.VOICE
                    else -> ComposerAction.NONE
                }
                assertEquals("state $bits $phase", expected, run.action(empty, loaded, model, submission, voice, connecting))
            }
        }
    }

    @Test
    fun staleDismissalsAndIndependentPopupCooldown() {
        var now = 1000L
        val menu = ComposerPopupState { now }
        menu.toggle(ComposerPopup.MODEL)
        menu.toggle(ComposerPopup.TOOLS)
        menu.dismiss(ComposerPopup.MODEL)
        assertTrue(menu.showing(ComposerPopup.TOOLS))
        menu.dismiss(ComposerPopup.TOOLS)
        now += 200
        menu.toggle(ComposerPopup.TOOLS)
        assertFalse(menu.showing(ComposerPopup.TOOLS))
        menu.toggle(ComposerPopup.CONTEXT)
        assertTrue(menu.showing(ComposerPopup.CONTEXT))
        now++
        menu.toggle(ComposerPopup.TOOLS)
        assertTrue(menu.showing(ComposerPopup.TOOLS))
        menu.toggle(ComposerPopup.MODEL)
        menu.selectedModel()
        menu.toggle(ComposerPopup.MODEL)
        assertTrue(menu.showing(ComposerPopup.MODEL))
    }

    private val catalog = ComposerModelCatalog(
        "OpenAI:gpt-4", linkedSetOf("Other:X", "OpenAI:gpt-4", "Google:z", "Google:A"),
        emptyMap(), emptyMap(), emptyList(), listOf("Google", "OpenAI"),
    )

    @Test
    fun modelOrderFollowsProviderThenApiName() {
        assertTrue(catalog.valid)
        assertEquals(listOf("Google:A", "Google:z", "OpenAI:gpt-4", "Other:X"), catalog.sortedModels())
    }

    @Test
    fun settingsApplyDeltasToCapturedOwnerWithoutClobberingLaterChanges() {
        val defaults = ConversationSettings(
            codeExecutionEnabled = true, googleSearchEnabled = true, thinkingEnabled = true,
            thinkingLevel = "medium", thinkingBudgetEnabled = false, thinkingBudgetTokens = 4096,
            openAiServiceTierEnabled = false, openAiServiceTier = "auto", webSearchEnabled = true,
            shellEnabled = true, lowContextModeEnabled = false, contextWindow = 64000,
        )
        val pulses = mutableListOf<String>()
        val haptics = object : AgoraHaptics by NoOpAgoraHaptics {
            override fun selection() { pulses += "selection" }
            override fun toggle(isOn: Boolean) { pulses += isOn.toString() }
        }
        val current = mutableMapOf<String?, ConversationSettings>()
        for (owner in listOf("old", null)) {
            val settings = resolveEffectiveConversationControls(
                owner, null, defaults, "OpenAI", true, emptyList(), catalog.selected,
            )
            val editor = ComposerSettingsEditor(settings, catalog, false, true, haptics) { id, transform ->
                current[id] = transform(current.getValue(id))
            }
            assertFalse(editor.showShell)
            current[owner] = defaults.copy(temperature = 0.4f)
            editor.toggleThinking(false)
            editor.tokens(8192)
            editor.tier("unknown")
            editor.nativeSearch(true)
            assertEquals(defaults.copy(
                temperature = 0.4f, thinkingEnabled = false,
                thinkingBudgetTokens = 8192, openAiWebSearchEnabled = true,
            ), current[owner])
            assertEquals(listOf("false", "selection", "true"), pulses)
            pulses.clear()
        }
    }

    @Test
    fun selectAllPagesTogglesOnlyDifferences() {
        val toggled = mutableListOf<Int>()
        val previews = ComposerPreviews({ _, _ -> }, { _, _ -> }, { _, _ -> }, setOf(1), { toggled += it }, null, null, null)
        previews.selectAllPages(3, true)
        assertEquals(listOf(0, 2), toggled)
        toggled.clear()
        previews.selectAllPages(3, false)
        assertEquals(listOf(1), toggled)
    }
}
