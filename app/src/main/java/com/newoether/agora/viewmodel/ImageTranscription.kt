package com.newoether.agora.viewmodel

import com.newoether.agora.api.ProviderUserCa

/** Resolved once for the admitted model. Tool providers never receive this configuration. */
internal data class ImageTranscription(
    val imageTranscriptionEnabled: Boolean = false,
    val imageTranscriptionPrompt: String = GenerationDefaults.IMAGE_TRANSCRIPTION_USER,
    val transcriptionProviderName: String = "",
    val transcriptionUserCa: ProviderUserCa? = null,
    val transcriptionModelId: String = "",
    val transcriptionApiKey: String = "",
    val transcriptionBaseUrl: String? = null,
    val transcriptionAnthropicCacheEnabled: Boolean = true,
    val transcriptionAnthropicCacheTtl: String = "1h",
) {
    override fun toString() = "ImageTranscription(enabled=$imageTranscriptionEnabled, model=$transcriptionModelId)"
}
