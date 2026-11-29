package com.newoether.agora.data

import kotlinx.serialization.Serializable
import java.util.UUID

enum class EmbeddingModelType { REMOTE, LOCAL }

@Serializable
data class EmbeddingModelConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val type: EmbeddingModelType,
    val remoteModelName: String = "",
    val remoteBaseUrl: String = "",
    val remoteApiKey: String = "",
    val localFilePath: String = "",
    val batchSize: Int = 8,
    val engineType: String = if (localFilePath.endsWith(".gguf", true)) ENGINE_GGUF else ENGINE_LITERT_LM,
    val backend: String = BACKEND_AUTO,
) {
    companion object {
        const val ENGINE_GGUF = "GGUF"
        const val ENGINE_LITERT_LM = "LiteRT-LM"

        const val BACKEND_AUTO = "Auto"
        const val BACKEND_NPU = "Tensor NPU"
        const val BACKEND_GPU = "GPU"
        const val BACKEND_CPU = "CPU"
    }
}
