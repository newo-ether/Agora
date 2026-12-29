package com.newoether.agora.tool

import com.newoether.agora.data.normalizeWebSearchProvider
import com.newoether.agora.viewmodel.GenerationContext
import com.newoether.agora.viewmodel.SemanticSearchInput
import java.io.IOException

internal class HistorySearchAccess(context: GenerationContext) {
    val conversationId = context.conversationId
    val accessPastConversations = context.accessPastConversations
    val modelSearchMethod = context.modelSearchMethod
    val searchMatchLimit = context.searchMatchLimit
    val searchContextWindow = context.searchContextWindow
    val semantic = SemanticSearchInput(context.activeEmbeddingConfig, context.embeddingApiKey, context.ragThreshold)
}

internal class WebSearchAccess(context: GenerationContext) {
    val webSearchEnabled = context.webSearchEnabled
    val webSearchNumResults = context.webSearchNumResults
    val webSearchProvider = normalizeWebSearchProvider(context.webSearchProvider)
    val webSearchBaseUrl = context.webSearchBaseUrl
    val apiKey = context.webSearchApiKeys[webSearchProvider].orEmpty()
}

/** Only image endpoint and encoding options reach the HTTP adapter. */
internal class ImageGenerationSettings(context: GenerationContext) {
    val imageGenProviderName = context.imageGenProviderName
    val imageGenApiKey = context.imageGenApiKey
    val imageGenBaseUrl = context.imageGenBaseUrl
    val imageGenProtocol = context.imageGenProtocol
    val imageGenModel = context.imageGenModel
    val imageGenSize = context.imageGenSize
    val imageGenUserCa = context.imageGenUserCa
}

internal class ImageToolAccess(context: GenerationContext) {
    val conversationId = context.conversationId
    val imageGenEnabled = context.imageGenEnabled
    val sandboxEnabled = context.sandboxEnabled
    val provider = ImageGenerationSettings(context)
    private val shell = context.shellAccess

    suspend fun readReference(server: String, path: String, store: ToolImageStore): com.newoether.agora.model.ToolImageAttachment {
        require(shell.shellEnabled) { "Shell access is disabled for image references" }
        val backend = openShellBackend(server, shell, sandbox = null, standardOnly = true)
            ?: throw IOException(shellServerNotFoundMessage(server, shell, standardOnly = true))
        return try {
            backend.loadImage(path, store)
        } finally {
            backend.close()
        }
    }
}
