package com.newoether.agora.data

internal enum class GgufSource(val host: String, val label: String = host) {
    HUGGING_FACE("huggingface.co", "Hugging Face"),
    HF_MIRROR_NET("hf-mirror.net"),
    SUFY("hf-cdn.sufy.com"),
    HF_MIRROR_BETA("beta.hf-mirror.com"),
}

internal data class VisionProjector(val file: String, val size: Long, val sha256: String)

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
    val projector: VisionProjector? = null,
) {
    fun url(source: GgufSource) = "https://${source.host}/$repo/resolve/$revision/$file"
    val quantization get() = file.substringAfterLast('-').removeSuffix(".gguf")
    // Keep the recipe and immutable artifact in the saved path. A new selection
    // creates a new configuration ID, never a reinterpretation of an existing index.
    val prefix get() = when {
        embedding -> "embedding_"
        file.startsWith("mmproj-") -> "mmproj_"
        else -> "chat_model_"
    } + "v1_${sha256}_"

    fun projectorFile(): RecommendedGguf? = projector?.let {
        copy(file = it.file, size = it.size, sha256 = it.sha256, projector = null)
    }
}

internal val recommendedGgufs = listOf(
    RecommendedGguf(
        "qwen3.5-0.8b", "Qwen3.5 0.8B", "unsloth/Qwen3.5-0.8B-GGUF",
        "6ab461498e2023f6e3c1baea90a8f0fe38ab64d0", "Qwen3.5-0.8B-Q4_K_M.gguf",
        532_517_120L, "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517",
        projector = VisionProjector(
            "mmproj-F16.gguf", 204_987_232L,
            "56e4c6cfe73b0c82e3e82bc518d7591997e61d81f723fc41a586f4fa69ea2453",
        ),
    ),
    RecommendedGguf(
        "qwen3.5-2b", "Qwen3.5 2B", "unsloth/Qwen3.5-2B-GGUF",
        "f6d5376be1edb4d416d56da11e5397a961aca8ae", "Qwen3.5-2B-Q4_K_M.gguf",
        1_280_835_840L, "aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223",
        projector = VisionProjector(
            "mmproj-F16.gguf", 668_227_264L,
            "7035e9cb8d7c6a9681d07eef9a364783e86ea4cd73faab2eabb4f43a101830c7",
        ),
    ),
    RecommendedGguf(
        "qwen3.5-4b", "Qwen3.5 4B", "unsloth/Qwen3.5-4B-GGUF",
        "e87f176479d0855a907a41277aca2f8ee7a09523", "Qwen3.5-4B-Q4_K_M.gguf",
        2_740_937_888L, "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4",
        projector = VisionProjector(
            "mmproj-F16.gguf", 672_423_616L,
            "cd88edcf8d031894960bb0c9c5b9b7e1fea6ebee02b9f7ce925a00d12891f864",
        ),
    ),
    RecommendedGguf(
        "gemma-4-e2b-it", "Gemma 4 E2B IT", "unsloth/gemma-4-E2B-it-GGUF",
        "0314792d7f1f7e229411f620751375812bb9faf2", "gemma-4-E2B-it-Q4_K_M.gguf",
        3_106_738_272L, "740185b21d22ceb83a11c3aa62ad5842ef32c70f6096d756bbee85a1e4ec34b8",
        projector = VisionProjector(
            "mmproj-F16.gguf", 985_654_080L,
            "140be8d7849741f88c50757d529b84373ee8e27052cc2236855b537f4a8215fa",
        ),
    ),
    RecommendedGguf(
        "gemma-4-e4b-it", "Gemma 4 E4B IT", "unsloth/gemma-4-E4B-it-GGUF",
        "bfc15c382204943c3a8fff0c750b94ae2364d7a3", "gemma-4-E4B-it-Q4_K_M.gguf",
        4_977_171_584L, "85a896a047553e842f25297ee5b031d64ff30147d9c4af17b1e4b394cd1fab87",
        projector = VisionProjector(
            "mmproj-F16.gguf", 990_372_672L,
            "ddf46c21d7078e95338cfc22306b19b276a29a5ad089023449dd54d4b6170a51",
        ),
    ),
    RecommendedGguf(
        "minicpm5-1b", "MiniCPM5 1B", "openbmb/MiniCPM5-1B-GGUF",
        "5385560dd3e232bcc3577fd9442c332cad2facbd", "MiniCPM5-1B-Q4_K_M.gguf",
        688_065_920L, "81b64d05a23b17b34c475f42b3e72fbde62d4b92cc34541f7a8031d0752deafa",
    ),
    RecommendedGguf(
        "minicpm5-2b", "MiniCPM5 2B", "openbmb/MiniCPM5-2B-GGUF",
        "8ad02b786ab81e33d465e1c80562640c55ab2877", "MiniCPM5-2B-Q4_K_M.gguf",
        1_561_318_368L, "ec2d5801640099e97d8d7e8003ad4d81f336e757811f03a26173dddf386602fd",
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
