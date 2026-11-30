package com.newoether.agora.api

import com.newoether.agora.litert.LiteRtEmbeddingEngine

object LlamaEngine {
    private const val TAG = "LlamaEngine"

    fun isModelReady(modelPath: String): Boolean =
        LiteRtEmbeddingEngine.isModelReady(modelPath)

    suspend fun computeEmbedding(text: String, modelPath: String): FloatArray? {
        val results = computeEmbeddings(listOf(text), modelPath)
        return results.firstOrNull()
    }

    suspend fun computeEmbeddings(texts: List<String>, modelPath: String): List<FloatArray?> {
        return LiteRtEmbeddingEngine.computeEmbeddings(texts, modelPath)
    }

    internal fun loadResident(modelPath: String): Boolean = true
    internal fun unloadResident() {}
    internal fun initializeBackends(nativeLibraryDir: String): Boolean = true
}
