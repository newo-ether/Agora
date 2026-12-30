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
        every { fixture.settings.shell.devices } returns devices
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
        every { settings.webSearch.apiKeys } returns MutableStateFlow(mapOf("duckduckgo" to "web-key"))
        every { settings.webSearch.baseUrl } returns MutableStateFlow("https://search.test/?key=web")
        every { settings.images.imageGenEnabled.state } returns MutableStateFlow(true)
        every { settings.images.imageGenModel.state } returns MutableStateFlow(fixture.modelId)
        every { settings.images.imageTranscriptionEnabled.state } returns MutableStateFlow(true)
        every { settings.images.imageTranscriptionEnabledModels } returns MutableStateFlow(setOf(fixture.modelId))
        every { settings.images.imageTranscriptionModel.state } returns MutableStateFlow(fixture.modelId)
        every { fixture.directory.getEffectiveBaseUrl(any()) } returns "https://model.test/?key=model"

        val providerSettings = settings.providers
        val webSearch = settings.webSearch
        val preview = fixture.builder.captureContextProjectionSnapshot("conversation", fixture.modelId)
        assertTrue(preview.imageTranscriptionEnabled)
        assertEquals("", preview.config.endpoint.apiKey)
        assertNull(preview.config.endpoint.baseUrl)
        assertNull(preview.config.endpoint.userCa)
        assertEquals("", preview.context.web.apiKey)
        assertEquals("", preview.context.web.webSearchBaseUrl)
        assertNull(preview.context.history.semantic.activeEmbeddingConfig)
        val image = requireNotNull(preview.context.image)
        assertEquals("", image.imageGenApiKey)
        assertEquals("", image.imageGenBaseUrl)
        assertNull(image.imageGenUserCa)
        coVerify(exactly = 0) { fixture.providerRegistry.capture() }
        verify(exactly = 0) {
            fixture.directory.activeKey(any())
            fixture.directory.getEffectiveBaseUrl(any())
            fixture.ragManager.activeEmbeddingModel
            webSearch.apiKeys
            webSearch.baseUrl
            providerSettings.certificates
            providerSettings.connections
        }

        val run = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId)
        assertEquals("key", run.config.endpoint.apiKey)
        assertEquals("key", run.transcription.transcriptionApiKey)
        assertEquals("key", run.context.image?.imageGenApiKey)
        assertEquals("web-key", run.context.web.apiKey)
        assertEquals(embedding, run.context.history.semantic.activeEmbeddingConfig)
        assertEquals("embedded-key", run.context.history.semantic.activeEmbeddingConfig?.remoteApiKey)
    }
}
