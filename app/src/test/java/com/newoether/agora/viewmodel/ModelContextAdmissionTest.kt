package com.newoether.agora.viewmodel

import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.LocalChatModelConfig
import com.newoether.agora.data.ModelContextDefaults
import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.model.ModelId
import com.newoether.agora.util.Constants
import io.mockk.coEvery
import io.mockk.every
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelContextAdmissionTest {
    @Test
    fun qualifiedAndVariantIdsResolveWithoutPrefixGuessing() {
        fun window(id: String) = ModelContextDefaults.automatic(ModelId.parse(id))
        assertEquals(128_000, window("OpenAI:gpt-4o"))
        assertEquals(1_050_000, window("My provider:openai/GPT-5.4:batch"))
        assertEquals(1_048_576, window("Google:models/gemini-2.5-flash"))
        assertEquals(1_048_576, window("Open Router:deepseek/deepseek-v4.1-flash"))
        assertEquals(1_000_000, window("OpenCode Go:deepseek-v4.1-flash"))
        assertEquals(200_000, window("Anthropic:claude-3-5-sonnet"))
        assertEquals(10_000_000, window("Qwen:qwen-long"))
        assertNull(window("OpenAI:gpt-4o-private-lab"))
        assertNull(window("Relay:openai/no-such-model"))
        assertNull(window("Relay:fast"))
        assertNull(window("Relay:custom/small"))
        assertNull(window("Relay:cohere-embed-v3-english"))
        assertNull(window("Local:gpt-4o"))
        assertNull(window("Relay:"))
    }

    @Test
    fun manualConversationWindowWinsInBothDirectionsAndResetIsLive() = runTest {
        val f = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val model = "OpenAI:gpt-4o"
        val defaults = MutableStateFlow(mapOf(model to 120_001, "Other:gpt-4o" to 999_999))
        val global = MutableStateFlow(65_536)
        every { f.settings.modelContextWindows } returns defaults
        every { f.settings.generation.maxContextWindow.state } returns global
        every { f.settings.compaction.contextCompactModel.state } returns MutableStateFlow("OpenAI:gpt-5.4")
        val saved = MutableStateFlow<Map<String, ConversationSettings>>(emptyMap())
        every { f.settings.conversationSettings } returns saved
        val normal = f.builder.captureAdmissionSnapshot("conversation", "first", model)
        assertEquals(120_001, normal.config.maxContextWindow)
        assertEquals(1_050_000, normal.automaticCompact.generationConfig.maxContextWindow)
        for (manual in listOf(4_096, 262_144)) {
            val draft = ConversationSettings(contextWindow = manual)
            saved.value = mapOf("conversation" to draft)
            val snapshot = f.builder.captureAdmissionSnapshot("conversation", "run", model)
            assertEquals(manual, snapshot.config.maxContextWindow)
            assertEquals(manual, snapshot.automaticCompact.generationConfig.maxContextWindow)
            val preview = f.builder.captureContextProjectionSnapshot(
                "new", model, conversationSettingsOverride = draft,
            )
            assertEquals(manual, preview.config.maxContextWindow)
        }
        saved.value = emptyMap()
        defaults.value = emptyMap()
        suspend fun usage(id: String) =
            f.builder.captureContextProjectionSnapshot("conversation", id).config.maxContextWindow
        assertEquals(128_000, usage(model))
        assertEquals(65_536, usage("OpenAI:unlisted-private"))
        global.value = 524_288
        assertEquals(524_288, usage("OpenAI:unlisted-private"))
        assertEquals(1_050_000, usage("OpenAI:gpt-5.4"))
        assertEquals(120_001, normal.config.maxContextWindow)
    }

    @Test
    fun subagentUsesItsOwnModelAndConversationSettings() = runTest {
        val f = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val model = "OpenAI:gpt-4o"
        val saved = MutableStateFlow(mapOf("parent" to ConversationSettings(contextWindow = 4_096)))
        every { f.settings.conversationSettings } returns saved
        every { f.settings.modelContextWindows } returns MutableStateFlow(mapOf(model to 140_001))
        coEvery { f.conversations.getConversation("child") } returns
            ChatEntity("child", "Child", parentConversationId = "parent")
        val child = f.builder.captureAdmissionSnapshot("child", "run", model)
        assertEquals(140_001, child.config.maxContextWindow)
        assertEquals(140_001, f.builder.captureContextProjectionSnapshot("child", model).config.maxContextWindow)
        saved.value += "child" to ConversationSettings(contextWindow = 32_768)
        assertEquals(32_768, f.builder.captureAdmissionSnapshot("child", "next", model).config.maxContextWindow)
        assertEquals(4_096, f.builder.captureContextProjectionSnapshot("parent", model).config.maxContextWindow)
    }

    @Test
    fun embeddedModelsUseTheirOwnConfiguredContext() {
        val config = LocalChatModelConfig(modelId = "gpt-4o", alias = "Small", nCtx = 2_048)
        assertEquals(2_048, ModelContextDefaults.resolve("Local:gpt-4o", emptyMap(), 262_144, listOf(config)))
    }
}
