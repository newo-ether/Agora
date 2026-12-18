package com.newoether.agora.tool

import com.newoether.agora.api.ToolDefinition
import com.newoether.agora.api.ToolFunction
import com.newoether.agora.api.ToolParameters
import com.newoether.agora.api.ToolProperty
import com.newoether.agora.data.HindsightMemoryBackend
import com.newoether.agora.data.HindsightMemoryConfig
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
        return listOf(
            ToolDefinition(
                function = ToolFunction(
                    name = RECALL,
                    description = "Search the Hindsight long-term memory bank for facts about the user, " +
                        "their preferences, history and goals. Use it before answering anything that may " +
                        "depend on earlier conversations.",
                    parameters = ToolParameters(
                        properties = mapOf(
                            "query" to ToolProperty("string", "What to look for."),
                            "max_tokens" to ToolProperty(
                                "integer",
                                "Optional cap on the tokens returned; the most relevant facts are kept.",
                            ),
                        ),
                        required = listOf("query"),
                    ),
                )
            ),
            ToolDefinition(
                function = ToolFunction(
                    name = RETAIN,
                    description = "Store a durable fact in the Hindsight long-term memory bank. Use it when the " +
                        "user states a preference, decision, goal or personal fact worth remembering across " +
                        "conversations. Write one self-contained statement per call.",
                    parameters = ToolParameters(
                        properties = mapOf(
                            "content" to ToolProperty("string", "The fact to store, in full sentences."),
                            "context" to ToolProperty(
                                "string",
                                "Optional category for the memory, e.g. 'preferences' or 'work'.",
                            ),
                            "tags" to ToolProperty(
                                "array",
                                "Optional tags scoping the memory, e.g. 'project:alpha'.",
                                items = ToolProperty("string", "One tag."),
                            ),
                        ),
                        required = listOf("content"),
                    ),
                )
            ),
            ToolDefinition(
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
                                "How thoroughly to search: low, mid or high. Defaults to low.",
                            ),
                        ),
                        required = listOf("query"),
                    ),
                )
            ),
        )
    }

    override fun handles(name: String): Boolean = name in NAMES

    override fun presentationMetadata(name: String, arguments: String?): ToolPresentationMetadata? =
        when (name) {
            RECALL -> ToolPresentationMetadata(displayName = "Hindsight recall")
            RETAIN -> ToolPresentationMetadata(displayName = "Hindsight retain")
            REFLECT -> ToolPresentationMetadata(displayName = "Hindsight reflect")
            else -> null
        }

    override suspend fun execute(name: String, arguments: String, ctx: GenerationContext): String =
        executeOneShotResult(name, arguments, ctx).text

    override suspend fun executeOneShotResult(
        name: String,
        arguments: String,
        ctx: GenerationContext,
    ): ToolExecutionResult {
        val config = ctx.hindsightConfig()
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
                outcome(backend.recall(config, query, maxTokens))
            }

            RETAIN -> {
                val content = args.string("content")
                    ?: return error("content is required and must not be blank.")
                val tags = (args["tags"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) }
                    .orEmpty()
                outcome(backend.retain(config, content, args.string("context"), tags))
            }

            REFLECT -> {
                val query = args.string("query")
                    ?: return error("query is required and must not be blank.")
                val budget = args.string("budget")
                if (budget != null && budget !in BUDGETS) {
                    return error("budget must be one of: ${BUDGETS.joinToString(", ")}.")
                }
                outcome(backend.reflect(config, query, budget))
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

    private fun GenerationContext.hindsightConfig() = HindsightMemoryConfig(
        baseUrl = hindsightMemoryBaseUrl,
        bankId = hindsightMemoryBankId,
        apiKey = hindsightMemoryApiKey,
    )

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.trim()?.takeIf(String::isNotEmpty)

    private fun JsonObject.integer(key: String): Int? =
        (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

    private fun error(message: String) = ToolExecutionResult(message, isError = true)

    private companion object {
        const val RECALL = "hindsight_recall"
        const val RETAIN = "hindsight_retain"
        const val REFLECT = "hindsight_reflect"
        val NAMES = setOf(RECALL, RETAIN, REFLECT)
        val BUDGETS = setOf("low", "mid", "high")
    }
}
