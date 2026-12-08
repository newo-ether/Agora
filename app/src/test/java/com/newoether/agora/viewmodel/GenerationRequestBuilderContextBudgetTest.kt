package com.newoether.agora.viewmodel

import com.newoether.agora.util.Constants
import io.mockk.every
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Run admission freezes the effective context budget from the stored user preference and the
 * selected model's native window; the stored preference itself is never rewritten, so switching
 * models restores it.
 */
class GenerationRequestBuilderContextBudgetTest {
    @Test
    fun admissionFreezesTheEffectiveBudgetFromStoredPreferenceAndModelMetadata() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        // A stored 2M budget against a 272K model: the model's native window wins, and the
        // stored preference itself stays untouched so the larger model restores it later.
        every { fixture.settings.contextBudgetSetting } returns MutableStateFlow(2_097_152)
        every { fixture.providerRegistry.contextWindowForModel(fixture.modelId) } returns 278_528
        val snapshot = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId)
        assertEquals(278_528, snapshot.config.maxContextWindow)
        assertEquals(2_097_152, fixture.settings.contextBudgetSetting.value)

        // Unknown metadata keeps the stored budget, capped by the legacy fallback ceiling.
        every { fixture.providerRegistry.contextWindowForModel(fixture.modelId) } returns null
        val unknown = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId)
        assertEquals(1_048_576, unknown.config.maxContextWindow)

        // An unset budget follows the model's native window, including non-power-of-two values.
        every { fixture.settings.contextBudgetSetting } returns MutableStateFlow(null)
        every { fixture.providerRegistry.contextWindowForModel(fixture.modelId) } returns 278_528
        val automatic = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId)
        assertEquals(278_528, automatic.config.maxContextWindow)
    }
}
