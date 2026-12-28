package com.newoether.agora.data

import com.newoether.agora.model.ContextBudget
import com.newoether.agora.model.ModelId
import com.newoether.agora.model.apiModelName
import com.newoether.agora.util.Constants
import java.util.concurrent.ConcurrentHashMap

/** User-authored model settings are keyed by stable provider ID and exact API name, never alias. */
internal object ModelContextDefaults {
    // The lower bound also keeps new values out of the old 1..100 message-count range.
    val validTokens = 128..100_000_000

    fun automatic(id: ModelId): Int? {
        if (id.providerName == Constants.PROVIDER_LOCAL) return null
        val name = id.apiModelName.trim().lowercase()
        if (name.isEmpty() || '|' in name) return null
        val provider = when (id.providerName) {
            Constants.PROVIDER_OPEN_ROUTER -> "openrouter"
            Constants.PROVIDER_OPENCODE_GO -> "opencode-go"
            Constants.PROVIDER_OPENCODE_ACCOUNT -> "opencode"
            Constants.PROVIDER_QWEN -> "alibaba"
            Constants.PROVIDER_DEEPSEEK_ACCOUNT -> "deepseek"
            else -> id.providerName.lowercase()
        }
        // A routed model or variant can have its own window. Only after attempting the
        // complete ID do we apply the same path and variant rules as alias inference.
        val variants = listOf(name, name.substringAfterLast('/')).distinct()
        for (variant in variants) {
            lookup(provider, variant)?.let { return it }
            val plain = variant.replace(omittedAliasVariantSuffix, "")
            if (plain != variant) lookup(provider, plain)?.let { return it }
        }
        return null
    }

    fun resolve(
        modelId: String,
        overrides: Map<String, Int>,
        global: Int,
        localModels: List<LocalChatModelConfig> = emptyList(),
    ): Int {
        val id = ModelId.parse(modelId)
        if (id.providerName == Constants.PROVIDER_LOCAL) {
            // Embedded models already have an explicit, device-local nCtx editor.
            return localModels.find { it.modelId == id.modelName }?.nCtx?.takeIf { it > 0 }
                ?: ContextBudget.normalize(global)
        }
        return (overrides[id.prefixed] ?: overrides[modelId])?.takeIf { it in validTokens }
            ?: automatic(id)
            ?: ContextBudget.normalize(global)
    }

    private fun lookup(provider: String, name: String): Int? {
        if (name.isEmpty()) return null
        return group("providers")["$provider|$name"] ?: group(bucket(name))[name]
    }

    // Only the selected model's small group is decoded, including on a cold start.
    // Keep these resource names in sync with scripts/model_context.py.
    private val indexes = ConcurrentHashMap<String, Map<String, Int>>()

    private fun bucket(name: String) = when {
        name.startsWith("anthropic/") -> "anthropic"
        name.startsWith("glm-") -> "glm"
        name.startsWith("azure/") -> "azure"
        name.startsWith("bedrock_converse/") -> "bedrock_converse"
        name.startsWith("bedrock_mantle/") -> "bedrock_mantle"
        name.startsWith("google/") -> "google"
        name.startsWith("gpt-") -> "gpt"
        name.startsWith("gemini-") -> "gemini"
        name.startsWith("deepseek-") -> "deepseek"
        name.first() in 'a'..'z' -> name.first().toString()
        else -> "other"
    }

    private fun group(name: String): Map<String, Int> = indexes.computeIfAbsent(name) {
        javaClass.getResourceAsStream("/agora/context/$name.tsv")?.bufferedReader()?.useLines { rows ->
            buildMap {
                rows.forEach { row ->
                    val size = row.substringAfter('\t', "").toIntOrNull()
                    if (size != null && size in validTokens) put(row.substringBefore('\t'), size)
                }
            }
        } ?: emptyMap()
    }
}
