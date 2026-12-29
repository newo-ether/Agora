package com.newoether.agora.viewmodel

import com.newoether.agora.api.LlmProvider
import com.newoether.agora.data.CustomEndpointProtocol
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.util.Constants
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class GenerationRequestBuilderImageTest {
    @Test fun builtInGoogleUsesNativeProtocolAndRegisteredDefaultUrl() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val selected = "${Constants.PROVIDER_GOOGLE}:image-model"
        val provider = mockk<LlmProvider>()
        every { provider.defaultBaseUrl } returns "https://generativelanguage.googleapis.com"
        every { fixture.settings.images.imageGenEnabled.state } returns MutableStateFlow(true)
        every { fixture.settings.images.imageGenModel.state } returns MutableStateFlow<String?>(selected)
        every { fixture.directory.providerForModel(selected) } returns Constants.PROVIDER_GOOGLE
        val original = fixture.directory.instances
        every { fixture.directory.instances } returns original + (Constants.PROVIDER_GOOGLE to provider)

        val image = requireNotNull(fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId).context.image)

        assertEquals("google", image.imageGenProtocol)
        assertEquals("https://generativelanguage.googleapis.com", image.imageGenBaseUrl)
        assertEquals("image-model", image.imageGenModel)
    }

    @Test fun customGoogleProtocolResolvesStableIdAndFreezesSettingsForTheAdmittedRun() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val custom = CustomProviderConfig(
            name = "Image relay", protocol = CustomEndpointProtocol.GOOGLE,
            id = "custom-provider-00000000-0000-4000-8000-000000000002",
        )
        val selected = "${custom.id}:image-model"
        val providers = MutableStateFlow(listOf(custom))
        every { fixture.settings.providers.customProviders } returns providers
        every { fixture.settings.images.imageGenEnabled.state } returns MutableStateFlow(true)
        every { fixture.settings.images.imageGenModel.state } returns MutableStateFlow<String?>(selected)
        every { fixture.directory.providerForModel(selected) } returns custom.id
        every { fixture.directory.getEffectiveBaseUrl(custom.id) } returns "https://example.test/gemini"
        every { fixture.directory.activeKey(custom.id) } returns "image-key"

        val first = requireNotNull(fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId).context.image)
        providers.value = listOf(custom.copy(protocol = CustomEndpointProtocol.OPENAI))
        every { fixture.directory.getEffectiveBaseUrl(custom.id) } returns "https://example.test/v1"
        val next = requireNotNull(fixture.builder.captureAdmissionSnapshot("conversation", "next-run", fixture.modelId).context.image)

        assertEquals("google", first.imageGenProtocol)
        assertEquals("https://example.test/gemini", first.imageGenBaseUrl)
        assertEquals("image-key", first.imageGenApiKey)
        assertEquals("image-model", first.imageGenModel)
        assertEquals("openai", next.imageGenProtocol)
        assertEquals("https://example.test/v1", next.imageGenBaseUrl)
    }

    @Test fun unauthenticatedLocalServingAdapterRetainsItsConfiguredEndpoint() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val custom = CustomProviderConfig(
            name = "Local image adapter", protocol = CustomEndpointProtocol.OPENAI,
            id = "custom-provider-00000000-0000-4000-8000-000000000003",
        )
        val selected = "${custom.id}:Qwen/Qwen-Image-2.1"
        every { fixture.settings.providers.customProviders } returns MutableStateFlow(listOf(custom))
        every { fixture.settings.images.imageGenEnabled.state } returns MutableStateFlow(true)
        every { fixture.settings.images.imageGenModel.state } returns MutableStateFlow<String?>(selected)
        every { fixture.directory.providerForModel(selected) } returns custom.id
        every { fixture.directory.getEffectiveBaseUrl(custom.id) } returns "http://192.168.1.2:8000/v1"
        every { fixture.directory.activeKey(custom.id) } returns ""

        val image = requireNotNull(fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId).context.image)

        assertEquals("openai", image.imageGenProtocol)
        assertEquals("", image.imageGenApiKey)
        assertEquals("http://192.168.1.2:8000/v1", image.imageGenBaseUrl)
    }
}
