package com.newoether.agora.viewmodel

import com.newoether.agora.data.EmbeddingModelConfig
import com.newoether.agora.data.EmbeddingModelType
import com.newoether.agora.tool.AskUserGrant
import com.newoether.agora.tool.ScopedToolProvider
import com.newoether.agora.tool.ToolProjection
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
import com.newoether.agora.tool.WebSearchAccess
import com.newoether.agora.tool.WebSearchToolProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationToolAccessTest {
    private val extension = object : ScopedToolProvider<RunEffectIdentity?>(ToolProjection.identity) {
        override fun handles(name: String) = name == "sample_read"
        override fun definitions(ctx: RunEffectIdentity?) = listOf(
            ToolDefinition(function = ToolFunction("sample_read", "Read", ToolParameters(properties = emptyMap()))),
        )
        override suspend fun execute(name: String, arguments: String, ctx: RunEffectIdentity?) = "first"
        override fun executeEvents(name: String, arguments: String, ctx: RunEffectIdentity?) = flow {
            emit(ToolExecutionEvent.Completed(requireNotNull(ctx).runId))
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
            val context = ToolAdmission(
                shell = ShellGrant(shellEnabled = shell, sandboxEnabled = true),
                web = WebSearchAccess(webSearchEnabled = web),
                actions = InteractiveToolGrants(
                    ask = AskUserGrant(askUserEnabled = true),
                ),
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
            AuthorizedToolCall(identity, "call", "sample_read", "{}", ToolAdmission(), setOf("sample_read")),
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
            val context = ShellToolAccess(
                ShellGrant(shellEnabled = true, shellDevices = listOf(device), currentShellDevices = { current }),
                conversationId = chat,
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
    fun cancellingOneCallNeverReassignsItsIdentityToAnOverlappingCall() = runTest {
        val arrived = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val identities = mutableListOf<RunEffectIdentity>()
        val provider = object : ScopedToolProvider<RunEffectIdentity?>(ToolProjection.identity) {
            override fun handles(name: String) = name == "sample_read"
            override fun definitions(ctx: RunEffectIdentity?): List<ToolDefinition> {
                check(ctx == null)
                return extension.definitions(ctx)
            }
            override suspend fun execute(name: String, arguments: String, ctx: RunEffectIdentity?): String {
                identities += requireNotNull(ctx)
                if (identities.size == 2) arrived.complete(Unit)
                release.await()
                return ctx.runId
            }
        }
        val executor = GenerationToolExecutor.forTest(listOf(provider))
        fun invoke(id: String) = async {
            val batch = RunEffectIdentity(id, 1L, "run-$id", 2, "batch-$id")
            val tools = ToolAdmission(conversationId = id)
            val names = executor.definitions(tools).map { it.function.name }.toSet()
            executor.execute(AuthorizedToolCall(batch, "call-$id", "sample_read", "{}", tools, names)) {}
        }
        val first = invoke("first")
        val second = invoke("second")
        arrived.await()
        first.cancelAndJoin()
        release.complete(Unit)
        val result = second.await()
        assertTrue(first.isCancelled)
        assertEquals(setOf("first", "second"), identities.map { it.conversationId }.toSet())
        assertEquals("call-second", result.callId)
        assertEquals("run-second", result.batchIdentity.runId)
        assertEquals("run-second", result.result.text)
    }

    @Test
    fun searchAndImageScopesExposeOnlyTheirOwnCredentials() {
        val snapshot = ToolAdmission(
            web = WebSearchAccess(webSearchProvider = "tavily", apiKey = "selected"),
            image = ImageGenerationSettings(imageGenApiKey = "image"),
            history = HistorySearchAccess(semantic = SemanticSearchInput(
                EmbeddingModelConfig(name = "model", type = EmbeddingModelType.REMOTE, remoteApiKey = "embedding"),
                0.5f,
            )),
            shell = ShellGrant(currentShellDevices = { error("Unrelated tools may not inspect devices") }),
        )
        assertEquals("selected", ToolProjection.web.select(snapshot, null, null).apiKey)
        assertEquals("image", ToolProjection.image.select(snapshot, null, null).provider.imageGenApiKey)
        assertEquals("embedding", ToolProjection.history.select(snapshot, null, null).semantic.activeEmbeddingConfig?.remoteApiKey)
        assertFalse(snapshot.toString().contains("selected"))
        assertFalse(snapshot.toString().contains("embedding"))
    }
}
