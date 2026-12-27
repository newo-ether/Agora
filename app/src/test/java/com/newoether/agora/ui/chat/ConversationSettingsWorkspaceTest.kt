package com.newoether.agora.ui.chat

import com.newoether.agora.presentation.conversationSettingsOwnerId
import com.newoether.agora.presentation.resolveEffectiveConversationControls
import com.newoether.agora.presentation.withGenerationParameters

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.util.Constants

class ConversationSettingsWorkspaceTest {
    private val global = ConversationSettings(contextWindow = 32768, codeExecutionEnabled = false,
        googleSearchEnabled = true, thinkingEnabled = true, thinkingLevel = "medium", thinkingBudgetEnabled = false,
        thinkingBudgetTokens = 4096, openAiServiceTierEnabled = true, openAiServiceTier = "priority",
        webSearchEnabled = true, shellEnabled = false, lowContextModeEnabled = true)
    @Test
    fun deepSeekKeepsLocalToolsAndRestoresSearchWhenThinkingReturns() {
        for (provider in listOf(Constants.PROVIDER_DEEPSEEK, Constants.PROVIDER_DEEPSEEK_ACCOUNT)) {
            fun controls(thinking: Boolean, model: String, search: Boolean = true) =
                resolveEffectiveConversationControls(
                    "a", ConversationSettings(thinkingEnabled = thinking, openAiWebSearchEnabled = search),
                    global, provider, false, emptyList(), "$provider:$model",
                )
            val off = controls(false, "deepseek-flash")
            assertEquals(true, off.openAiWebSearchAvailable)
            assertEquals(false, off.openAiWebSearchEnabled)
            assertEquals(true, off.webSearchEnabled)
            assertEquals(true, controls(true, "deepseek-flash").openAiWebSearchEnabled)
            assertEquals(false, controls(true, "deepseek-flash", false).openAiWebSearchEnabled)
            assertEquals(false, controls(true, "deepseek-chat").openAiWebSearchAvailable)
        }
    }

    @Test
    fun pureProjectionPreservesOverridesProviderAvailabilityAndGlobalFeatureGates() {
        val override = ConversationSettings(thinkingEnabled = false, thinkingLevel = "high", thinkingBudgetTokens = 8192,
            webSearchEnabled = false, shellEnabled = true, openAiWebSearchEnabled = false, contextWindow = 65536)
        val openai = resolveEffectiveConversationControls("a", override, global, Constants.PROVIDER_OPENAI, true, emptyList(), nativeContextWindow = 1_048_576)
        assertEquals("a", openai.settingsOwnerId)
        assertEquals(false, openai.thinkingEnabled)
        assertEquals("high", openai.thinkingLevel)
        assertEquals(8192, openai.thinkingBudgetTokens)
        assertEquals(true, openai.openAiWebSearchAvailable)
        assertEquals(false, openai.openAiWebSearchEnabled)
        assertEquals("fast", openai.openAiServiceTierState.tier)
        assertEquals(false, openai.webSearchEnabled)
        assertEquals(false, openai.shellEnabled)
        assertEquals(false, openai.showLowContextMode)
        // An explicit budget below the model's native window stays exactly as configured.
        assertEquals(65536, openai.contextWindow)
        val local = resolveEffectiveConversationControls(null, null, global, Constants.PROVIDER_LOCAL, false, emptyList(), nativeContextWindow = null)
        assertNull(local.settingsOwnerId)
        assertEquals(true, local.showLowContextMode)
        assertEquals(true, local.lowContextModeEnabled)
        assertEquals(false, local.openAiWebSearchAvailable)
        assertEquals(true, local.googleSearchEnabled)
        // Unknown metadata keeps the stored preference as the effective budget.
        assertEquals(32768, local.contextWindow)
    }

    @Test
    fun effectiveBudgetFollowsTheModelWhenNoBudgetIsConfiguredAndClampsOversizedOnes() {
        // Automatic: the model's native window is the budget, including non-power-of-two windows.
        val automaticGlobal = global.copy(contextWindow = null)
        assertEquals(278_528, resolveEffectiveConversationControls(
            null, null, automaticGlobal, Constants.PROVIDER_OPENAI, true, emptyList(), nativeContextWindow = 278_528,
        ).contextWindow)
        // A stored preference above the native window is effectively clamped to the model.
        assertEquals(278_528, resolveEffectiveConversationControls(
            null, ConversationSettings(contextWindow = 1_048_576), global,
            Constants.PROVIDER_OPENAI, true, emptyList(), nativeContextWindow = 278_528,
        ).contextWindow)
    }
    @Test
    fun generationParameterTransformNormalizesLegacyContextAndPreservesCurrentToolValues() {
        val current = ConversationSettings(thinkingEnabled = false, webSearchEnabled = true, maxTokens = 12345)
        val changed = current.withGenerationParameters(ConversationSettings(contextWindow = 20, maxTokens = 12345, thinkingEnabled = true))
        assertEquals(20480, changed.contextWindow)
        assertEquals(12345, changed.maxTokens)
        assertEquals(false, changed.thinkingEnabled)
        assertEquals(true, changed.webSearchEnabled)
        val reset = changed.withGenerationParameters(ConversationSettings())
        assertEquals(current.copy(maxTokens = null), reset)
    }
    @Test
    fun newChatOwnsSettingsWhilePreviousConversationIdRemainsDuringFade() {
        assertNull(
            conversationSettingsOwnerId(
                isNewChatMode = true,
                currentConversationId = "previous-conversation",
            ),
        )
    }

    @Test
    fun ordinaryConversationOwnsItsSettings() {
        assertEquals(
            "conversation",
            conversationSettingsOwnerId(
                isNewChatMode = false,
                currentConversationId = "conversation",
            ),
        )
    }
}
