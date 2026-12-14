package com.newoether.agora.data

internal data class RecommendedGguf(
    val modelId: String,
    val title: String,
    val repo: String,
    val revision: String,
    val file: String,
    val size: Long,
    val sha256: String,
    val embedding: Boolean = false,
    val license: String = "Apache-2.0",
) {
    val url get() = "https://huggingface.co/$repo/resolve/$revision/$file"
    val quantization get() = file.substringAfterLast('-').removeSuffix(".gguf")
    // Keep the recipe and immutable artifact in the saved path. A new selection
    // creates a new configuration ID, never a reinterpretation of an existing index.
    val prefix get() = (if (embedding) "embedding_" else "chat_model_") + "v1_${sha256}_"
}

internal val recommendedGgufs = listOf(
    RecommendedGguf(
        "qwen3.5-4b", "Qwen3.5 4B", "unsloth/Qwen3.5-4B-GGUF",
        "e87f176479d0855a907a41277aca2f8ee7a09523", "Qwen3.5-4B-Q4_K_M.gguf",
        2_740_937_888L, "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4",
    ),
    RecommendedGguf(
        "gemma-4-e4b-it", "Gemma 4 E4B IT", "unsloth/gemma-4-E4B-it-GGUF",
        "bfc15c382204943c3a8fff0c750b94ae2364d7a3", "gemma-4-E4B-it-Q4_K_M.gguf",
        4_977_171_584L, "85a896a047553e842f25297ee5b031d64ff30147d9c4af17b1e4b394cd1fab87",
    ),
    RecommendedGguf(
        "embeddinggemma-300m", "EmbeddingGemma 300M", "ggml-org/embeddinggemma-300M-GGUF",
        "0f741b5a6585bd53aeb15cd1372c56f2a0f65e12", "embeddinggemma-300M-Q8_0.gguf",
        333_590_944L, "b5ce9d77a3fc4b3b39ccb5643c36777911cc4eb46a66962eadfa3f5f60490d63",
        embedding = true, license = "Gemma Terms of Use",
    ),
    RecommendedGguf(
        "embeddinggemma-2", "EmbeddingGemma 2", "ggml-org/embeddinggemma-2-GGUF",
        "6ea3e3a309d12a4779cfda98b8c19800d2d5da71", "embeddinggemma-2-Q8_0.gguf",
        309_855_456L, "2188ac1deca4b77dffefd603c2776a9d76d9d74ec01841392982ebb840b09135",
        embedding = true,
    ),
    RecommendedGguf(
        "qwen3-embedding-0.6b", "Qwen3 Embedding 0.6B", "Qwen/Qwen3-Embedding-0.6B-GGUF",
        "370f27d7550e0def9b39c1f16d3fbaa13aa67728", "Qwen3-Embedding-0.6B-Q8_0.gguf",
        639_150_592L, "06507c7b42688469c4e7298b0a1e16deff06caf291cf0a5b278c308249c3e439",
        embedding = true,
    ),
)

internal fun recommendedEmbedding(path: String): RecommendedGguf? {
    val name = path.substringAfterLast('/').substringAfterLast('\\')
    return recommendedGgufs.firstOrNull { it.embedding && name.startsWith(it.prefix) }
}

internal fun embeddingInput(path: String, text: String, query: Boolean): String =
    when (recommendedEmbedding(path)?.modelId) {
        "embeddinggemma-300m", "embeddinggemma-2" -> if (query) "task: search result | query: $text" else "title: none | text: $text"
        "qwen3-embedding-0.6b" -> if (query) {
            "Instruct: Given a search query, retrieve relevant passages that answer the query\nQuery:$text"
        } else text
        else -> text
    }
