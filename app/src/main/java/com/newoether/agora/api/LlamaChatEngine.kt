package com.newoether.agora.api

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import java.io.Closeable

internal enum class LlamaGenerationStopReason(val nativeValue: String) {
    EOG("eog"),
    MAX_TOKENS("max_tokens"),
    CONTEXT_FULL("context_full"),
    CANCELLED("cancelled");

    companion object {
        fun fromNative(value: String): LlamaGenerationStopReason? = entries
            .firstOrNull { it.nativeValue == value }
    }
}

internal data class LlamaToolCall(
    val index: Int,
    val id: String?,
    val name: String,
    val arguments: String,
)

internal sealed interface LlamaGenerationEvent {
    data class Text(val value: String) : LlamaGenerationEvent
    data class Thought(val value: String) : LlamaGenerationEvent
    data class ToolCallUpdate(val call: LlamaToolCall) : LlamaGenerationEvent
    data class ToolCallsCompleted(val calls: List<LlamaToolCall>) : LlamaGenerationEvent
    data class Completed(
        val reason: LlamaGenerationStopReason,
        val inputTokenCount: Int,
        val outputTokenCount: Int,
    ) : LlamaGenerationEvent

    data class Failed(
        val message: String,
        val inputTokenCount: Int,
        val outputTokenCount: Int,
    ) : LlamaGenerationEvent
}

interface NativeChatCallback {
    fun onText(text: String): Boolean
    fun onThought(thought: String): Boolean
    fun onToolCall(index: Int, id: String, name: String, arguments: String): Boolean
    fun onToolCallsComplete(): Boolean
    fun onDone(reason: String, inputTokenCount: Int, outputTokenCount: Int)
    fun onError(message: String, inputTokenCount: Int, outputTokenCount: Int)
}

class ChatTemplateToolCall(
    val id: String,
    val name: String,
    val arguments: String,
)

class ChatTemplateMessage(
    val role: String,
    val content: String,
    val toolCalls: Array<ChatTemplateToolCall> = emptyArray(),
    val toolName: String = "",
    val toolCallId: String = "",
)

class ChatTemplateTool(
    val name: String,
    val description: String,
    val parameters: String,
)

class LlamaChatTemplateRequest(
    val messages: Array<ChatTemplateMessage>,
    val tools: Array<ChatTemplateTool>,
    val addGenerationPrompt: Boolean,
    val enableThinking: Boolean,
)

class ChatTemplateGrammarTrigger(
    val type: Int,
    val value: String,
    val token: Int,
)

class LlamaChatTemplateResult(
    val prompt: String,
    val supportsTools: Boolean,
    val grammar: String = "",
    val grammarLazy: Boolean = false,
    val generationPrompt: String = "",
    val grammarTriggers: Array<ChatTemplateGrammarTrigger> = emptyArray(),
    val preservedTokens: Array<String> = emptyArray(),
    val format: Int = 0,
    val parser: String = "",
)

class LlamaChatEngine(
    val modelPath: String,
    val nCtx: Int = 2048,
    val nThreads: Int = 4,
    val kvCacheType: String = "f16",
) : Closeable {
    fun isLoaded(): Boolean = false
    fun load(): Boolean = false
    fun countTokensOrNull(text: String): Int? = null
    fun getChatTemplate(): String? = null
    fun applyTemplate(
        messages: List<ChatTemplateMessage>,
        tools: List<ChatTemplateTool> = emptyList(),
        addAss: Boolean = true,
        enableThinking: Boolean = true,
    ): LlamaChatTemplateResult? = null

    internal fun generate(
        template: LlamaChatTemplateResult,
        temperature: Float = 0.7f,
        topP: Float = 0.9f,
        frequencyPenalty: Float = 0f,
        presencePenalty: Float = 0f,
        maxTokens: Int = 4096,
    ): Flow<LlamaGenerationEvent> = emptyFlow()

    fun loadMmproj(mmprojPath: String): Boolean = false
    fun unloadMmproj() {}
    fun cancel() {}
    override fun close() {}
}
