package com.newoether.agora.viewmodel

import com.newoether.agora.api.OpenAiMessage
import com.newoether.agora.api.ToolDefinition
import com.newoether.agora.api.ToolFunction
import com.newoether.agora.api.ToolParameters
import com.newoether.agora.api.ToolProperty
import com.newoether.agora.api.captureProviderRequest
import com.newoether.agora.api.openai.CustomOpenAiProvider
import com.newoether.agora.api.util.prepareMessages
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.AttachmentItem
import com.newoether.agora.model.AttachmentMeta
import com.newoether.agora.model.ImageArtifact
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.util.Constants
import com.newoether.agora.api.util.ContextTokenEstimator
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationApiPathBuilderTest {
    @Test fun endpointCredentialsAreNotRenderedInSnapshotDiagnostics() {
        val config = generationConfig().copy(endpoint = GenerationEndpoint("sensitive-api-key", "private-url"))
        assertFalse(config.toString().contains("sensitive-api-key"))
        assertFalse(config.toString().contains("private-url"))
    }

    @Test
    fun `caller snapshot produces compact-bounded path and exact provider config`() = runTest {
        val repository = mockk<ConversationRepository>(relaxed = true)
        val builder = GenerationApiPathBuilder(
            conversations = repository,
            generationErrorFormatter = { it },
            toolDefinitions = { listOf(toolDefinition()) },
        )
        val compact = message("${Constants.COMPACT_MSG_PREFIX}boundary", parentId = "old", sequence = 1)
        val user = message("user", parentId = compact.id, sequence = 2, participant = Participant.USER)
        val model = message("model", parentId = user.id, sequence = 3)

        val path = builder.build(
            GenerationApiPathRequest(
                parentId = model.id,
                conversationId = "conversation",
                config = generationConfig().let { source ->
                    source.copy(
                        providerOptions = source.providerOptions.copy(
                            anthropicCacheEnabled = false,
                            anthropicCacheTtl = "5m",
                        ),
                    )
                },
                context = ToolAdmission(),
                loadedMessages = listOf(message("old", null, 0), compact, user, model),
            ),
        )

        assertEquals(listOf(compact.id, user.id, model.id), path.messages.map { it.id })
        assertEquals("model-id", path.providerConfig.modelId)
        assertFalse(path.providerConfig.anthropicCacheEnabled)
        assertEquals("5m", path.providerConfig.anthropicCacheTtl)
        assertEquals("system", path.providerConfig.systemPrompt)
        assertEquals(listOf(toolDefinition()), path.providerConfig.tools)
        assertEquals(
            generationConfig().maxContextWindow -
                ContextTokenEstimator.estimateFixed("system", listOf(toolDefinition())),
            path.providerConfig.maxContextWindow,
        )
    }

    @Test
    fun `low context mode keeps only the minimal tool families and prices them`() = runTest {
        val repository = mockk<ConversationRepository>(relaxed = true)
        var fullDefinitionReads = 0
        val minimal = toolDefinition()
        val builder = GenerationApiPathBuilder(
            conversations = repository,
            generationErrorFormatter = { it },
            toolDefinitions = object : GenerationToolDefinitionSource {
                override fun definitions(context: ToolAdmission): List<ToolDefinition> {
                    fullDefinitionReads++
                    error("Low Context Mode must not read the full tool set")
                }

                override fun minimalDefinitions(context: ToolAdmission): List<ToolDefinition> =
                    listOf(minimal)
            },
        )
        val user = message("user", null, 0, Participant.USER)
        val config = generationConfig().let { source ->
            source.copy(
                prompt = source.prompt.copy(effectiveSystemPrompt = null),
                lowContextModeEnabled = true,
            )
        }

        val path = builder.build(
            GenerationApiPathRequest(
                parentId = user.id,
                conversationId = "conversation",
                config = config,
                context = ToolAdmission(),
                loadedMessages = listOf(user),
            ),
        )

        assertEquals(0, fullDefinitionReads)
        assertEquals(null, path.providerConfig.systemPrompt)
        assertEquals(listOf(minimal), path.providerConfig.tools)
        assertEquals(
            config.maxContextWindow -
                ContextTokenEstimator.estimateFixed(null, listOf(minimal)),
            path.providerConfig.maxContextWindow,
        )
    }
    @Test
    fun `deepseek chat with tools enables ordinary reasoning accounting`() = runTest {
        val repository = mockk<ConversationRepository>(relaxed = true)
        val user = message("user", null, 0, Participant.USER)
        suspend fun build(config: GenerationConfig, withTools: Boolean = true) =
            GenerationApiPathBuilder(
                conversations = repository,
                generationErrorFormatter = { it },
                toolDefinitions = { if (withTools) listOf(toolDefinition()) else emptyList() },
            ).build(
                GenerationApiPathRequest(
                    parentId = user.id,
                    conversationId = "conversation",
                    config = config,
                    context = ToolAdmission(),
                    loadedMessages = listOf(user),
                ),
            ).providerConfig.includeAssistantReasoning
        val deepSeek = generationConfig(Constants.PROVIDER_DEEPSEEK).let { source ->
            source.copy(
                modelId = "deepseek-chat",
                reasoning = source.reasoning.copy(thinkingEnabled = true),
            )
        }
        assertTrue(build(deepSeek))
        assertTrue(build(deepSeek.copy(providerName = "Relay")))
        assertFalse(build(deepSeek, withTools = false))
        assertFalse(build(deepSeek.copy(
            providerOptions = deepSeek.providerOptions.copy(responsesApiEnabled = true),
        )))
        assertFalse(build(deepSeek.copy(reasoning = deepSeek.reasoning.copy(thinkingEnabled = false))))
    }

    @Test
    fun `replay reasoning setting forces reasoning accounting without deepseek policy`() = runTest {
        val repository = mockk<ConversationRepository>(relaxed = true)
        val user = message("user", null, 0, Participant.USER)
        val config = generationConfig("Custom").let { source ->
            source.copy(
                modelId = "plain-model",
                reasoning = source.reasoning.copy(
                    thinkingEnabled = false,
                    replayReasoningInHistory = true,
                ),
            )
        }
        val path = GenerationApiPathBuilder(
            conversations = repository,
            generationErrorFormatter = { it },
            toolDefinitions = { emptyList() },
        ).build(
            GenerationApiPathRequest(
                parentId = user.id,
                conversationId = "conversation",
                config = config,
                context = ToolAdmission(),
                loadedMessages = listOf(user),
            ),
        )

        assertTrue(path.providerConfig.includeAssistantReasoning)
        assertTrue(path.providerConfig.replayReasoningInHistory)
    }

    @Test
    fun `nearest normally completed compact on the parent chain is the context boundary`() = runTest {
        val repository = mockk<ConversationRepository>(relaxed = true)
        val builder = GenerationApiPathBuilder(
            conversations = repository,
            generationErrorFormatter = { it },
            toolDefinitions = { emptyList() },
        )

        for (invalidStatus in listOf(
            MessageStatus.ERROR,
            MessageStatus.STOPPED,
            MessageStatus.SENDING,
            MessageStatus.THINKING,
        )) {
            val old = message("old-$invalidStatus", null, 0, Participant.USER)
            val successful = message(
                "${Constants.COMPACT_MSG_PREFIX}successful-$invalidStatus",
                old.id,
                1,
            )
            val middle = message("middle-$invalidStatus", successful.id, 2, Participant.USER)
            val invalid = message(
                "${Constants.COMPACT_MSG_PREFIX}invalid-$invalidStatus",
                middle.id,
                3,
            ).copy(status = invalidStatus)
            val latest = message("latest-$invalidStatus", invalid.id, 4, Participant.USER)

            val path = builder.build(
                GenerationApiPathRequest(
                    parentId = latest.id,
                    conversationId = "conversation",
                    config = generationConfig(),
                    context = ToolAdmission(),
                    loadedMessages = listOf(old, successful, middle, invalid, latest),
                ),
            )

            assertEquals(successful.id, path.messages.first().id)
            assertTrue(path.messages.none { it.id == old.id })
            val prepared = prepareMessages(path.messages, path.providerConfig.maxContextWindow)
            assertEquals("context_summary_${successful.id}", prepared.first().id)
            assertTrue(prepared.none { it.id == invalid.id })
        }
    }

    @Test
    fun `blank successful Compact still excludes every older ancestor`() = runTest {
        val repository = mockk<ConversationRepository>(relaxed = true)
        val builder = GenerationApiPathBuilder(
            conversations = repository,
            generationErrorFormatter = { it },
            toolDefinitions = { emptyList() },
        )
        val old = message("old", null, 0, Participant.USER)
        val compact = message(
            "${Constants.COMPACT_MSG_PREFIX}blank",
            old.id,
            1,
        ).copy(text = "")
        val latest = message("latest", compact.id, 2, Participant.USER)

        val path = builder.build(
            GenerationApiPathRequest(
                parentId = latest.id,
                conversationId = "conversation",
                config = generationConfig(),
                context = ToolAdmission(),
                loadedMessages = listOf(old, compact, latest),
            ),
        )

        assertEquals(listOf(compact.id, latest.id), path.messages.map { it.id })
        assertTrue(path.messages.none { it.id == old.id })
    }

    @Test
    fun `stopped run keeps its partial answer on the assistant and moves the annotation to the user side`() = runTest {
        val repository = mockk<ConversationRepository>(relaxed = true)
        val builder = GenerationApiPathBuilder(
            conversations = repository,
            generationErrorFormatter = { it },
            toolDefinitions = { emptyList() },
        )
        val oldUser = message("old-user", null, 0, Participant.USER)
        val stoppedModel = message("stopped-model", oldUser.id, 1)
            .copy(text = "partial answer", status = MessageStatus.STOPPED, runId = "old-run")
        val queuedUser = message("queued-user", stoppedModel.id, 0, Participant.USER)
            .copy(text = "first guidance\n\nsecond guidance", runId = "fresh-run")
        val placeholder = message("placeholder", queuedUser.id, 1)
            .copy(text = "", status = MessageStatus.SENDING, runId = "fresh-run")

        val path = builder.build(
            GenerationApiPathRequest(
                parentId = placeholder.parentId,
                conversationId = "conversation",
                config = generationConfig(),
                context = ToolAdmission(),
                loadedMessages = listOf(oldUser, stoppedModel, queuedUser, placeholder),
            ),
        )

        assertEquals(
            listOf(oldUser.id, stoppedModel.id, "api_interrupt_notice_stopped-model", queuedUser.id),
            path.messages.map { it.id },
        )
        assertEquals(Participant.MODEL, path.messages[1].participant)
        assertEquals("partial answer", path.messages[1].text)
        assertFalse(path.messages[1].text.contains("<generation_interrupted"))
        assertEquals(Participant.USER, path.messages[2].participant)
        assertEquals("<generation_interrupted reason=\"stopped\" />", path.messages[2].text)
        val projected = projectGenerationInputMessages(
            messages = path.messages,
            includeImages = true,
            userPrepend = path.providerConfig.userPrepend,
            userPostpend = path.providerConfig.userPostpend,
        )
        val request = captureProviderRequest(
            provider = CustomOpenAiProvider("provider", "https://example.test/v1"),
            messages = prepareMessages(projected, path.providerConfig.maxContextWindow),
            // These wire assertions cover conversation turns without a system message.
            config = path.providerConfig.copy(systemPrompt = null),
        )
        val wire = Json.decodeFromJsonElement<List<OpenAiMessage>>(request.getValue("messages"))
        val wireText = wire.flatMap { it.content.orEmpty() }.mapNotNull { it.text }.joinToString("\n")

        assertEquals(listOf("user", "assistant", "user", "user"), wire.map { it.role })
        assertEquals(1, Regex(Regex.escape("partial answer")).findAll(wireText).count())
        assertEquals(1, Regex(Regex.escape("first guidance")).findAll(wireText).count())
        assertEquals(1, Regex(Regex.escape("second guidance")).findAll(wireText).count())
        assertEquals(
            1,
            Regex(Regex.escape("<generation_interrupted reason=\"stopped\" />")).findAll(wireText).count(),
        )
        // The annotation rides on a user turn; the assistant answer stays free of it.
        val tagged = wire.filter { msg ->
            msg.content.orEmpty().any { it.text.orEmpty().contains("<generation_interrupted") }
        }
        assertEquals(listOf("user"), tagged.map { it.role })
    }

    @Test
    fun `failed run sends the formatted error once on a user-side notice`() = runTest {
        val repository = mockk<ConversationRepository>(relaxed = true)
        val displayedError = "Displayed provider failure"
        val builder = GenerationApiPathBuilder(
            conversations = repository,
            generationErrorFormatter = { displayedError },
            toolDefinitions = { emptyList() },
        )
        val rawError = """Network error (403): {"balance":0.57,"code":"INSUFFICIENT_BALANCE"}"""
        val oldUser = message("old-user", null, 0, Participant.USER)
        val failedModel = message("failed-model", oldUser.id, 1)
            .copy(
                text = "",
                status = MessageStatus.ERROR,
                runId = "old-run",
                toolCallJson =
                    """[{"type":"error","content":"Network error (403): {\"balance\":0.57,\"code\":\"INSUFFICIENT_BALANCE\"}"}]""",
            )
        val followUp = message("follow-up", failedModel.id, 0, Participant.USER)
            .copy(text = "continue", runId = "fresh-run")
        val placeholder = message("placeholder", followUp.id, 1)
            .copy(text = "", status = MessageStatus.SENDING, runId = "fresh-run")

        val path = builder.build(
            GenerationApiPathRequest(
                parentId = placeholder.parentId,
                conversationId = "conversation",
                config = generationConfig(),
                context = ToolAdmission(),
                loadedMessages = listOf(oldUser, failedModel, followUp, placeholder),
            ),
        )

        // The failed row had no visible answer, so only its user-side notice remains.
        assertTrue(path.messages.none { it.id == failedModel.id })
        assertEquals(
            listOf(oldUser.id, "api_interrupt_notice_failed-model", followUp.id),
            path.messages.map { it.id },
        )
        val notice = path.messages[1]
        assertEquals(Participant.USER, notice.participant)
        assertEquals(1, Regex(Regex.escape(displayedError)).findAll(notice.text).count())
        assertFalse(notice.text.contains(rawError))
        assertEquals(
            1,
            Regex(Regex.escape("<generation_interrupted reason=\"error\">")).findAll(notice.text).count(),
        )
        val request = captureProviderRequest(
            provider = CustomOpenAiProvider("provider", "https://example.test/v1"),
            messages = prepareMessages(path.messages, path.providerConfig.maxContextWindow),
            // These wire assertions cover conversation turns without a system message.
            config = path.providerConfig.copy(systemPrompt = null),
        )
        val wire = Json.decodeFromJsonElement<List<OpenAiMessage>>(request.getValue("messages"))
        assertEquals(listOf("user", "user", "user"), wire.map { it.role })
        val wireText = wire.flatMap { it.content.orEmpty() }.mapNotNull { it.text }.joinToString("\n")
        assertEquals(1, Regex(Regex.escape(displayedError)).findAll(wireText).count())
        assertFalse(wireText.contains(rawError))
    }

    @Test
    fun `failed compact is not a request boundary`() = runTest {
        val repository = mockk<ConversationRepository>(relaxed = true)
        val builder = GenerationApiPathBuilder(
            conversations = repository,
            generationErrorFormatter = { it },
            toolDefinitions = { emptyList() },
        )
        val old = message("old", null, 0, participant = Participant.USER)
        val failed = message(
            "${Constants.COMPACT_MSG_PREFIX}failed",
            parentId = old.id,
            sequence = 1,
        ).copy(status = MessageStatus.ERROR)
        val user = message("user", failed.id, 2, Participant.USER)
        val model = message("model", user.id, 3)

        val path = builder.build(
            GenerationApiPathRequest(
                parentId = model.id,
                conversationId = "conversation",
                config = generationConfig(),
                context = ToolAdmission(),
                loadedMessages = listOf(old, failed, user, model),
            ),
        )

        assertTrue(path.messages.any { it.id == old.id })
        assertTrue(path.messages.any { it.id == failed.id && it.text == failed.text })
        assertEquals("user", path.messages.single { it.id == user.id }.text)
    }

    @Test
    fun `production path delegates to the canonical selected context loader`() = runTest {
        val repository = mockk<ConversationRepository>()
        val contextLoader = mockk<DurableSelectedContextLoader>()
        val providerMessage = ChatMessage(
            id = "user",
            text = "question",
            participant = Participant.USER,
            status = MessageStatus.SUCCESS,
        )
        coEvery { contextLoader.load(any()) } returns DurableSelectedContext(
            messages = listOf(providerMessage),
            entities = emptyList(),
        )
        val builder = GenerationApiPathBuilder(
            conversations = repository,
            generationErrorFormatter = { it },
            contextLoader = contextLoader,
            toolDefinitions = { emptyList() },
        )

        val path = builder.build(
            GenerationApiPathRequest(
                parentId = "user",
                conversationId = "conversation",
                config = generationConfig(),
                context = ToolAdmission(),
            ),
        )

        assertEquals(listOf(providerMessage), path.messages)
        coVerify(exactly = 1) {
            contextLoader.load(match { request ->
                request.anchorMessageId == "user" &&
                    !request.followSelectedBranch
            })
        }
    }

    @Test
    fun `session identity is scoped independently of the prompt cache switch`() = runTest {
        val repository = mockk<ConversationRepository>(relaxed = true)
        val builder = GenerationApiPathBuilder(
            conversations = repository,
            generationErrorFormatter = { it },
            toolDefinitions = { emptyList() },
        )
        val message = message("user", null, 0, Participant.USER)

        val enabled = builder.build(
            GenerationApiPathRequest(
                parentId = message.id,
                conversationId = "conversation",
                config = generationConfig("OpenAI Compatible").let { source ->
                    source.copy(
                        providerOptions = source.providerOptions.copy(promptCacheKeyEnabled = true),
                    )
                },
                context = ToolAdmission(),
                loadedMessages = listOf(message),
            ),
        )
        val disabled = builder.build(
            GenerationApiPathRequest(
                parentId = message.id,
                conversationId = "conversation",
                config = generationConfig("OpenAI Compatible"),
                context = ToolAdmission(),
                loadedMessages = listOf(message),
            ),
        )

        assertEquals("conversation", enabled.providerConfig.promptCacheKey)
        assertEquals(null, disabled.providerConfig.promptCacheKey)
        assertEquals(null, enabled.providerConfig.sessionId)
        suspend fun session(provider: String, id: String) = builder.build(
            GenerationApiPathRequest(
                parentId = message.id,
                conversationId = id,
                config = generationConfig(provider),
                context = ToolAdmission(),
                loadedMessages = listOf(message),
            ),
        ).providerConfig.sessionId
        assertEquals("first", session(Constants.PROVIDER_CHATGPT, "first"))
        assertEquals("second", session(Constants.PROVIDER_CHATGPT, "second"))
        assertEquals("first", session(Constants.PROVIDER_OPENCODE_GO, "first"))
        assertEquals("first", session(Constants.PROVIDER_OPENCODE_ACCOUNT, "first"))
        assertEquals("first", session(Constants.PROVIDER_COMMAND_CODE, "first"))
        assertEquals("second", session(Constants.PROVIDER_COMMAND_CODE, "second"))
        assertEquals(null, session(Constants.PROVIDER_OPENAI, "first"))
    }

    @Test
    fun `transcription enabled requests preserve all undescribed image occurrences`() = runTest {
        val builder = GenerationApiPathBuilder(
            conversations = mockk<ConversationRepository>(relaxed = true),
            generationErrorFormatter = { it },
            toolDefinitions = { emptyList() },
        )
        val pending = ImageArtifact("pending.jpg", "image/jpeg", 100L, 1_000, 1_000)
        val user = message("user", null, 0, Participant.USER).copy(
            images = listOf("described.jpg", pending.path),
            attachmentMeta = Json.encodeToString(AttachmentMeta(listOf(
                AttachmentItem(type = "image", imageIndex = 0, transcription = "stored description"),
                AttachmentItem(type = "image", imageIndex = 1, imageArtifacts = listOf(pending)),
            ))),
        )
        val path = builder.build(GenerationApiPathRequest(
            parentId = user.id, conversationId = "conversation",
            config = generationConfig().copy(modelId = "OpenAI:claude-sonnet-4-5"),
            context = ToolAdmission(),
                imageTranscriptionEnabled = true,
            loadedMessages = listOf(user),
        ))
        assertTrue(path.providerConfig.includeImages)
        assertEquals(listOf(pending.path), path.messages.single().images)
        assertEquals(0, path.messages.single().attachmentMeta!!.items[1].imageIndex)
        val projected = projectGenerationInputMessages(
            path.messages, path.providerConfig.includeImages, null, null,
        )
        assertEquals(listOf(pending.path), projected.single().images)
        assertTrue(projected.single().text.contains("stored description"))
    }

    private fun generationConfig(providerName: String = "provider") = GenerationConfig(
        providerName = providerName,
        modelId = "model-id",
        endpoint = GenerationEndpoint(
            apiKey = "key",
            baseUrl = null,
        ),
        prompt = GenerationPrompt(
            effectiveSystemPrompt = "system",
        ),
        providerOptions = GenerationProviderOptions(
            codeExecutionEnabled = false,
            googleSearchEnabled = false,
        ),
        reasoning = GenerationReasoning(
            thinkingEnabled = false,
        ),
    )

    private fun toolDefinition() = ToolDefinition(
        function = ToolFunction(
            name = "test_tool",
            description = "Test tool",
            parameters = ToolParameters(
                properties = mapOf(
                    "value" to ToolProperty(
                        type = "string",
                        description = "Test value",
                    )
                ),
                required = listOf("value"),
            ),
        ),
    )

    private fun message(
        id: String,
        parentId: String?,
        sequence: Long,
        participant: Participant = Participant.MODEL,
    ) = MessageEntity(
        id = id,
        conversationId = "conversation",
        parentId = parentId,
        text = id,
        status = MessageStatus.SUCCESS,
        participant = participant,
        timestamp = sequence,
        modelName = "model-id",
        runId = "run",
        runSequence = sequence,
    )
}
