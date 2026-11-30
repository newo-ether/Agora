package com.newoether.agora.api.local

import com.newoether.agora.api.*
import com.newoether.agora.api.util.buildToolCallId
import com.newoether.agora.api.util.imageArtifactsForSend
import com.newoether.agora.api.util.readableImageArtifactFile
import com.newoether.agora.model.Participant
import android.content.Context
import com.newoether.agora.R
import com.newoether.agora.data.LocalChatModelConfig
import com.newoether.agora.data.ModelFormat
import com.newoether.agora.data.ModelFormatDetector
import com.newoether.agora.litert.LiteRtLmEngine
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.util.Constants
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File

private const val CONTEXT_EXCEEDED_PREFIX = "LOCAL_CONTEXT_EXCEEDED:"

internal fun localGenerationFailure(
    event: LlamaGenerationEvent.Failed,
    displayMessage: String,
): GenerationError.LocalModel = localGenerationFailure(
    rawMessage = event.message,
    displayMessage = displayMessage,
)

private fun localGenerationFailure(
    rawMessage: String?,
    displayMessage: String,
): GenerationError.LocalModel = GenerationError.LocalModel(
    message = displayMessage,
    code = if (rawMessage?.startsWith(CONTEXT_EXCEEDED_PREFIX) == true) {
        LOCAL_CONTEXT_CAPACITY_ERROR_CODE
    } else {
        null
    },
)

