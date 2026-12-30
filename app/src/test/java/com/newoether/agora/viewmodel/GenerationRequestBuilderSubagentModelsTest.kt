package com.newoether.agora.viewmodel

import com.newoether.agora.tool.SubagentToolProvider
import com.newoether.agora.util.Constants
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class GenerationRequestBuilderSubagentModelsTest {
    @Test fun configuredCandidatesAndRecommendationAreFrozenSeparatelyFromAllEnabledModels() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val enabled = MutableStateFlow(setOf("Z:last", fixture.modelId, "A:first"))
        val configured = MutableStateFlow<Set<String>?>(setOf("Z:last", "A:first", "Disabled:model"))
        val recommendation = MutableStateFlow<String?>("Z:last")
        every { fixture.settings.models.enabled } returns enabled
        every { fixture.settings.models.subagentEnabled } returns configured
        every { fixture.settings.models.subagentRecommended } returns recommendation
        val admitted = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId)
        val projected = fixture.builder.captureContextProjectionSnapshot("conversation", fixture.modelId)
        for (context in listOf(admitted.context, projected.context)) {
            assertEquals(listOf("A:first", "Z:last"), context.actions.subagents.subagentModelIds)
            assertEquals("Z:last", context.actions.subagents.subagentRecommendedModel)
            val description = SubagentToolProvider(mockk()).definitionsFor(context).first().function.description
            assertFalse(description.contains(fixture.modelId))
            assertFalse(description.contains("Disabled:model"))
            assertTrue(description.contains("Recommended model ID"))
        }
        configured.value = emptySet()
        recommendation.value = null
        enabled.value = setOf(fixture.modelId)
        assertEquals(listOf("A:first", "Z:last"), admitted.context.actions.subagents.subagentModelIds)
        assertEquals("Z:last", projected.context.actions.subagents.subagentRecommendedModel)
        val next = fixture.builder.captureAdmissionSnapshot("conversation", "next-run", fixture.modelId)
        assertEquals(emptyList<String>(), next.context.actions.subagents.subagentModelIds)
        assertNull(next.context.actions.subagents.subagentRecommendedModel)
    }

    @Test fun unsetAndEmptyNeverInheritEnabledModelsAndInvalidateRecommendation() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val configured = MutableStateFlow<Set<String>?>(null)
        val recommendation = MutableStateFlow<String?>(fixture.modelId)
        every { fixture.settings.models.subagentEnabled } returns configured
        every { fixture.settings.models.subagentRecommended } returns recommendation
        val unconfigured = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId)
        val unconfiguredProjection = fixture.builder.captureContextProjectionSnapshot("conversation", fixture.modelId)
        for (context in listOf(unconfigured.context, unconfiguredProjection.context)) {
            assertEquals(emptyList<String>(), context.actions.subagents.subagentModelIds)
            assertNull(context.actions.subagents.subagentRecommendedModel)
        }
        configured.value = emptySet()
        val empty = fixture.builder.captureContextProjectionSnapshot("conversation", fixture.modelId)
        assertEquals(emptyList<String>(), empty.context.actions.subagents.subagentModelIds)
        assertNull(empty.context.actions.subagents.subagentRecommendedModel)
        configured.value = setOf(fixture.modelId)
        recommendation.value = "Disabled:model"
        val invalid = fixture.builder.captureAdmissionSnapshot("conversation", "invalid", fixture.modelId)
        assertEquals(listOf(fixture.modelId), invalid.context.actions.subagents.subagentModelIds)
        assertNull(invalid.context.actions.subagents.subagentRecommendedModel)
        assertTrue(invalid.context.actions.subagents.subagentToolsEnabled)
    }

    @Test
    fun admittedSubagentIdsAreCompleteSortedAndFrozenAtAdmission() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val models = MutableStateFlow(setOf("Z:last", fixture.modelId, "A:first"))
        every { fixture.settings.models.enabled } returns models
        every { fixture.settings.models.subagentEnabled } returns MutableStateFlow(models.value)
        val admitted = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId)
        models.value = emptySet()
        assertEquals(listOf("A:first", fixture.modelId, "Z:last"), admitted.context.actions.subagents.subagentModelIds)
        assertTrue(admitted.context.actions.subagents.subagentToolsEnabled)
    }
}
