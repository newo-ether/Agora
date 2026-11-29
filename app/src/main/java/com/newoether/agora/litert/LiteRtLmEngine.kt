package com.newoether.agora.litert

import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.ai.edge.litertlm.tool
import com.newoether.agora.api.GenerationError
import com.newoether.agora.api.ProviderConfig
import com.newoether.agora.api.StreamEvent
import com.newoether.agora.api.util.ToolSchemaJson
import com.newoether.agora.data.LocalChatModelConfig
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.Participant
import com.newoether.agora.model.TokenUsage
import com.newoether.agora.util.DebugLog
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Sovereign on-device LLM engine backed by Google AI Edge LiteRT-LM.
 *
 * Provides hardware acceleration (Google Tensor NPU, OpenCL/Vulkan GPU, CPU),
 * multi-turn streaming conversations, native tool execution, and on-device
 * audio transcription.
 */
object LiteRtLmEngine {
    private const val TAG = "LiteRtLmEngine"

    private val engineMutex = Mutex()
    private var residentEngine: Engine? = null
    private var residentPath: String? = null

    val isReady: Boolean
        get() = residentEngine?.isInitialized() == true

    var activeBackendName: String? = null
        private set

    var lastErrorMessage: String? = null
        private set

    var lastError: Throwable? = null
        private set

    fun load(
        modelFile: File,
        maxTokens: Int = 4096,
        preferredBackend: String = "AUTO",
        context: Context? = null,
    ): Engine? {
        val canonical = modelFile.canonicalPath
        if (residentEngine != null && residentPath == canonical && residentEngine?.isInitialized() == true) {
            return residentEngine
        }

        close()
        lastErrorMessage = null
        lastError = null

        val backends: List<Pair<String, Backend>> = when (preferredBackend.uppercase()) {
            "TENSOR", "GOOGLE_TENSOR", "NPU" -> listOf(
                "Pixel NPU (/vendor/lib64)" to Backend.NPU("/vendor/lib64"),
                "Pixel NPU" to Backend.NPU(),
                "Google Tensor NPU" to Backend.GOOGLE_TENSOR(),
                "GPU" to Backend.GPU(),
                "CPU" to Backend.CPU(),
            )
            "GPU" -> listOf(
                "GPU" to Backend.GPU(),
                "Pixel NPU (/vendor/lib64)" to Backend.NPU("/vendor/lib64"),
                "Pixel NPU" to Backend.NPU(),
                "CPU" to Backend.CPU(),
            )
            "CPU" -> listOf(
                "CPU" to Backend.CPU(),
            )
            else -> listOf(
                "Pixel NPU (/vendor/lib64)" to Backend.NPU("/vendor/lib64"),
                "Pixel NPU" to Backend.NPU(),
                "Google Tensor NPU" to Backend.GOOGLE_TENSOR(),
                "GPU" to Backend.GPU(),
                "CPU" to Backend.CPU(),
            )
        }

        val cachePath = context?.cacheDir?.absolutePath

        // Query model limits if possible
        var contextLimit = maxTokens
        try {
            val modelInfo = com.google.ai.edge.litertlm.ModelInfo.from(canonical)
            val maxContext = modelInfo.maxContextTokens()
            Log.i(TAG, "ModelInfo: type=${modelInfo.modelType}, maxContext=$maxContext, minRuntimeVersion=${modelInfo.minRuntimeVersion()}")
            if (maxContext > 0 && maxTokens > maxContext) {
                contextLimit = maxContext
            }
            modelInfo.close()
        } catch (e: Throwable) {
            Log.w(TAG, "ModelInfo read failed (non-fatal): ${e.message}")
        }

        val errors = mutableListOf<String>()

        for ((name, backend) in backends) {
            // Attempt 1: Full multimodal config (vision + audio on same backend)
            try {
                Log.i(TAG, "Attempting to load LiteRT-LM on $name (multimodal): ${modelFile.name}")
                val config = EngineConfig(
                    modelPath = canonical,
                    backend = backend,
                    visionBackend = backend,
                    audioBackend = backend,
                    maxNumTokens = contextLimit,
                    maxNumImages = 1,
                    cacheDir = cachePath,
                )
                val newEngine = Engine(config)
                newEngine.initialize()
                residentEngine = newEngine
                residentPath = canonical
                activeBackendName = name
                Log.i(TAG, "Successfully initialized LiteRT-LM on $name")
                return newEngine
            } catch (t: Throwable) {
                Log.w(TAG, "Multimodal init on $name failed: ${t.message}", t)
                errors.add("[$name multimodal] ${t.javaClass.simpleName}: ${t.message}")
                lastError = t
            }

            // Attempt 2: Vision-only multimodal config (no audio)
            try {
                Log.i(TAG, "Attempting to load LiteRT-LM on $name (vision only): ${modelFile.name}")
                val config = EngineConfig(
                    modelPath = canonical,
                    backend = backend,
                    visionBackend = backend,
                    audioBackend = null,
                    maxNumTokens = contextLimit,
                    maxNumImages = 1,
                    cacheDir = cachePath,
                )
                val newEngine = Engine(config)
                newEngine.initialize()
                residentEngine = newEngine
                residentPath = canonical
                activeBackendName = name
                Log.i(TAG, "Successfully initialized LiteRT-LM on $name (vision only)")
                return newEngine
            } catch (t: Throwable) {
                Log.w(TAG, "Vision init on $name failed: ${t.message}", t)
                errors.add("[$name vision] ${t.javaClass.simpleName}: ${t.message}")
                lastError = t
            }

            // Attempt 3: Minimal config fallback
            try {
                Log.i(TAG, "Attempting to load LiteRT-LM on $name (minimal): ${modelFile.name}")
                val config = EngineConfig(
                    modelPath = canonical,
                    backend = backend,
                    maxNumTokens = contextLimit,
                    cacheDir = cachePath,
                )
                val newEngine = Engine(config)
                newEngine.initialize()
                residentEngine = newEngine
                residentPath = canonical
                activeBackendName = name
                Log.i(TAG, "Successfully initialized LiteRT-LM on $name (minimal)")
                return newEngine
            } catch (t: Throwable) {
                Log.e(TAG, "Minimal init on $name failed: ${t.message}", t)
                errors.add("[$name minimal] ${t.javaClass.simpleName}: ${t.message}")
                lastError = t
            }
        }

        lastErrorMessage = errors.joinToString("; ")
        Log.e(TAG, "All LiteRT-LM backends failed for ${modelFile.name}: $lastErrorMessage", lastError)
        return null
    }

