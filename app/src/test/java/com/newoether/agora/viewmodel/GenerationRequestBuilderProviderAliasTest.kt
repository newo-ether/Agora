package com.newoether.agora.viewmodel

import android.content.Context
import com.newoether.agora.R
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.MemoryManager
import com.newoether.agora.data.SkillManager
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.SettingsRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationRequestBuilderProviderAliasTest {
    @Test
    fun `missing custom provider credentials show alias instead of stable id`() {
        val providerId = "custom-provider-00000000-0000-4000-8000-000000000001"
        val providerAlias = "Relay X"
        val modelId = "$providerId:model"
        val settings = mockk<SettingsRepository>()
        val providerRegistry = mockk<ProviderRegistry>()
        val appContext = mockk<Context>()
        val snackbars = mutableListOf<String>()

        every { settings.resolveActiveKey(providerId) } returns null
        every { settings.customProviders } returns MutableStateFlow(
            listOf(CustomProviderConfig(name = providerAlias, id = providerId))
        )
        every { providerRegistry.providerForModel(modelId) } returns providerId
        every { providerRegistry.isConfigured(providerId, "") } returns false
        every {
            appContext.getString(R.string.no_api_key_for_provider, providerAlias)
        } returns "No credentials configured for $providerAlias."

        val builder = GenerationRequestBuilder(
            settings = settings,
            convRepo = mockk<ConversationRepository>(),
            memoryManager = mockk<MemoryManager>(),
            skillManager = mockk<SkillManager>(),
            providerRegistry = providerRegistry,
            ragManager = mockk<RagManager>(),
            appContext = appContext,
        )

        assertNull(builder.resolveProviderKey(modelId, snackbars::add))
        assertEquals(1, snackbars.size)
        assertTrue(snackbars.single().contains(providerAlias))
        assertFalse(snackbars.single().contains(providerId))
    }
}
