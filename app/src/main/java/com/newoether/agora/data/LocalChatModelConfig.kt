package com.newoether.agora.data

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class LocalChatModelConfig(
    val id: String = UUID.randomUUID().toString(),
    val modelId: String,
    val alias: String,
    val localFilePath: String = "",
    val mmprojPath: String = "",
    val nCtx: Int = 2048,
    val temperature: Float = 0.7f,
    val topP: Float = 0.9f,
    val maxTokens: Int = 4096,
    val engineType: String = if (localFilePath.endsWith(".gguf", true) || mmprojPath.isNotBlank()) ENGINE_GGUF else ENGINE_LITERT_LM,
    val backend: String = BACKEND_AUTO,
) {
    companion object {
        const val ENGINE_LITERT_LM = "litert_lm"
        const val ENGINE_GGUF = "gguf"

        const val BACKEND_AUTO = "AUTO"
        const val BACKEND_TENSOR = "TENSOR"
        const val BACKEND_GPU = "GPU"
        const val BACKEND_CPU = "CPU"
    }
}