    fun generateResponse(
        context: Context,
        modelConfig: LocalChatModelConfig,
        messages: List<ChatMessage>,
        config: ProviderConfig,
    ): Flow<StreamEvent> = flow {
        val modelFile = File(modelConfig.localFilePath)
        if (!modelFile.exists() || !modelFile.canRead()) {
            emit(StreamEvent.Error(GenerationError.LocalModel("Local model file not found: ${modelConfig.localFilePath}")))
            return@flow
        }

        val engine = engineMutex.withLock {
            load(modelFile, modelConfig.maxTokens, modelConfig.backend, context)
        }
        if (engine == null) {
            val detail = lastErrorMessage ?: "Unknown initialization error"
            Log.e(TAG, "Failed to initialize LiteRT-LM engine for ${modelConfig.alias}: $detail")
            emit(StreamEvent.Error(GenerationError.LocalModel("Failed to initialize LiteRT-LM engine for ${modelConfig.alias}: $detail")))
            return@flow
        }

        val toolProviders = config.tools?.mapNotNull { toolDef ->
            try {
                val openApiTool = object : OpenApiTool {
                    override fun getToolDescriptionJsonString(): String {
                        val root = JSONObject()
                        root.put("name", toolDef.function.name)
                        root.put("description", toolDef.function.description)
                        val schemaStr = ToolSchemaJson.of(toolDef.function.parameters).toString()
                        root.put("parameters", JSONObject(schemaStr))
                        return root.toString()
                    }

                    override fun execute(argsJson: String): String = ""
                }
                tool(openApiTool)
            } catch (e: Exception) {
                DebugLog.w(TAG, "Failed to adapt tool ${toolDef.function.name}: ${e.message}")
                null
            }
        } ?: emptyList()

        val nonSystemMessages = messages.filter {
            it.text.isNotBlank() || it.images.isNotEmpty() || it.toolCall != null
        }
        val priorMessages = if (nonSystemMessages.isNotEmpty()) nonSystemMessages.dropLast(1) else emptyList()
        val lastMessage = nonSystemMessages.lastOrNull()

        val historyMessages = priorMessages.mapNotNull { chatMsg ->
            when (chatMsg.participant) {
                Participant.USER -> {
                    val contents = mutableListOf<Content>()
                    if (chatMsg.text.isNotBlank()) contents.add(Content.Text(chatMsg.text))
                    for (img in chatMsg.images) {
                        if (File(img).exists()) contents.add(Content.ImageFile(img))
                    }
                    if (contents.isNotEmpty()) Message.user(Contents.of(contents)) else null
                }
                Participant.MODEL -> {
                    if (chatMsg.text.isNotBlank()) {
                        Message.model(Contents.of(listOf(Content.Text(chatMsg.text))))
                    } else null
                }
                Participant.ERROR -> null
            }
        }

        val systemPrompt = config.systemPrompt ?: ""
        val sampler = SamplerConfig(
            topK = 40,
            topP = (config.topP ?: modelConfig.topP).toDouble(),
            temperature = (config.temperature ?: modelConfig.temperature).toDouble(),
            seed = 0,
        )

        val convConfig = ConversationConfig(
            systemInstruction = if (systemPrompt.isNotBlank()) Contents.of(systemPrompt) else null,
            initialMessages = historyMessages,
            tools = toolProviders,
            samplerConfig = sampler,
            maxOutputToken = config.maxTokens ?: modelConfig.maxTokens,
            thinkingConfig = if (config.thinkingEnabled) ThinkingConfig(true, config.thinkingBudgetTokens) else null,
        )

        val conversation = try {
            engine.createConversation(convConfig)
        } catch (t: Throwable) {
            emit(StreamEvent.Error(GenerationError.LocalModel("Failed to create LiteRT conversation: ${t.message}")))
            return@flow
        }

        val lastMsgContent = mutableListOf<Content>()
        if (lastMessage != null) {
            if (lastMessage.text.isNotBlank()) {
                lastMsgContent.add(Content.Text(lastMessage.text))
            }
            if (config.includeImages) {
                for (img in lastMessage.images) {
                    if (File(img).exists()) lastMsgContent.add(Content.ImageFile(img))
                }
            }
            val tc = lastMessage.toolCall
            if (tc != null) {
                lastMsgContent.add(Content.ToolResponse(tc.toolName, tc.result))
            }
        }
        if (lastMsgContent.isEmpty()) {
            lastMsgContent.add(Content.Text(" "))
        }
        val currentMsg = Message.user(Contents.of(lastMsgContent))

        var outputTokens = 0
        val inputTokens = (lastMessage?.text?.length ?: 0) / 4 + 10

        try {
            conversation.sendMessageAsync(currentMsg).collect { messageDelta ->
                for (c in messageDelta.contents.contents) {
                    if (c is Content.Text && c.text.isNotEmpty()) {
                        emit(StreamEvent.TextChunk(c.text))
                        outputTokens += (c.text.length / 4).coerceAtLeast(1)
                    }
                }

                for ((channelName, channelValue) in messageDelta.channels) {
                    if (channelName.equals("thought", ignoreCase = true) || channelName.equals("thinking", ignoreCase = true)) {
                        emit(StreamEvent.ThoughtChunk(thought = channelValue))
                    }
                }

                val toolCalls = messageDelta.toolCalls
                if (toolCalls.isNotEmpty()) {
                    val requests = toolCalls.map { tc ->
                        val streamKey = "litert_tc_${UUID.randomUUID()}"
                        val argsJson = JSONObject(tc.arguments).toString()
                        emit(StreamEvent.ToolCallUpdate(
                            streamKey = streamKey,
                            id = streamKey,
                            name = tc.name,
                            arguments = argsJson,
                        ))
                        StreamEvent.ToolCallRequest(
                            id = streamKey,
                            name = tc.name,
                            arguments = argsJson,
                            streamKey = streamKey,
                        )
                    }
                    emit(StreamEvent.ToolCallsRequest(requests))
                }
            }

            emit(StreamEvent.UsageUpdate(TokenUsage(
                totalTokenCount = inputTokens + outputTokens,
                inputTokenCount = inputTokens,
                outputTokenCount = outputTokens,
            )))
        } catch (t: Throwable) {
            DebugLog.e(TAG, "Error during LiteRT generation: ${t.message}", t)
            emit(StreamEvent.Error(GenerationError.LocalModel("LiteRT execution error: ${t.message}")))
        } finally {
            try {
                conversation.close()
            } catch (_: Throwable) {
            }
        }
    }.flowOn(Dispatchers.Default)

    suspend fun transcribeAudio(modelFile: File, audioFile: File): String? =
        withContext(Dispatchers.Default) {
            if (!modelFile.exists() || !audioFile.exists()) return@withContext null
            val engine = engineMutex.withLock {
                load(modelFile, 1024)
            } ?: return@withContext null

            try {
                val conv = engine.createConversation()
                val msg = Message.user(
                    Contents.of(listOf(Content.AudioFile(audioFile.absolutePath))),
                )
                val responseMsg = conv.sendMessage(msg)
                val text = responseMsg.contents.contents.filterIsInstance<Content.Text>().joinToString(" ") { it.text }
                conv.close()
                text.ifBlank { null }
            } catch (t: Throwable) {
                DebugLog.e(TAG, "Audio transcription failed: ${t.message}", t)
                null
            }
        }

    fun close() {
        try {
            residentEngine?.close()
        } catch (_: Throwable) {
        } finally {
            residentEngine = null
            residentPath = null
            activeBackendName = null
        }
    }
}
