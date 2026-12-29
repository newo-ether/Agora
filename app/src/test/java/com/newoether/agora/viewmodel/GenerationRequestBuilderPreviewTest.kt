package com.newoether.agora.viewmodel

import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.EmbeddingModelConfig
import com.newoether.agora.data.EmbeddingModelType
import com.newoether.agora.data.ShellDeviceConfig
import com.newoether.agora.tool.ShellToolDefinitions
import com.newoether.agora.tool.shellServerNames
import com.newoether.agora.util.Constants
import io.mockk.coVerify
import io.mockk.every
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationRequestBuilderPreviewTest {
    @Test fun catalogHasTheSameShellSchemasWithoutExecutionTargetsOrALiveCallback() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val api = ShellDeviceConfig(id = "one", name = "api", apiKey = "api-secret")
        val ssh = ShellDeviceConfig(id = "two", name = "ssh", type = "ssh", sshPrivateKey = "private-key")
        val duplicate = api.copy(id = "duplicate", name = "ambiguous")
        val devices = MutableStateFlow(listOf(
            api, ssh, duplicate, duplicate.copy(enabled = false), api.copy(id = "off", enabled = false),
        ))
        every { fixture.settings.shellDevices } returns devices
        val preview = fixture.builder.captureContextProjectionSnapshot(
            "conversation", fixture.modelId, conversationSettingsOverride = ConversationSettings(shellEnabled = false),
        ).context.shell
        assertTrue(ShellToolDefinitions.build(ShellToolAccess(preview)).isEmpty())
        val catalog = ShellToolAccess(preview.copy(shellEnabled = true))
        val admitted = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId).context.shellAccess

        assertTrue(catalog.enabledShellDevices.isEmpty())
        assertEquals(listOf(api, ssh), admitted.enabledShellDevices)
        assertEquals(listOf("Local Sandbox", "api", "ssh"), shellServerNames(catalog))
        assertEquals(listOf("Local Sandbox", "api"), shellServerNames(catalog, standardOnly = true))
        assertEquals(ShellToolDefinitions.build(admitted), ShellToolDefinitions.build(catalog))
        assertEquals(ShellToolDefinitions.buildMinimal(admitted), ShellToolDefinitions.buildMinimal(catalog))
        devices.value = emptyList()
        assertEquals(listOf("Local Sandbox"), shellServerNames(admitted))
        assertEquals(listOf("Local Sandbox", "api", "ssh"), shellServerNames(catalog))
    }

    @Test fun previewDoesNotResolveOrRetainProviderSearchOrImageCredentials() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val settings = fixture.settings
        val embedding = EmbeddingModelConfig("id", "embedding", EmbeddingModelType.REMOTE, remoteApiKey = "embedded-key")
        every { fixture.ragManager.activeEmbeddingModel } returns MutableStateFlow(embedding)
        every { fixture.ragManager.resolveEmbeddingApiKey() } returns "resolved-key"
        every { settings.webSearchApiKeys } returns MutableStateFlow(mapOf("duckduckgo" to "web-key"))
        every { settings.webSearch.webSearchBaseUrl.state } returns MutableStateFlow("https://search.test/?key=web")
        every { settings.images.imageGenEnabled.state } returns MutableStateFlow(true)
        every { settings.images.imageGenModel.state } returns MutableStateFlow(fixture.modelId)
        every { settings.images.imageTranscriptionEnabled.state } returns MutableStateFlow(true)
        every { settings.images.imageTranscriptionEnabledModels } returns MutableStateFlow(setOf(fixture.modelId))
        every { settings.images.imageTranscriptionModel.state } returns MutableStateFlow(fixture.modelId)
        every { fixture.providerRegistry.getEffectiveBaseUrl(any()) } returns "https://model.test/?key=model"

        val preview = fixture.builder.captureContextProjectionSnapshot("conversation", fixture.modelId)
        assertTrue(preview.imageTranscriptionEnabled)
        assertEquals("", preview.config.apiKey)
        assertNull(preview.config.baseUrl)
        assertNull(preview.config.userCa)
        assertEquals("", preview.context.web.apiKey)
        assertEquals("", preview.context.web.webSearchBaseUrl)
        assertNull(preview.context.history.semantic.activeEmbeddingConfig)
        assertEquals("", preview.context.history.semantic.embeddingApiKey)
        val image = requireNotNull(preview.context.image)
        assertEquals("", image.imageGenApiKey)
        assertEquals("", image.imageGenBaseUrl)
        assertNull(image.imageGenUserCa)
        coVerify(exactly = 0) { settings.awaitActiveKey(any()) }
        verify(exactly = 0) {
            settings.resolveActiveKey(any())
            fixture.providerRegistry.getEffectiveBaseUrl(any())
            fixture.ragManager.resolveEmbeddingApiKey()
            settings.webSearchApiKeys
            settings.providerCertificates
        }

        val run = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId)
        assertEquals("key", run.config.apiKey)
        assertEquals("key", run.transcription.transcriptionApiKey)
        assertEquals("key", run.context.image?.imageGenApiKey)
        assertEquals("web-key", run.context.web.apiKey)
        assertEquals(embedding, run.context.history.semantic.activeEmbeddingConfig)
        assertEquals("resolved-key", run.context.history.semantic.embeddingApiKey)
    }
}
