package com.newoether.agora.viewmodel

import com.newoether.agora.api.ToolDefinition
import com.newoether.agora.api.ToolFunction
import com.newoether.agora.api.ToolParameters
import com.newoether.agora.api.util.ContextTokenEstimator
import com.newoether.agora.data.ShellDeviceConfig
import com.newoether.agora.model.RunEffectIdentity
import com.newoether.agora.tool.AskUserToolProvider
import com.newoether.agora.tool.HistorySearchAccess
import com.newoether.agora.tool.ImageGenerationSettings
import com.newoether.agora.tool.SessionToolGroup
import com.newoether.agora.tool.ShellToolProvider
import com.newoether.agora.tool.ToolExecutionEvent
import com.newoether.agora.tool.ToolProvider
import com.newoether.agora.tool.WebSearchAccess
import com.newoether.agora.tool.WebSearchToolProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationToolAccessTest {
    private val extension = object : ToolProvider {
        override fun handles(name: String) = name == "sample_read"
        override fun definitions(ctx: GenerationContext) = listOf(
            ToolDefinition(function = ToolFunction("sample_read", "Read", ToolParameters(properties = emptyMap()))),
        )
        override suspend fun execute(name: String, arguments: String, ctx: GenerationContext) = "first"
        override fun executeEvents(name: String, arguments: String, ctx: GenerationContext) = flow {
            emit(ToolExecutionEvent.Completed(requireNotNull(ctx.toolEffectIdentity).runId))
            emit(ToolExecutionEvent.Progress("late"))
            emit(ToolExecutionEvent.Completed("second"))
        }
    }

    @Test
    fun lowContextSelectorAndDispatchShareSchemasAndCostAcrossSwitches() {
        val executor = GenerationToolExecutor.forTest(
            listOf(ShellToolProvider(), WebSearchToolProvider(), AskUserToolProvider(AskUserController()), extension),
        )
        val model = "OpenAI:gpt-5"
        for (shell in listOf(true, false)) for (web in listOf(true, false)) {
            val context = GenerationContext(
                shellEnabled = shell, sandboxEnabled = true, webSearchEnabled = web, askUserEnabled = true,
                disabledToolGroups = setOf("terminal", "web", "ask_user", "unknown"),
            )
            val groups = executor.sessionToolGroups(context, lowContextMode = true)
            val actual = executor.minimalDefinitions(context)
            assertEquals(actual, groups.values.flatten())
            val names = actual.map { it.function.name }
            assertEquals(shell, "shell_exec" in names)
            assertEquals(web, "web_search" in names)
            assertFalse("ask_user" in names)
            assertFalse("sample_read" in names)
            val estimate = ContextTokenEstimator.forModel(model)
                .estimateFixedComposition(systemPrompt = null, tools = actual).toolTokens
            val preview = SessionToolCatalog.build(model, context, groups, lowContextMode = true)
            assertEquals(actual.size, preview.enabledToolCount)
            assertTrue(kotlin.math.abs(estimate - preview.enabledToolTokens) <= 2)
            val normal = executor.definitions(context).map { it.function.name }
            assertTrue("sample_read" in normal)
            assertFalse("ask_user" in normal)
            assertEquals("ask_user", executor.sessionToolGroups(context)
                .getValue(SessionToolGroup.ASK_USER).single().function.name)
        }
    }

    @Test
    fun repeatedCompletionCannotReplaceTheAuthorizedResultOrPublishLateProgress() = runTest {
        val executor = GenerationToolExecutor.forTest(listOf(extension))
        val identity = RunEffectIdentity("c", 1L, "run", 2, "batch")
        val events = mutableListOf<ToolExecutionEvent>()
        val result = executor.execute(
            AuthorizedToolCall(identity, "call", "sample_read", "{}", GenerationContext(), setOf("sample_read")),
        ) { events += it }
        assertEquals(identity, result.batchIdentity)
        assertEquals("call", result.callId)
        assertEquals("run", result.result.text)
        assertEquals(ToolExecutionEvent.Completed("run"), events.single())
    }

    @Test
    fun sharedShellChecksEachAdmittedDeviceAgainAfterOverlappingApprovals() = runTest {
        val provider = ShellToolProvider()
        val first = ShellDeviceConfig(name = "one", serverUrl = "http://127.0.0.1:1")
        val second = first.copy(id = "another", name = "two")
        var current = listOf(first, second)
        val pending = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val prompts = mutableMapOf<String, String>()
        provider.confirm = { target, _, conversation, _, _ ->
            prompts[requireNotNull(conversation)] = target
            if (prompts.size == 2) pending.complete(Unit)
            release.await()
            true
        }
        fun launchCall(chat: String, device: ShellDeviceConfig) = async {
            val context = GenerationContext(
                conversationId = chat, shellEnabled = true, shellDevices = listOf(device),
                currentShellDevices = { current },
            )
            provider.execute("shell_exec", """{"command":"echo unused","timeout_ms":1000}""", context)
        }
        val a = launchCall("a", first)
        val b = launchCall("b", second)
        pending.await()
        current = listOf(first.copy(enabled = false), second.copy(apiKey = "changed"))
        release.complete(Unit)
        assertTrue(a.await().contains("denied"))
        assertTrue(b.await().contains("denied"))
        assertEquals(mapOf("a" to "one", "b" to "two"), prompts)
    }

    @Test
    fun searchAndImageScopesExposeOnlyTheirOwnCredentials() {
        val snapshot = GenerationContext(
            webSearchProvider = "tavily", webSearchApiKeys = mapOf("tavily" to "selected", "other" to "unrelated"),
            imageGenApiKey = "image", embeddingApiKey = "embedding", transcriptionApiKey = "transcription",
            currentShellDevices = { error("Unrelated tools may not inspect devices") },
        )
        assertEquals("selected", WebSearchAccess(snapshot).apiKey)
        assertEquals("image", ImageGenerationSettings(snapshot).imageGenApiKey)
        assertEquals("embedding", HistorySearchAccess(snapshot).semantic.embeddingApiKey)
    }
}
