package com.newoether.agora.viewmodel

import com.newoether.agora.api.EmbeddingClient
import com.newoether.agora.api.ProviderDefaults
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Executes one non-persisting embedding connectivity probe for the settings UI. */
internal class RemoteEmbeddingConnectionTester(
    private val computeEmbedding: suspend (
        text: String,
        apiKey: String,
        modelName: String,
        baseUrl: String,
    ) -> FloatArray? = EmbeddingClient::computeEmbedding,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun test(
        modelName: String,
        baseUrl: String,
        apiKey: String = "",
    ): String? {
        val effectiveUrl = baseUrl.ifBlank { ProviderDefaults.OPENAI_BASE_URL }
        return withContext(ioDispatcher) {
            try {
                val result = computeEmbedding(
                    "test connection",
                    apiKey,
                    modelName,
                    effectiveUrl,
                )
                if (result != null) {
                    "OK (dim=${result.size})"
                } else {
                    "Request failed. Check API key, URL, and model name."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                error.message ?: "Error"
            }
        }
    }
}
