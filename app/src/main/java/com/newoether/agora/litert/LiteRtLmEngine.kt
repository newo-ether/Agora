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
import com.google.ai.edge.litertlm.BackendType
import com.google.ai.edge.litertlm.Modality
import com.google.ai.edge.litertlm.ModelInfo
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

    /**
     * Effective output-token budget for the loaded model, equal to the engine's
     * maxNumTokens (already clamped to ModelInfo.maxContextTokens()). Conversation
     * maxOutputToken is clamped to this so litertlm never rejects a UI-configured
     * max tokens with an opaque "max number of tokens allowed" error.
     */
    private var activeOutputLimit: Int = 4096

    /**
     * Running estimate of tokens fed to the resident engine since its last load.
     * LiteRT-LM engines accumulate KV context across created conversations (there
     * is no reset API, only close()), so a long-lived engine eventually reports
     * "Input token ids are too long" even for a small new prompt. We recycle the
     * engine before its running context can exceed the model limit.
     */
    private var engineFedEstimateTokens: Int = 0

    /** Serializes conversation creation+send on the shared resident engine. */
    private val generationMutex = Mutex()
    private val generationRunId = java.util.concurrent.atomic.AtomicLong(0)

    val isReady: Boolean
        get() = residentEngine?.isInitialized() == true

    var activeBackendName: String? = null
        private set

    var activeHasVision: Boolean = false
        private set

    var activeHasAudio: Boolean = false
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

        val format = com.newoether.agora.data.ModelFormatDetector.detect(modelFile)
        if (format == com.newoether.agora.data.ModelFormat.GGUF) {
            val msg = "File '${modelFile.name}' is a GGUF model. This build uses LiteRT-LM for accelerated NPU/GPU inference. Please use a .litertlm or .bin model."
            DebugLog.e(TAG, msg)
            lastErrorMessage = msg
            return null
        }
        if (format == com.newoether.agora.data.ModelFormat.SAFETENSORS) {
            val msg = "File '${modelFile.name}' is in Safetensors format. LiteRT-LM requires a compiled .litertlm model."
            DebugLog.e(TAG, msg)
            lastErrorMessage = msg
            return null
        }

        val cachePath = context?.cacheDir?.absolutePath

        // Query model limits and modality capabilities if possible
        var contextLimit = maxTokens
        var hasVision = false
        var hasAudio = false
        var supportsNpu = false
        var supportsGpu = false

        try {
            val modelInfo = ModelInfo.from(canonical)
            val maxContext = modelInfo.maxContextTokens()
            DebugLog.d(TAG, "ModelInfo: maxContext=$maxContext")
            if (maxContext > 0 && maxTokens > maxContext) {
                contextLimit = maxContext
            }

            val modalities = runCatching { modelInfo.inputModalities() }.getOrNull()
            if (modalities != null) {
                hasVision = modalities.vision
                hasAudio = modalities.audio
                DebugLog.d(TAG, "Model modalities: vision=$hasVision, audio=$hasAudio")
            }

            val textBackends = runCatching { modelInfo.supportedBackends(Modality.TEXT) }.getOrNull()
            if (textBackends != null) {
                supportsNpu = textBackends.any { it == BackendType.NPU }
                supportsGpu = textBackends.any { it == BackendType.GPU }
                DebugLog.d(TAG, "Model supported backends: supportsNpu=$supportsNpu, supportsGpu=$supportsGpu")
            }
            modelInfo.close()
        } catch (e: Throwable) {
            DebugLog.w(TAG, "ModelInfo read failed (non-fatal)", e)
        }

        // The engine is created with maxNumTokens = contextLimit; keep the conversation
        // output bound in sync so any maxTokens >= 0 slotted in the UI is safe here.
        activeOutputLimit = contextLimit
        engineFedEstimateTokens = 0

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
                "CPU" to Backend.CPU(),
                "Pixel NPU (/vendor/lib64)" to Backend.NPU("/vendor/lib64"),
            )
            "CPU" -> listOf(
                "CPU" to Backend.CPU(),
            )
            else -> { // AUTO
                if (supportsNpu) {
                    listOf(
                        "Pixel NPU (/vendor/lib64)" to Backend.NPU("/vendor/lib64"),
                        "Pixel NPU" to Backend.NPU(),
                        "Google Tensor NPU" to Backend.GOOGLE_TENSOR(),
                        "GPU" to Backend.GPU(),
                        "CPU" to Backend.CPU(),
                    )
                } else if (supportsGpu) {
                    listOf(
                        "GPU" to Backend.GPU(),
                        "CPU" to Backend.CPU(),
                    )
                } else {
                    listOf(
                        "GPU" to Backend.GPU(),
                        "Pixel NPU (/vendor/lib64)" to Backend.NPU("/vendor/lib64"),
                        "Pixel NPU" to Backend.NPU(),
                        "CPU" to Backend.CPU(),
                    )
                }
            }
        }

        val errors = mutableListOf<String>()

        for ((name, backend) in backends) {
            // Determine candidate config attempts based on model modality support
            data class AttemptConfig(
                val desc: String,
                val visionBackend: Backend?,
                val audioBackend: Backend?,
                val maxImages: Int?,
            )

            val attempts = mutableListOf<AttemptConfig>()
            if (hasVision && hasAudio) {
                attempts.add(AttemptConfig("multimodal (vision + audio)", backend, backend, 1))
            }
            if (hasVision) {
                attempts.add(AttemptConfig("vision only", backend, null, 1))
                if (name != "CPU") {
                    attempts.add(AttemptConfig("vision CPU ($name text)", Backend.CPU(), null, 1))
                }
            }
            attempts.add(AttemptConfig("minimal (text only)", null, null, null))

            for (attempt in attempts) {
                try {
                    DebugLog.d(TAG, "Attempting load on $name")
                    val config = EngineConfig(
                        modelPath = canonical,
                        backend = backend,
                        visionBackend = attempt.visionBackend,
                        audioBackend = attempt.audioBackend,
                        maxNumTokens = contextLimit,
                        maxNumImages = attempt.maxImages,
                        cacheDir = cachePath,
                    )
                    val newEngine = Engine(config)
                    newEngine.initialize()

                    // Validate conversation creation so missing submodels fail at load time
                    val testConv = newEngine.createConversation(ConversationConfig())
                    testConv.close()

                    residentEngine = newEngine
                    residentPath = canonical
                    activeBackendName = if (attempt.visionBackend == null && hasVision) "$name (text only)" else name
                    activeHasVision = attempt.visionBackend != null
                    activeHasAudio = attempt.audioBackend != null
                    DebugLog.d(TAG, "Successfully initialized LiteRT-LM on $name")
                    return newEngine
                } catch (t: Throwable) {
                    DebugLog.w(TAG, "Init on $name failed", t)
                    errors.add("[$name ${attempt.desc}] ${t.javaClass.simpleName}: ${t.message}")
                    lastError = t
                }
            }
        }

        lastErrorMessage = errors.joinToString("; ")
        val err = lastError
        if (err != null) {
            DebugLog.e(TAG, "All LiteRT-LM backends failed", err)
        } else {
            DebugLog.e(TAG, "All LiteRT-LM backends failed")
        }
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

        var engine = engineMutex.withLock {
            load(modelFile, modelConfig.maxTokens, modelConfig.backend, context)
        }
        if (engine == null) {
            val detail = lastErrorMessage ?: "Unknown initialization error"
            DebugLog.e(TAG, "Failed to initialize LiteRT-LM engine")
            emit(StreamEvent.Error(GenerationError.LocalModel("Failed to initialize LiteRT-LM engine for ${modelConfig.alias}: $detail")))
            return@flow
        }

        // LiteRT-LM tokenizes tool schemas into the prompt. The full tool catalog (43 defs,
        // ~37K chars) alone is ~7.4K tokens — over the 4096-token window of these
        // bundles, and the actual cause of "Input token ids are too long: 7442 >= 4096"
        // (the message history being sent was only ~200 chars). Budget the tools against
        // the input window and keep the most important definitions.
        val rawOutput = config.maxTokens ?: modelConfig.maxTokens
        val clampedOutput = minOf(rawOutput, activeOutputLimit.takeIf { it > 0 } ?: Int.MAX_VALUE)
        if (clampedOutput != rawOutput) {
            Log.d(TAG, "Clamped max output tokens $rawOutput -> $clampedOutput (model limit $activeOutputLimit)")
        }
        val modelLimit = activeOutputLimit.coerceAtLeast(1)
        val reservedForOutput = (clampedOutput / 2).coerceIn(128, (modelLimit / 4).coerceAtLeast(256))
        val inputBudget = (modelLimit - reservedForOutput).coerceAtLeast(128)
        val visionTokensPerImage = 256
        // Conservative estimator: token-dense content (tool JSON, schemas) tokenizes
        // ~2-2.5x denser than the old chars/4 rule.
        fun estimateTextTokens(text: String?): Int = (text?.length ?: 0) / 2 + 8

        // Tools are governed by the app's Low Context Mode toggle (GenerationApiPathBuilder
        // swaps in minimalDefinitions when it is on). The engine does not stub tools:
        // it only prices whatever definitions it received so the history trim and output
        // clamp account for their tokens.
        val toolDefs = config.tools ?: emptyList()
        var toolTokenEstimate = toolDefs.sumOf { toolDef ->
            (toolDef.function.parameters.toString().length +
                toolDef.function.description.length + toolDef.function.name.length) / 2
        }
        // Capacity guard (not a stub): if the tool catalog alone cannot fit the model's
        // input window, sending it guarantees litertlm's "Input token ids are too long".
        // Drop tools as a whole (logged) so the turn still runs; they are kept whenever
        // they fit. Low Context Mode (the user toggle) is what normally keeps them small.
        var providerToolDefs = toolDefs
        if (toolTokenEstimate >= inputBudget) {
            Log.d(TAG, "Tools dropped: ${toolDefs.size} defs (~$toolTokenEstimate tokens) exceed input window $inputBudget; continuing without tools")
            providerToolDefs = emptyList()
            toolTokenEstimate = 0
        }
        if (providerToolDefs.isNotEmpty()) {
            Log.d(TAG, "Tools: ${providerToolDefs.size} defs, ~${toolTokenEstimate} tokens (Low Context Mode governs size)")
        }

        val toolProviders = providerToolDefs.mapNotNull { toolDef ->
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

                    override fun execute(paramsJsonString: String): String = ""
                }
                tool(openApiTool)
            } catch (e: Exception) {
                DebugLog.w(TAG, "Failed to adapt tool", e)
                null
            }
        }

        val genId = generationRunId.incrementAndGet()
        val toolChars = config.tools?.sumOf { t -> t.function.parameters.toString().length + t.function.description.length + t.function.name.length } ?: 0
        Log.d(TAG, "GEN[$genId] start: modelLimit=$activeOutputLimit residentReused=${residentPath == modelFile.canonicalPath} engineHash=${System.identityHashCode(engine)} cacheEntries=${context?.cacheDir?.listFiles()?.size} tools=${config.tools?.size} toolChars=$toolChars sysChars=${config.systemPrompt?.length}")

        val nonSystemMessages = messages.filter {
            it.text.isNotBlank() || it.images.isNotEmpty() || it.toolCall != null
        }
        val priorMessages = if (nonSystemMessages.isNotEmpty()) nonSystemMessages.dropLast(1) else emptyList()
        val lastMessage = nonSystemMessages.lastOrNull()

        // --- Fit the prompt into the model's real context window ------------------------
        // inputBudget / modelLimit / estimateTextTokens are computed before tool
        // selection above; trim the history against the remaining window (tools have
        // already claimed toolTokenEstimate of it).
        fun chatPromptTokenEstimate(turns: List<ChatMessage>): Int =
            estimateTextTokens(config.systemPrompt.orEmpty()) + toolTokenEstimate +
                turns.sumOf { m ->
                    estimateTextTokens(m.text) +
                        (if (config.includeImages && activeHasVision) m.images.size * visionTokensPerImage else 0)
                } +
                estimateTextTokens(lastMessage?.text) +
                (if (config.includeImages && activeHasVision) (lastMessage?.images?.size ?: 0) * visionTokensPerImage else 0)
        var trimmedHistory = priorMessages
        Log.d(
            TAG,
            "Trim probe: messages=${messages.size} prior=${priorMessages.size} " +
                "totalChars=${priorMessages.sumOf { it.text.length }} " +
                "lastChars=${lastMessage?.text?.length} sysChars=${config.systemPrompt?.length ?: 0} " +
                "estimate(chars/2)=${chatPromptTokenEstimate(priorMessages)} budget=$inputBudget " +
                "modelLimit=$modelLimit clampedOutput=$clampedOutput " +
                "nonTextPrior=${priorMessages.count { it.toolCall != null }} imagesPrior=${priorMessages.sumOf { it.images.size }}",
        )
        // top-3 largest prior texts by char count (find where tokens hide)
        priorMessages.sortedByDescending { it.text.length }.take(3).forEachIndexed { i, m ->
            Log.d(TAG, "  Trim big[${i}]: ${m.text.length} chars participant=${m.participant} toolCall=${m.toolCall != null} imgs=${m.images.size}")
        }
        while (chatPromptTokenEstimate(trimmedHistory) > inputBudget && trimmedHistory.isNotEmpty()) {
            trimmedHistory = trimmedHistory.drop(1)
        }
        val droppedCount = priorMessages.size - trimmedHistory.size
        if (droppedCount > 0) {
            Log.d(TAG, "Dropped $droppedCount oldest turn(s) to fit model context (input budget $inputBudget of limit $modelLimit, dropped ${priorMessages.size}->${trimmedHistory.size})")
        } else {
            Log.d(TAG, "Trim probe: no turns dropped; final estimate=${chatPromptTokenEstimate(trimmedHistory)} budget=$inputBudget kept=${trimmedHistory.size}")
        }
        var lastText = lastMessage?.text.orEmpty()
        val fixedPromptCost =
            estimateTextTokens(config.systemPrompt.orEmpty()) + toolTokenEstimate +
                trimmedHistory.sumOf { m ->
                    estimateTextTokens(m.text) +
                        (if (config.includeImages && activeHasVision) m.images.size * visionTokensPerImage else 0)
                } + 8
        if (fixedPromptCost + estimateTextTokens(lastText) > inputBudget && lastText.isNotEmpty()) {
            val maxChars = ((inputBudget - fixedPromptCost).coerceAtLeast(4)) * 4
            if (lastText.length > maxChars) {
                Log.d(TAG, "Truncated last message ${lastText.length} chars -> $maxChars (input budget $inputBudget)")
                lastText = lastText.take(maxChars)
            } else {
                Log.d(TAG, "No last-text truncation: len=${lastText.length} maxChars=$maxChars fixedPromptCost=$fixedPromptCost")
            }
        }
        Log.d(TAG, "Trim result after sentinel: lastChars=${lastText.length} kept=${trimmedHistory.size} keptChars=${trimmedHistory.sumOf { it.text.length }} finalEstimate=${chatPromptTokenEstimate(trimmedHistory) - estimateTextTokens(lastMessage?.text) + estimateTextTokens(lastText)}")

        // --- Serialize engine use: LiteRT-LM sessions on one engine are not safe for
        // concurrent senders; interleaved conversations were observed carrying a stale
        // large input count ("Input token ids are too long" even for a tiny prompt).
        generationMutex.withLock {
        // --- Recycle the engine before its accumulated KV overflows the model limit ----
        val sentEstimate = fixedPromptCost + estimateTextTokens(lastText)
        val fedLimit = (modelLimit * 0.8f).toInt().coerceAtLeast(256)
        if (engineFedEstimateTokens + sentEstimate > fedLimit && engineFedEstimateTokens > 0) {
            Log.d(TAG, "Resetting LiteRT engine: fed=$engineFedEstimateTokens + send=$sentEstimate >= 80% limit=$modelLimit")
            engineMutex.withLock {
                runCatching { residentEngine?.close() }
                residentEngine = null
                residentPath = null
                activeHasVision = false
                activeHasAudio = false
            }
            val freshEngine = engineMutex.withLock {
                load(modelFile, modelConfig.maxTokens, modelConfig.backend, context)
            }
            if (freshEngine == null) {
                val detail = lastErrorMessage ?: "Unknown initialization error"
                emit(StreamEvent.Error(GenerationError.LocalModel("Failed to reload LiteRT engine (context reset): $detail")))
                return@flow
            }
            engine = freshEngine
            engineFedEstimateTokens = 0
        }
        engineFedEstimateTokens += sentEstimate

        val historyMessages = trimmedHistory.mapNotNull { chatMsg ->
            when (chatMsg.participant) {
                Participant.USER -> {
                    val contents = mutableListOf<Content>()
                    if (chatMsg.text.isNotBlank()) contents.add(Content.Text(chatMsg.text))
                    if (activeHasVision) {
                        for (img in chatMsg.images) {
                            if (File(img).exists()) contents.add(Content.ImageFile(img))
                        }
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
            maxOutputToken = clampedOutput,
            // LFM2.5 has no thinking tokens; forcing ThinkingConfig on a non-thinking model
            // corrupts generation (obs: "Thinking budget set but thinking_end_token_ids empty").
            thinkingConfig = null,
        )

        val conversation = try {
            Log.d(TAG, "GEN[$genId] create conversation: fed=$engineFedEstimateTokens sendEst=$sentEstimate maxOutput=$clampedOutput tools=${providerToolDefs.size} toolTokens=$toolTokenEstimate messages=${historyMessages.size}")
            engine.createConversation(convConfig)
        } catch (t: Throwable) {
            emit(StreamEvent.Error(GenerationError.LocalModel("Failed to create LiteRT conversation: ${t.message}")))
            return@flow
        }

        val lastMsgContent = mutableListOf<Content>()
        if (lastMessage != null) {
            val textParts = mutableListOf<String>()
            if (lastText.isNotBlank()) {
                textParts.add(lastText)
            }
            if (config.includeImages) {
                if (activeHasVision) {
                    for (img in lastMessage.images) {
                        if (File(img).exists()) lastMsgContent.add(Content.ImageFile(img))
                    }
                } else if (lastMessage.images.isNotEmpty()) {
                    for (img in lastMessage.images) {
                        val imgFile = File(img)
                        if (imgFile.exists()) {
                            textParts.add("[Attached image: ${imgFile.name} (model running in text-only mode)]")
                        }
                    }
                }
            }
            if (textParts.isNotEmpty()) {
                lastMsgContent.add(0, Content.Text(textParts.joinToString("\n\n")))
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
        val inputTokens = (lastText.length / 4) + 10 + (config.systemPrompt?.length ?: 0) / 4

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
            DebugLog.e(TAG, "Error during LiteRT generation", t)
            emit(StreamEvent.Error(GenerationError.LocalModel("LiteRT execution error: ${t.message}")))
        } finally {
            try {
                conversation.close()
            } catch (_: Throwable) {
            }
        }
        } // generationMutex.withLock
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
                DebugLog.e(TAG, "Audio transcription failed", t)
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
            activeHasVision = false
            activeHasAudio = false
        }
    }
}
