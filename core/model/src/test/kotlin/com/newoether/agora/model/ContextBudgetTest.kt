package com.newoether.agora.model

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextBudgetTest {
    @Test
    fun legacyMessageWindowsMigrateToUsefulTokenBudgets() {
        assertEquals(20_480, ContextBudget.normalize(20))
        assertEquals(102_400, ContextBudget.normalize(100))
    }

    @Test
    fun tokenBudgetsAreFlooredAndMissingUsesNewDefault() {
        assertEquals(262_144, ContextBudget.DEFAULT_TOKENS)
        assertEquals(262_144, ContextBudget.normalize(null))
        assertEquals(262_144, ContextBudget.normalize(0))
        assertEquals(262_144, ContextBudget.normalize(-1))
        assertEquals(32_768, ContextBudget.normalize(32_768))
        assertEquals(ContextBudget.MIN_TOKENS, ContextBudget.normalize(1_000))
        // A budget above the legacy 1M fallback must survive normalization: switching back to a
        // larger model restores it, so normalization no longer clamps to the fallback ceiling.
        assertEquals(4_194_304, ContextBudget.normalize(4_194_304))
        assertEquals(Int.MAX_VALUE, ContextBudget.normalize(Int.MAX_VALUE))
    }

    @Test
    fun compactLabelsDoNotMigrateLiveLowTokenUsageAsLegacySettings() {
        assertEquals("0", ContextBudget.compactLabel(0))
        assertEquals("64", ContextBudget.compactLabel(64))
        assertEquals("1000", ContextBudget.compactLabel(1_000))
        assertEquals("1K", ContextBudget.compactLabel(1_001))
        assertEquals("1K", ContextBudget.compactLabel(1_023))
        assertEquals("1K", ContextBudget.compactLabel(1_024))
        assertEquals("1.5K", ContextBudget.compactLabel(1_536))
        assertEquals("4K", ContextBudget.compactLabel(4_096))
        assertEquals("256K", ContextBudget.compactLabel(ContextBudget.DEFAULT_TOKENS))
        assertEquals("1M", ContextBudget.compactLabel(1_048_576))
    }

    @Test
    fun compactLabelsFormatValuesAboveTheLegacyCeiling() {
        assertEquals("1.5M", ContextBudget.compactLabel(1_572_864))
        assertEquals("2M", ContextBudget.compactLabel(2_097_152))
        assertEquals("2.5M", ContextBudget.compactLabel(2_621_440))
        assertEquals("4M", ContextBudget.compactLabel(4_194_304))
        // 272K is a real non-power-of-two provider window (272 * 1024).
        assertEquals("272K", ContextBudget.compactLabel(278_528))
    }

    @Test
    fun automaticBudgetAdoptsTheModelNativeWindowWhenMetadataIsKnown() {
        assertEquals(278_528, ContextBudget.effectiveTokens(null, 278_528))
        assertEquals(1_048_576, ContextBudget.effectiveTokens(null, 1_048_576))
        assertEquals(2_097_152, ContextBudget.effectiveTokens(null, 2_097_152))
        assertEquals(4_194_304, ContextBudget.effectiveTokens(null, 4_194_304))
    }

    @Test
    fun manualBudgetBelowTheNativeMaximumIsRespected() {
        assertEquals(524_288, ContextBudget.effectiveTokens(524_288, 4_194_304))
        assertEquals(1_048_576, ContextBudget.effectiveTokens(1_048_576, 4_194_304))
        assertEquals(262_144, ContextBudget.effectiveTokens(262_144, 278_528))
    }

    @Test
    fun manualBudgetAboveTheNativeMaximumIsClampedToTheModel() {
        assertEquals(278_528, ContextBudget.effectiveTokens(1_048_576, 278_528))
        assertEquals(1_048_576, ContextBudget.effectiveTokens(2_097_152, 1_048_576))
        assertEquals(4_194_304, ContextBudget.effectiveTokens(Int.MAX_VALUE, 4_194_304))
    }

    @Test
    fun unknownModelMetadataPreservesTheLegacyFallbackCeiling() {
        // Explicit budgets stay useful on unknown models, still capped by the legacy ceiling.
        assertEquals(524_288, ContextBudget.effectiveTokens(524_288, null))
        assertEquals(ContextBudget.MAX_TOKENS, ContextBudget.effectiveTokens(2_097_152, null))
        // No budget configured and no metadata: the shared default, unchanged.
        assertEquals(ContextBudget.DEFAULT_TOKENS, ContextBudget.effectiveTokens(null, null))
    }

    @Test
    fun nativeWindowWinsEvenBelowTheMinimumSelectableBudget() {
        assertEquals(2_048, ContextBudget.effectiveTokens(ContextBudget.MIN_TOKENS, 2_048))
        assertEquals(2_048, ContextBudget.effectiveTokens(null, 2_048))
        assertEquals(1, ContextBudget.effectiveTokens(1_048_576, 1))
    }

    @Test
    fun legacyAndNonsensicalStoredBudgetsAreHandledInsideEffectiveResolution() {
        // Legacy logical-message windows migrate at the effective boundary too.
        assertEquals(20_480, ContextBudget.effectiveTokens(20, 4_194_304))
        // Zero/negative budgets are treated as unset, so an automatic budget follows the model.
        assertEquals(1_048_576, ContextBudget.effectiveTokens(0, 1_048_576))
        assertEquals(ContextBudget.DEFAULT_TOKENS, ContextBudget.effectiveTokens(-5, null))
    }

    @Test
    fun unknownWindowKeepsTheFullLegacyPresetList() {
        assertArrayEquals(ContextBudget.PRESETS, ContextBudget.presetsFor(null))
        assertArrayEquals(ContextBudget.PRESETS, ContextBudget.presetsFor(0))
        assertArrayEquals(ContextBudget.PRESETS, ContextBudget.presetsFor(-1))
    }

    @Test
    fun presetsCapAtTheModelNativeWindowAndIncludeItsExactMaximum() {
        // 1M is already a preset: nothing appended, list unchanged.
        assertArrayEquals(ContextBudget.PRESETS, ContextBudget.presetsFor(1_048_576))
        // 272K: 256K stays, the exact 272K maximum is selectable, nothing above it.
        val small = ContextBudget.presetsFor(278_528)
        assertArrayEquals(
            intArrayOf(4_096, 8_192, 16_384, 32_768, 65_536, 131_072, 262_144, 278_528),
            small,
        )
        assertEquals(278_528, small.last())
        // 4M model: every legacy preset plus the exact 4M maximum.
        val large = ContextBudget.presetsFor(4_194_304)
        assertArrayEquals(ContextBudget.PRESETS + 4_194_304, large)
        assertEquals(4_194_304, large.last())
        // 2M model likewise.
        val medium = ContextBudget.presetsFor(2_097_152)
        assertEquals(2_097_152, medium.last())
        assertTrue(medium.none { it > 2_097_152 })
    }

    @Test
    fun presetsForTinyWindowsCollapseToTheExactNativeValue() {
        assertArrayEquals(intArrayOf(2_048), ContextBudget.presetsFor(2_048))
    }
}