class LocalProvider(
    private val context: Context,
    private val settings: SettingsRepository
) : LlmProvider {

    companion object {
        private const val TAG = "LocalProvider"
    }

    override val name: String = Constants.PROVIDER_LOCAL
    override val defaultBaseUrl: String = ""
    override val nativeTextParsingAuthoritative: Boolean = true

    override fun generateResponse(
        messages: List<ChatMessage>,
        config: ProviderConfig
    ): Flow<StreamEvent> = flow {
        val chatModels = settings.localChatModels.first()
        val modelConfig = chatModels.find { it.modelId == config.modelId }
        if (modelConfig == null) {
            emit(StreamEvent.Error(GenerationError.LocalModel("Local model not found: ${config.modelId}")))
            return@flow
        }

        val modelFile = File(modelConfig.localFilePath)
        val format = ModelFormatDetector.detect(modelFile)

        when (format) {
            ModelFormat.NON_EXISTENT -> {
                emit(StreamEvent.Error(GenerationError.LocalModel("Local model file not found: ${modelConfig.localFilePath}")))
                return@flow
            }
            ModelFormat.EMPTY -> {
                emit(StreamEvent.Error(GenerationError.LocalModel("Model file '${modelConfig.alias}' is empty (0 bytes). The download may have failed or was interrupted.")))
                return@flow
            }
            ModelFormat.HTML -> {
                emit(StreamEvent.Error(GenerationError.LocalModel("Model file '${modelConfig.alias}' appears to be an HTML error page (e.g. 403 or 404 from a failed download), not a model binary.")))
                return@flow
            }
            ModelFormat.SAFETENSORS -> {
                emit(StreamEvent.Error(GenerationError.LocalModel("Model '${modelConfig.alias}' is in Safetensors format. LiteRT-LM requires a compiled .litertlm model.")))
                return@flow
            }
            ModelFormat.GGUF -> {
                emit(StreamEvent.Error(GenerationError.LocalModel(
                    "GGUF models are not supported on this device. Please use LiteRT-LM (.litertlm / .bin) for hardware-accelerated NPU/GPU execution."
                )))
                return@flow
            }
            ModelFormat.ZIP_ARCHIVE -> {
                if (!modelFile.name.endsWith(".litertlm", ignoreCase = true)) {
                    emit(StreamEvent.Error(GenerationError.LocalModel("Model '${modelConfig.alias}' is a zip archive. Please extract the model file first.")))
                    return@flow
                }
            }
            else -> {}
        }

        LiteRtLmEngine.generateResponse(
            context = context,
            modelConfig = modelConfig,
            messages = messages,
            config = config,
        ).collect { event ->
            emit(event)
        }
    }.flowOn(Dispatchers.IO)

    private fun formatGenerationError(
        error: Exception,
        model: LocalChatModelConfig
    ): String {
        val message = error.message ?: "Unknown error"
        if (message.startsWith(CONTEXT_EXCEEDED_PREFIX)) {
            val parts = message.removePrefix(CONTEXT_EXCEEDED_PREFIX).split(":")
            val promptTokens = parts.getOrNull(0)?.toIntOrNull() ?: 0
            val contextTokens = parts.getOrNull(1)?.toIntOrNull() ?: model.nCtx
            return context.getString(R.string.local_context_exceeded, promptTokens, contextTokens)
        }
        return "Generation failed: $message"
    }

    private fun buildTemplateMessages(
        messages: List<ChatMessage>,
        systemPrompt: String?,
        imagePathsOut: MutableList<String>? = null
    ): List<ChatTemplateMessage> {
        val result = mutableListOf<ChatTemplateMessage>()

        if (!systemPrompt.isNullOrBlank()) {
            result.add(ChatTemplateMessage(role = "system", content = systemPrompt))
        }

        for (msg in messages) {
            if (msg.participant == Participant.ERROR) continue

            if (msg.id.startsWith(Constants.TOOL_MSG_PREFIX)) {
                val toolSegs = msg.segments?.filter { it.type == "tool" }
                val toolCalls = if (!toolSegs.isNullOrEmpty()) {
                    toolSegs.map { seg ->
                        val name = seg.toolName.orEmpty()
                        val arguments = seg.toolArgs ?: "{}"
                        ChatTemplateToolCall(
                            id = seg.toolCallId?.takeIf(String::isNotBlank)
                                ?: buildToolCallId(name, arguments),
                            name = name,
                            arguments = arguments,
                        )
                    }
                } else {
                    msg.toolCall?.let { toolCall ->
                        listOf(
                            ChatTemplateToolCall(
                                id = toolCall.toolCallId?.takeIf(String::isNotBlank)
                                    ?: buildToolCallId(toolCall.toolName, toolCall.arguments),
                                name = toolCall.toolName,
                                arguments = toolCall.arguments,
                            )
                        )
                    }.orEmpty()
                }
                if (toolCalls.isNotEmpty()) {
                    result.add(
                        ChatTemplateMessage(
                            role = "assistant",
                            content = "",
                            toolCalls = toolCalls.toTypedArray(),
                        )
                    )
                }
                continue
            }

            if (msg.id.startsWith(Constants.RESULT_MSG_PREFIX)) {
                val toolSegs = msg.segments?.filter { it.type == "tool" }
                if (!toolSegs.isNullOrEmpty()) {
                    for (seg in toolSegs) {
                        val name = seg.toolName.orEmpty()
                        val arguments = seg.toolArgs ?: "{}"
                        result.add(
                            ChatTemplateMessage(
                                role = "tool",
                                content = seg.toolResult.orEmpty(),
                                toolName = name,
                                toolCallId = seg.toolCallId?.takeIf(String::isNotBlank)
                                    ?: buildToolCallId(name, arguments),
                            )
                        )
                    }
                } else {
                    msg.toolCall?.let { toolCall ->
                        result.add(
                            ChatTemplateMessage(
                                role = "tool",
                                content = toolCall.result,
                                toolName = toolCall.toolName,
                                toolCallId = toolCall.toolCallId?.takeIf(String::isNotBlank)
                                    ?: buildToolCallId(toolCall.toolName, toolCall.arguments),
                            )
                        )
                    }
                }
                continue
            }

            val role = when (msg.participant) {
                Participant.USER -> "user"
                Participant.MODEL -> "assistant"
                Participant.ERROR -> "user"
            }

            val images = if (role == "user" && imagePathsOut != null) {
                msg.imageArtifactsForSend().mapNotNull { readableImageArtifactFile(it)?.absolutePath }
            } else emptyList()
            val content = if (images.isNotEmpty() && imagePathsOut != null) {
                imagePathsOut.addAll(images)
                images.joinToString("\n") { "<__media__>" } + "\n" + msg.text
            } else {
                msg.text
            }

            result.add(ChatTemplateMessage(role = role, content = content))
        }

        return result
    }

    override suspend fun fetchModels(apiKey: String, baseUrl: String?): List<String> {
        return settings.localChatModels.first().map { it.modelId }
    }
}
