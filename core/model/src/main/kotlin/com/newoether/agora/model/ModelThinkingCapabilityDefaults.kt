package com.newoether.agora.model

/**
 * Wire families that need different thinking parameters. A family is decided by the endpoint
 * protocol, never by the provider's display name.
 */
enum class ThinkingProviderFamily {
    ANTHROPIC,
    OPENAI,
    OPENAI_COMPATIBLE,
    OPENROUTER,
    DEEPSEEK,
    QWEN,
    GROQ,
    GEMINI,
    OLLAMA,
    LOCAL,
}

/**
 * Endpoint-specific defaults and model-intrinsic capability refinements.
 *
 * Source links live beside each entry. Documented model IDs are recognized across compatible
 * transports; QWEN retains its endpoint-specific semantics. Unknown IDs keep their family default.
 * Nothing here can reject a request.
 */
object ModelThinkingCapabilityDefaults {

    private val allEfforts = ThinkingLevels.effortValues

    // Anthropic: output_config.effort accepts low/medium/high/xhigh/max (no "minimal"), thinking
    // accepts enabled{budget_tokens >= 1024} / disabled / adaptive, and temperature/top_k/top_p are
    // deprecated and rejected by models released after Claude Opus 4.6.
    private val anthropic = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = listOf("low", "medium", "high", "xhigh", "max"),
        supportsThinkingBudget = true,
        minBudgetTokens = 1024,
        supportsEffortWithBudget = false,
        supportsSamplingParams = false,
    )

    // An Anthropic-protocol id with no public documentation: every option stays open. Only the
    // protocol-wide budget floor (budget_tokens >= 1024) is kept.
    private val anthropicUndocumented = ModelThinkingCapability(minBudgetTokens = 1024)

    // OpenAI: ReasoningEffort = none/minimal/low/medium/high/xhigh/max. "none" is expressed by
    // turning thinking off. No token budget parameter exists.
    private val openAi = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = allEfforts,
        supportsThinkingBudget = false,
    )
    private val gpt6Astra = openAi.copy(
        canDisableThinking = false,
        supportedEfforts = listOf("low", "medium", "high", "xhigh", "max"),
    )
    private val gpt6SolLuna = openAi.copy(
        supportedEfforts = listOf("none", "low", "medium", "high", "xhigh", "max"),
    )

    // OpenRouter: reasoning.effort accepts minimal..max plus none; reasoning.max_tokens is the
    // budget form. Per-model limits are published by GET /api/v1/models.
    private val openRouter = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = allEfforts,
        supportsThinkingBudget = true,
        supportsEffortWithBudget = false,
    )

    // DeepSeek: reasoning_effort accepts none/low/high/max; thinking.type toggles thinking.
    private val deepSeek = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = listOf("low", "high", "max"),
        supportsThinkingBudget = false,
    )

    // Qwen/DashScope hybrid models: enable_thinking toggles thinking and thinking_budget caps the
    // chain; no effort selector.
    private val qwenHybrid = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = emptyList(),
        supportsThinkingBudget = true,
        minBudgetTokens = 1,
        maxBudgetTokens = 32768,
    )

    // Qwen3.8 effort group: reasoning_effort accepts low/medium/xhigh, "none" disables thinking, and
    // reasoning_effort with thinking_budget in the same request is rejected.
    private val qwen38Effort = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = listOf("low", "medium", "xhigh"),
        supportsThinkingBudget = true,
        minBudgetTokens = 1,
        maxBudgetTokens = 32768,
        supportsEffortWithBudget = false,
    )

    // Groq: reasoning_effort accepts low/medium/high for GPT-OSS and Qwen 3.8 27B; none/default are
    // Qwen-only. No token budget parameter exists.
    private val groq = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = listOf("low", "medium", "high"),
        supportsThinkingBudget = false,
    )

    // Gemini baseline levels are MINIMAL/LOW/MEDIUM/HIGH; thinkingBudget is the budget form and 0
    // disables thinking.
    private val gemini = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = listOf("minimal", "low", "medium", "high"),
        supportsThinkingBudget = true,
        minBudgetTokens = 1,
        supportsEffortWithBudget = false,
    )

    // Ollama: think is a boolean for every served model. Thinking levels are documented for the
    // GPT-OSS family only, which takes low/medium/high.
    private val ollama = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = emptyList(),
        supportsThinkingBudget = false,
    )

    private val ollamaLevels = ollama.copy(supportedEfforts = listOf("low", "medium", "high"))

    // Unrecognized Jinja templates receive enable_thinking only.
    private val local = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = emptyList(),
        supportsThinkingBudget = false,
    )

    fun familyDefault(family: ThinkingProviderFamily): ModelThinkingCapability = when (family) {
        ThinkingProviderFamily.ANTHROPIC -> anthropic
        ThinkingProviderFamily.OPENAI -> openAi
        ThinkingProviderFamily.OPENAI_COMPATIBLE -> ModelThinkingCapability.Permissive
        ThinkingProviderFamily.OPENROUTER -> openRouter
        ThinkingProviderFamily.DEEPSEEK -> deepSeek
        ThinkingProviderFamily.QWEN -> qwenHybrid
        ThinkingProviderFamily.GROQ -> groq
        ThinkingProviderFamily.GEMINI -> gemini
        ThinkingProviderFamily.OLLAMA -> ollama
        ThinkingProviderFamily.LOCAL -> local
    }

    /**
     * Documented per-model refinements plus the owner's explicit compatible-endpoint policy.
     * Unlisted IDs keep the family default.
     */
    fun forModel(
        family: ThinkingProviderFamily,
        modelId: String,
        responsesApi: Boolean = false,
    ): ModelThinkingCapability {
        // Persistent is a Responses mode, never a value for reasoning.effort.
        if (responsesApi && family == ThinkingProviderFamily.OPENAI &&
            normalizeThinkingModelId(modelId).matchesSnapshot("gpt-6-3-astra")
        ) return gpt6Astra.copy(supportedEfforts = gpt6Astra.supportedEfforts + ThinkingLevels.Persistent)
        val model = modelId.trim().lowercase(java.util.Locale.ROOT)
        if (family == ThinkingProviderFamily.LOCAL || family == ThinkingProviderFamily.OPENAI_COMPATIBLE) {
            if (isQwen4Template(model)) return local.copy(supportedEfforts = listOf("low", "high", "xhigh"))
            if (isGlimmer15Template(model)) return local.copy(canDisableThinking = false,
                supportedEfforts = listOf("low", "medium", "high", "xhigh"))
        }
        if (family in setOf(
                ThinkingProviderFamily.OPENAI_COMPATIBLE,
                ThinkingProviderFamily.OPENROUTER,
                ThinkingProviderFamily.ANTHROPIC,
                ThinkingProviderFamily.OPENAI,
                ThinkingProviderFamily.GEMINI,
            )
        ) {
            intrinsicCapability(normalizeThinkingModelId(model))?.let { return it }
        }
        return when (family) {
            ThinkingProviderFamily.ANTHROPIC -> anthropicCapability(model)
            ThinkingProviderFamily.OPENAI -> when (model) {
                "gpt-6-astra" -> gpt6Astra
                "gpt-6-sol", "gpt-6-luna" -> gpt6SolLuna
                else -> openAi
            }
            ThinkingProviderFamily.OLLAMA -> ollamaCapability(model)
            ThinkingProviderFamily.QWEN -> qwenCapability(model)
            ThinkingProviderFamily.GROQ -> groqCapability(model)
            else -> familyDefault(family)
        }
    }

    /**
     * Shared model facts, independent of the endpoint's parameter spelling. These entries implement
     * the owner's 2026-10-26 compatibility table. Where catalogs differ, the comments identify the
     * explicit compatibility choice rather than claiming every endpoint publishes the same schema.
     */
    private fun intrinsicCapability(model: String): ModelThinkingCapability? = when {
        // Z.ai thinking reference and Ark deep-thinking reference (checked 2026-10-26):
        // https://docs.bigmodel.cn/cn/guide/capabilities/thinking
        // https://docs.volcengine.com/docs/82379/1449737
        listOf("glm-5-3", "glm-5-3-flash", "glm-5-3-flashx").any { model.matchesSnapshot(it) } ->
            deepSeek.copy(canDisableThinking = false)
        // Z.ai documents high/max as the actual GLM-5.2 levels; compatible aliases map to them.
        // https://docs.bigmodel.cn/cn/guide/capabilities/thinking
        model.matchesSnapshot("glm-5-2") -> deepSeek.copy(supportedEfforts = listOf("high", "max"))
        // Bailian OpenAI-compatible reference and Qwen's model card; effort and budget are exclusive.
        // https://help.aliyun.com/zh/model-studio/qwen-api-via-openai-chat-completions
        // https://huggingface.co/Qwen/Qwen3.8-27B
        model.matchesSnapshot("qwen3-8-2-4t-a95b") -> qwen38Effort.copy(canDisableThinking = false)
        listOf("qwen3-8-27b", "qwen3-8-flash-next", "qwen3-8-flash", "qwen3-8-omni-flash")
            .any { model.matchesSnapshot(it) } || model.startsWith("qwen3-8-max") -> qwen38Effort
        // DeepSeek's thinking reference specifies low/high/max; this also covers v4.1 snapshots.
        // https://api-docs.deepseek.com/guides/thinking_mode
        model.startsWith("deepseek-v4") -> deepSeek
        // Moonshot always-on thinking is the common setting, even where OpenRouter permits off.
        // https://platform.moonshot.cn/docs/guide/kimi-k3-quickstart
        // https://platform.moonshot.cn/docs/api/chat
        model.matchesSnapshot("kimi-k3") || model.matchesSnapshot("kimi-k3-1-pro") ->
            deepSeek.copy(canDisableThinking = false)
        // Ark's deep-thinking reference documents Seed's three effort levels and thinking toggle.
        // https://docs.volcengine.com/docs/82379/1449737
        model.startsWith("doubao-seed-2-1") || model.matchesSnapshot("doubao-seed-evolving") ->
            deepSeek.copy(supportedEfforts = listOf("low", "medium", "high"))
        // OpenRouter model reasoning metadata (checked 2026-10-26).
        // https://openrouter.ai/api/v1/models
        model.matchesSnapshot("minimax-m3-1-flash") -> gpt6Astra
        model.matchesSnapshot("minimax-m3") -> local
        // Fixed effort ranges from the OpenAI reasoning guide, including dated snapshots.
        listOf("gpt-6-1-sol", "gpt-6-2-sol", "gpt-6-2-astra", "gpt-6-3-astra")
            .any { model.matchesSnapshot(it) } -> gpt6Astra
        model.matchesSnapshot("gpt-6-1-terra") -> gpt6SolLuna
        // Claude adaptive thinking / effort references; no manual budget or sampling parameters.
        // https://platform.claude.com/docs/en/build-with-claude/thinking
        // https://platform.claude.com/docs/en/build-with-claude/effort
        listOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-fable-5-1")
            .any { model.matchesSnapshot(it) } -> anthropic.copy(
                canDisableThinking = false,
                supportsThinkingBudget = false,
            )
        listOf("claude-opus-4-7", "claude-opus-4-8", "claude-haiku-5-5",
            "claude-fable-5-2", "claude-mythos-5-1", "claude-mythos-5-2")
            .any { model.matchesSnapshot(it) } -> anthropic.copy(supportsThinkingBudget = false)
        // Gemini and Grok effort ranges / mandatory reasoning from the official model catalog.
        // https://openrouter.ai/api/v1/models
        model.matchesSnapshot("gemini-4-neon") || model.matchesSnapshot("gemini-4-hydrogen") ->
            gemini.copy(canDisableThinking = false, supportsThinkingBudget = false,
                supportedEfforts = listOf("low", "medium", "high", "xhigh"))
        model.matchesSnapshot("gemini-helium") ->
            gemini.copy(canDisableThinking = false, supportsThinkingBudget = false,
                supportedEfforts = listOf("minimal", "low", "medium", "high", "xhigh"))
        model.matchesSnapshot("gemini-4-carbon") || model.matchesSnapshot("gemini-4-argon") || model.matchesSnapshot("gemini-3-8-flash") ->
            gemini.copy(
                canDisableThinking = false,
                supportedEfforts = listOf("low", "medium", "high"),
                supportsThinkingBudget = false,
            )
        // Gemini 3 uses thinking levels. The legacy numeric budget can be rejected.
        listOf("gemini-3-pro", "gemini-3-pro-preview", "gemini-3-1-pro", "gemini-3-1-pro-preview",
            "gemini-3-flash", "gemini-3-flash-preview", "gemini-3-1-flash-lite", "gemini-3-1-flash-lite-preview",
            "gemini-3-7-flash", "gemini-3-6-flash", "gemini-3-5-flash", "gemini-3-5-flash-lite")
            .any { model.matchesSnapshot(it) } -> gemini.copy(
                canDisableThinking = false,
                supportsThinkingBudget = false,
            )
        model.matchesSnapshot("grok-4-7") || model.matchesSnapshot("grok-4-6") ->
            gpt6Astra.copy(supportedEfforts = listOf("low", "medium", "high", "xhigh"))
        model.matchesSnapshot("grok-4-5") ->
            gpt6Astra.copy(supportedEfforts = listOf("low", "medium", "high"))
        // Catalog supplies the effort range; off remains available by explicit owner policy because
        // endpoint-wide off support is unresolved. Do not invent a local request rejection.
        // https://openrouter.ai/api/v1/models
        model.matchesSnapshot("step-5-preview") || model.matchesSnapshot("step-3-7-flash") -> groq
        else -> null
    }

    /** Matches exact IDs and dated snapshots without absorbing unrelated future model variants. */
    private fun String.matchesSnapshot(base: String): Boolean = this == base ||
        (startsWith("$base-") && snapshotSuffix.matches(removePrefix("$base-")))

    private val snapshotSuffix = Regex("(?:\\d{4,8}|\\d{4}-\\d{2}-\\d{2})")

    /**
     * Claude generations differ in which thinking parameters exist at all:
     *  - 3.0/3.5 predate extended thinking and still accept temperature/top_p;
     *  - 3.7 through 4.5 take `thinking.enabled` with `budget_tokens` and no effort selector;
     *  - 4.6 adds `output_config.effort` while still accepting the sampling parameters;
     *  - later models take effort and reject temperature/top_k/top_p.
     * An id Agora has no documentation for gets every option.
     */
    private fun anthropicCapability(model: String): ModelThinkingCapability = when {
        !model.startsWith("claude") -> anthropicUndocumented

        listOf("claude-3-opus", "claude-3-sonnet", "claude-3-haiku", "claude-3-5-")
            .any { model.startsWith(it) } -> ModelThinkingCapability(
            canDisableThinking = true,
            supportedEfforts = emptyList(),
            supportsThinkingBudget = false,
            supportsSamplingParams = true,
        )

        // Checked before the dated 4.x markers so a dated 4.6 id cannot fall into the budget list.
        model.contains("4-6") || model.contains("4.6") ->
            anthropic.copy(supportsSamplingParams = true)

        listOf("claude-3-7", "-4-0", "-4-1", "-4-5", "4.0", "4.1", "4.5", "-4-2025")
            .any { model.contains(it) } -> ModelThinkingCapability(
            canDisableThinking = true,
            supportedEfforts = emptyList(),
            supportsThinkingBudget = true,
            minBudgetTokens = 1024,
            supportsEffortWithBudget = false,
            supportsSamplingParams = true,
        )

        // No public reference documents this id (for example claude-opus-5 or claude-mythos-5), so
        // every option stays available and the user decides what the endpoint accepts.
        else -> anthropicUndocumented
    }

    private fun qwenCapability(model: String): ModelThinkingCapability = when {
        // DashScope maps these to three levels and rejects both controls in one request.
        model.matchesSnapshot("qwen4-max") || model.matchesSnapshot("qwen4-35b-a3b") ->
            qwen38Effort.copy(supportedEfforts = listOf("low", "high", "xhigh"), maxBudgetTokens = null)

        // Effort group documented together in the compatible-mode reference.
        model == "qwen3.8-max" || model.startsWith("qwen3.8-max-") ||
            model == "qwen3.8-flash" || model.startsWith("qwen3.8-flash-") ||
            model == "qwen3.8-27b" || model == "qwen3.8-2.4t-a95b" -> qwen38Effort

        // glm-5.3 always thinks (enable_thinking must be true) and ignores thinking_budget;
        // reasoning_effort accepts low/high/max with max as the default.
        model.startsWith("glm-5.3") || model.startsWith("zhipu/glm-5.3") ->
            ModelThinkingCapability(
                canDisableThinking = false,
                supportedEfforts = listOf("low", "high", "max"),
                supportsThinkingBudget = false,
            )

        // DashScope ignores thinking_budget on V4.1 Flash and Kimi K3.
        model.substringAfterLast('/').let {
            it.startsWith("kimi-k3") || it.startsWith("deepseek-v4.1-flash") ||
                it.startsWith("deepseek-v4-1-flash")
        } -> deepSeek
        model.startsWith("deepseek-v4") ->
            deepSeek.copy(supportsThinkingBudget = true, maxBudgetTokens = 32768)

        // Documented thinking-only Qwen snapshots: enable_thinking cannot be false.
        model in qwenThinkingOnlyModels || model.startsWith("qwq-plus-") ->
            qwenHybrid.copy(canDisableThinking = false)

        // Qwen hybrid series (qwen-plus, qwen3.6-plus, ...): documented enable_thinking toggle
        // plus thinking_budget.
        model.startsWith("qwen") -> qwenHybrid

        // A third-party id served through DashScope with no documentation: offer every option
        // and let the user decide.
        else -> ModelThinkingCapability.Permissive
    }

    private val qwenThinkingOnlyModels = setOf(
        "qwen3.7-max-preview", "qwen3.7-max-2026-05-17", "qwen3-next-80b-a3b-thinking",
        "qwen3-235b-a22b-thinking-2507", "qwen3-30b-a3b-thinking-2507", "qwq-plus",
    )

    /** GPT-OSS is the documented Ollama family with thinking levels; every other model is boolean. */
    private fun ollamaCapability(model: String): ModelThinkingCapability {
        val bare = model.substringAfterLast('/').substringBefore(':')
        return if (bare == "gpt-oss") ollamaLevels else ollama
    }

    private fun groqCapability(model: String): ModelThinkingCapability = when {
        // GPT-OSS does not accept reasoning_effort "none"; reasoning is hidden with
        // include_reasoning=false instead of being turned off.
        model.startsWith("openai/gpt-oss") -> groq.copy(canDisableThinking = false)

        // Qwen 3.6 27B documents exactly one enabled value, "default", plus "none" to turn
        // reasoning off.
        model == "qwen/qwen3.6-27b" -> groq.copy(supportedEfforts = listOf("default"))

        // Qwen 3.8 27B documents low/medium/high plus "none".
        model == "qwen/qwen3.8-27b" -> groq

        // Undocumented id: every effort level and the off switch stay available. Groq has no
        // token-budget parameter at all, so a budget control would send nothing.
        else -> ModelThinkingCapability.Permissive.copy(supportsThinkingBudget = false)
    }
}

/** Normalize provider namespaces, catalog tags, dotted versions and Ark's dashed version IDs. */
internal fun normalizeThinkingModelId(modelId: String): String = modelId.trim()
    .lowercase(java.util.Locale.ROOT)
    .substringAfterLast('/')
    .substringBefore(':')
    .replace('.', '-')

/** Qwen template controls apply only to this generation, regardless of the serving namespace. */
fun isQwen38ModelId(modelId: String): Boolean =
    normalizeThinkingModelId(modelId).startsWith("qwen3-8-")

private fun templateId(modelId: String) = normalizeThinkingModelId(modelId).replace(' ', '-').replace('_', '-')

fun isQwen4Template(modelId: String): Boolean =
    templateId(modelId).replaceFirst("qwen-4-", "qwen4-")
        .let { it == "qwen4-35b-a3b" || it.startsWith("qwen4-35b-a3b-") }

fun isGlimmer15Template(modelId: String): Boolean =
    templateId(modelId).let { it == "muse-glimmer-1-5" || it.startsWith("muse-glimmer-1-5-") }
