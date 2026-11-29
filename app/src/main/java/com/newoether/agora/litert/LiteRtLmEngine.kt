package com.newoether.agora.litert

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.newoether.agora.util.DebugLog
import java.io.File
import kotlinx.coroutines.flow.Flow

/**
 * Sovereign on-device LLM engine backed by Google AI Edge LiteRT-LM.
 *
 * Supports hardware acceleration (Google Tensor NPU, OpenCL/Vulkan GPU, CPU),
 * multi-turn streaming conversations, and native tool execution without
 * relying on closed-source cloud APIs or Google Play Services attestation gates.
 */
class LiteRtLmEngine(
    private val context: Context,
) {
    private var engine: Engine? = null
    var activeModelPath: String? = null
        private set

    val isLoaded: Boolean
        get() = engine?.isInitialized() == true

    /**
     * Initializes the LiteRT-LM runtime with a local model file (.litertlm / .bin).
     * Attempts Tensor NPU hardware acceleration first, gracefully falling back to GPU or CPU.
     */
    fun load(modelFile: File, maxTokens: Int = 4096): Boolean {
        if (!modelFile.exists() || !modelFile.canRead()) {
            DebugLog.e("LiteRtLmEngine", "Model file missing or unreadable: ${modelFile.absolutePath}")
            return false
        }
        close()

        val backends = listOf(
            Backend.GOOGLE_TENSOR(),
            Backend.GPU(),
            Backend.CPU(),
        )

        for (backend in backends) {
            try {
                DebugLog.d("LiteRtLmEngine", "Attempting to load model on $backend...")
                val config = EngineConfig(
                    modelPath = modelFile.absolutePath,
                    backend = backend,
                    maxNumTokens = maxTokens,
                )
                val newEngine = Engine(config)
                newEngine.initialize()
                engine = newEngine
                activeModelPath = modelFile.absolutePath
                DebugLog.d("LiteRtLmEngine", "Successfully initialized LiteRT-LM on $backend")
                return true
            } catch (t: Throwable) {
                DebugLog.w("LiteRtLmEngine", "Failed loading on $backend: ${t.message}")
            }
        }
        return false
    }

    fun createConversation(): Conversation? =
        try {
            engine?.createConversation()
        } catch (t: Throwable) {
            DebugLog.e("LiteRtLmEngine", "Failed to create LiteRT-LM conversation", t)
            null
        }

    fun sendMessageStream(conversation: Conversation, prompt: String): Flow<Message> =
        conversation.sendMessageAsync(prompt)

    fun close() {
        try {
            engine?.close()
        } catch (_: Throwable) {
        } finally {
            engine = null
            activeModelPath = null
        }
    }
}
