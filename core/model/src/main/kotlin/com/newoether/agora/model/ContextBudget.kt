package com.newoether.agora.model

/** Shared storage/UI bounds for the provider-visible conversation token budget. */
object ContextBudget {
    const val DEFAULT_TOKENS = 262_144
    const val MIN_TOKENS = 4_096

    /**
     * Fallback ceiling used only while the selected model's native context window is unknown.
     * A model with reliable provider-reported context metadata is never clamped to this value;
     * its own native window defines the maximum effective budget instead.
     */
    const val MAX_TOKENS = 1_048_576

    val PRESETS = intArrayOf(
        4_096,
        8_192,
        16_384,
        32_768,
        65_536,
        131_072,
        262_144,
        524_288,
        1_048_576,
    )

    /**
     * Values up to 100 are legacy logical-message windows from pre-token-budget builds. Convert
     * them once at read/use boundaries so old settings remain useful instead of becoming a
     * nonsensical 20-token context.
     *
     * There is deliberately no upper clamp: a stored budget above [MAX_TOKENS] is legal for a
     * model whose native context window is larger, and switching back to that model must restore
     * it. Model-relative clamping happens in [effectiveTokens], where the selected model is known.
     */
    fun normalize(value: Int?): Int {
        if (value == null || value <= 0) return DEFAULT_TOKENS
        val migrated = if (value <= 100) value * 1_024 else value
        return migrated.coerceAtLeast(MIN_TOKENS)
    }

    /**
     * Effective provider-visible budget for one selected model.
     *
     * [userBudget] is the stored user preference; `null` (or a nonsensical value) means the user
     * never configured a budget, so the model's native window is adopted as-is. [nativeWindow]
     * is provider-reported model metadata; `null` keeps the legacy fallback exactly as it was
     * before per-model metadata existed: an explicitly configured budget capped at [MAX_TOKENS],
     * or [DEFAULT_TOKENS] when no budget was configured.
     *
     * A model's native window always wins — even when it is below [MIN_TOKENS], which is a UI
     * selection floor, not a claim about what a model can actually hold.
     */
    fun effectiveTokens(userBudget: Int?, nativeWindow: Int?): Int {
        val native = nativeWindow?.takeIf { it > 0 }
        val user = userBudget
            ?.takeIf { it > 0 }
            ?.let { if (it <= 100) it * 1_024 else it }
            ?.coerceAtLeast(MIN_TOKENS)
        return when {
            native == null && user == null -> DEFAULT_TOKENS
            native == null -> user!!.coerceAtMost(MAX_TOKENS)
            else -> minOf(user ?: native, native).coerceAtLeast(1)
        }
    }

    /**
     * Slider/preset values for one selected model: every standard preset that fits inside the
     * model's native window, plus the exact native maximum when it is not already a preset, so
     * non-power-of-two windows (for example 272K) stay selectable. Unknown windows keep the
     * full legacy list.
     */
    fun presetsFor(nativeWindow: Int?): IntArray {
        val native = nativeWindow?.takeIf { it > 0 } ?: return PRESETS
        if (native < MIN_TOKENS) return intArrayOf(native)
        val fitting = PRESETS.filter { it <= native }
        if (fitting.lastOrNull() == native) return fitting.toIntArray()
        return (fitting + native).toIntArray()
    }

    fun compactLabel(tokens: Int): String {
        // This formats both configured budgets and live occupancy. Live estimates can legally be
        // below 101 tokens, so applying legacy-setting migration here would turn an empty context
        // into "32K" and a 64-token context into "64K".
        val normalized = tokens.coerceAtLeast(0)
        return when {
            normalized >= 1_048_576 -> compactUnitLabel(normalized, 1_048_576, "M")
            normalized > 1_000 -> compactUnitLabel(normalized, 1_024, "K")
            else -> normalized.toString()
        }
    }

    private fun compactUnitLabel(tokens: Int, unit: Int, suffix: String): String {
        val tenths = ((tokens.toLong() * 10L + unit / 2L) / unit).toInt()
        return if (tenths % 10 == 0) {
            "${tenths / 10}$suffix"
        } else {
            "${tenths / 10}.${tenths % 10}$suffix"
        }
    }
}
