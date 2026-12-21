package com.newoether.agora.tool

import com.newoether.agora.api.ToolDefinition
import com.newoether.agora.api.ToolFunction
import com.newoether.agora.api.ToolParameters
import com.newoether.agora.api.ToolProperty
import com.newoether.agora.data.HindsightMemoryBackend
import com.newoether.agora.data.HindsightMemoryConfig
import com.newoether.agora.data.HindsightScope
import com.newoether.agora.viewmodel.GenerationContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * Hindsight long-term memory tools over the Hindsight HTTP API.
 *
 * The local file memory store keeps its own tools; this provider is an additional memory source
 * that is off until the user configures a Hindsight base URL and bank. It maps to no session tool
 * group on purpose: the settings switch is its only gate.
 */
internal class HindsightToolProvider(
    private val backend: HindsightMemoryBackend,
) : ToolProvider {
    private val json = Json { ignoreUnknownKeys = true }

    override fun definitions(ctx: GenerationContext): List<ToolDefinition> {
        if (!ctx.hindsightMemoryEnabled || !ctx.hindsightConfig().isComplete) return emptyList()
        val tools = mutableListOf(
            recallDefinition(ctx),
            retainDefinition(ctx),
            reflectDefinition(),
        )
        if (ctx.hindsightMemoryMentalModelsEnabled) {
            tools += listOf(mentalModelsDefinition(), mentalModelRefreshDefinition())
        }
        return tools
    }

    private fun recallDefinition(ctx: GenerationContext) = ToolDefinition(
        function = ToolFunction(
            name = RECALL,
            description = "Search the Hindsight long-term memory bank for facts about the user, " +
                "their preferences, history and goals. Use it before answering anything that may " +
                "depend on earlier conversations.",
            parameters = ToolParameters(
                properties = buildMap {
                    put("query", ToolProperty("string", "What to look for."))
                    put("max_tokens", ToolProperty("integer", "Optional cap on returned tokens."))
                    put(
                        "budget",
                        ToolProperty(
                            "string",
                            "Optional search depth: ${HindsightScope.BUDGETS.joinToString(", ")}. " +
                                "Defaults to ${ctx.hindsightMemoryRecallBudget}.",
                        ),
                    )
                },
                required = listOf("query"),
            ),
        )
    )

    private fun retainDefinition(ctx: GenerationContext) = ToolDefinition(
        function = ToolFunction(
            name = RETAIN,
            description = "Store a durable fact in the Hindsight long-term memory bank. Use it when the " +
                "user states a preference, decision, goal or personal fact worth remembering across " +
                "conversations. Write one self-contained statement per call.",
            parameters = ToolParameters(
                properties = buildMap {
                    put("content", ToolProperty("string", "The fact to store, in full sentences."))
                    put(
                        "context",
                        ToolProperty("string", "Optional category for the memory, e.g. 'preferences' or 'work'."),
                    )
                    put(
                        "tags",
                        ToolProperty(
                            "array",
                            "Optional tags scoping the memory, e.g. 'project:alpha'.",
                            items = ToolProperty("string", "One tag."),
                        ),
                    )
                    if (HindsightScope.globalWriteAllowed(ctx.hindsightScopingSettings())) {
                        put(
                            "scope",
                            ToolProperty(
                                "string",
                                "'${HindsightScope.SCOPE_PROJECT}' (default) or '${HindsightScope.SCOPE_GLOBAL}' " +
                                    "to store a fact that holds everywhere, not only in this project.",
                            ),
                        )
                    }
                },
                required = listOf("content"),
            ),
        )
    )

    private fun reflectDefinition() = ToolDefinition(
        function = ToolFunction(
            name = REFLECT,
            description = "Ask Hindsight to reason across everything the memory bank knows and return a " +
                "synthesized answer. Use it for questions that need judgment over many memories, not " +
                "for a single fact lookup; hindsight_recall is the cheaper lookup.",
            parameters = ToolParameters(
                properties = mapOf(
                    "query" to ToolProperty("string", "The question to reason about."),
                    "budget" to ToolProperty(
                        "string",
                        "How thoroughly to search: ${HindsightScope.BUDGETS.joinToString(", ")}. Defaults to low.",
                    ),
                ),
                required = listOf("query"),
            ),
        )
    )

    private fun mentalModelsDefinition() = ToolDefinition(
        function = ToolFunction(
            name = MENTAL_MODELS,
            description = "List the Hindsight mental models of this bank: pre-computed synthesized documents " +
                "with their current content. Use it when a question may already be answered by a curated " +
                "model instead of raw memories.",
            parameters = ToolParameters(properties = emptyMap()),
        )
    )

    private fun mentalModelRefreshDefinition() = ToolDefinition(
        function = ToolFunction(
            name = MENTAL_MODEL_REFRESH,
            description = "Queue a refresh of one Hindsight mental model. The refresh runs in the background " +
                "and re-synthesizes the model's content from the bank.",
            parameters = ToolParameters(
                properties = mapOf(
                    "id" to ToolProperty("string", "The mental model id from hindsight_mental_models."),
                    "full" to ToolProperty(
                        "boolean",
                        "Optional: true regenerates the content from scratch for this refresh only.",
                    ),
                ),
                required = listOf("id"),
            ),
        )
    )

    override fun handles(name: String): Boolean = name in NAMES

    override fun presentationMetadata(name: String, arguments: String?): ToolPresentationMetadata? =
        when (name) {
            RECALL -> ToolPresentationMetadata(displayName = "Hindsight recall")
            RETAIN -> ToolPresentationMetadata(displayName = "Hindsight retain")
            REFLECT -> ToolPresentationMetadata(displayName = "Hindsight reflect")
            MENTAL_MODELS -> ToolPresentationMetadata(displayName = "Hindsight mental models")
            MENTAL_MODEL_REFRESH -> ToolPresentationMetadata(displayName = "Hindsight mental model refresh")
            else -> null
        }

    override suspend fun execute(name: String, arguments: String, ctx: GenerationContext): String =
        executeOneShotResult(name, arguments, ctx).text

    override suspend fun executeOneShotResult(
        name: String,
        arguments: String,
        ctx: GenerationContext,
    ): ToolExecutionResult {
        val settings = ctx.hindsightScopingSettings()
        val config = HindsightMemoryConfig(
            baseUrl = settings.config.baseUrl,
            bankId = HindsightScope.effectiveBankId(settings),
            apiKey = settings.config.apiKey,
        )
        if (!ctx.hindsightMemoryEnabled || !config.isComplete) {
            return error("Hindsight memory is disabled. Enable it in Settings > Memory.")
        }
        val args = runCatching { json.parseToJsonElement(arguments.ifBlank { "{}" }) as? JsonObject }.getOrNull()
            ?: return error("Arguments must be a JSON object.")
        return when (name) {
            RECALL -> {
                val query = args.string("query")
                    ?: return error("query is required and must not be blank.")
                val maxTokens = args.integer("max_tokens")
                if (maxTokens != null && maxTokens <= 0) {
                    return error("max_tokens must be a positive integer.")
                }
                val budget = args.string("budget") ?: settings.recallBudget
                outcome(
                    backend.recall(
                        config = config,
                        query = query,
                        maxTokens = maxTokens ?: settings.recallMaxTokens,
                        budget = budget,
                        tags = HindsightScope.recallTags(settings),
                        tagsMatch = HindsightScope.recallTagsMatch(settings),
                        timeoutMillis = settings.recallTimeoutMs,
                    )
                )
            }

            RETAIN -> {
                val content = args.string("content")
                    ?: return error("content is required and must not be blank.")
                val tags = (args["tags"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) }
                    .orEmpty()
                val global = args.string("scope") == HindsightScope.SCOPE_GLOBAL
                if (global && !HindsightScope.globalWriteAllowed(settings)) {
                    return error("scope 'global' is not available: enable the global scope or pick another scoping.")
                }
                outcome(
                    backend.retain(
                        config = config,
                        content = content,
                        context = args.string("context"),
                        tags = HindsightScope.retainTags(settings, tags, global),
                        timeoutMillis = settings.retainTimeoutMs,
                    )
                )
            }

            REFLECT -> {
                val query = args.string("query")
                    ?: return error("query is required and must not be blank.")
                val budget = args.string("budget")
                if (budget != null && budget !in HindsightScope.BUDGETS) {
                    return error("budget must be one of: ${HindsightScope.BUDGETS.joinToString(", ")}.")
                }
                outcome(backend.reflect(config, query, budget, settings.reflectTimeoutMs))
            }

            MENTAL_MODELS, MENTAL_MODEL_REFRESH -> {
                if (!ctx.hindsightMemoryMentalModelsEnabled) {
                    return error("Mental models are disabled. Enable them in Settings > Memory.")
                }
                if (name == MENTAL_MODELS) {
                    val (tags, tagsMatch) = HindsightScope.mentalModelTags(settings) ?: (emptyList<String>() to null)
                    outcome(backend.listMentalModels(config, tags, tagsMatch, settings.reflectTimeoutMs))
                } else {
                    val id = args.string("id")
                        ?: return error("id is required: take it from hindsight_mental_models.")
                    outcome(backend.refreshMentalModel(config, id, args.bool("full"), settings.reflectTimeoutMs))
                }
            }

            else -> error("Unknown tool: $name")
        }
    }

    private fun outcome(result: HindsightMemoryBackend.Outcome): ToolExecutionResult = when (result) {
        is HindsightMemoryBackend.Outcome.Ok -> ToolExecutionResult(text = result.text)
        is HindsightMemoryBackend.Outcome.Unavailable ->
            ToolExecutionResult(text = result.reason, isError = true)
        is HindsightMemoryBackend.Outcome.Failed ->
            ToolExecutionResult(text = result.message, isError = true)
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.trim()?.takeIf(String::isNotEmpty)

    private fun JsonObject.integer(key: String): Int? =
        (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

    private fun JsonObject.bool(key: String): Boolean =
        (this[key] as? JsonPrimitive)?.content == "true"

    private fun error(message: String) = ToolExecutionResult(message, isError = true)

    private fun GenerationContext.hindsightConfig() = HindsightMemoryConfig(
        baseUrl = hindsightMemoryBaseUrl,
        bankId = hindsightMemoryBankId,
        apiKey = hindsightMemoryApiKey,
    )

    private fun GenerationContext.hindsightScopingSettings() = com.newoether.agora.data.HindsightMemorySettings(
        enabled = hindsightMemoryEnabled,
        config = hindsightConfig(),
        projectName = hindsightMemoryProjectName,
        scoping = hindsightMemoryScoping,
        globalScopeEnabled = hindsightMemoryGlobalScopeEnabled,
        recallBudget = hindsightMemoryRecallBudget,
        recallMaxTokens = hindsightMemoryRecallMaxTokens,
        recallTimeoutMs = hindsightMemoryRecallTimeoutMs,
        retainTimeoutMs = hindsightMemoryRetainTimeoutMs,
        reflectTimeoutMs = hindsightMemoryReflectTimeoutMs,
    )

    private companion object {
        const val RECALL = "hindsight_recall"
        const val RETAIN = "hindsight_retain"
        const val REFLECT = "hindsight_reflect"
        const val MENTAL_MODELS = "hindsight_mental_models"
        const val MENTAL_MODEL_REFRESH = "hindsight_mental_model_refresh"
        val NAMES = setOf(RECALL, RETAIN, REFLECT, MENTAL_MODELS, MENTAL_MODEL_REFRESH)
    }
}
