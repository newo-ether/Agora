package com.newoether.agora.tool

import com.newoether.agora.data.HindsightHttpResponse
import com.newoether.agora.data.HindsightMemoryBackend
import com.newoether.agora.data.HindsightHttpTransport
import com.newoether.agora.data.HindsightMemorySettings
import com.newoether.agora.data.HindsightScope
import com.newoether.agora.viewmodel.GenerationContext
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HindsightToolProviderTest {

    private class RecordingTransport(
        var code: Int = 200,
        var body: String = "{}",
    ) : HindsightHttpTransport {
        val bodies = mutableListOf<String>()
        val urls = mutableListOf<String>()

        override suspend fun post(
            url: String,
            body: String,
            headers: Map<String, String>,
            replaySafe: Boolean,
            callTimeoutMillis: Long,
        ): HindsightHttpResponse {
            urls += url
            bodies += body
            return HindsightHttpResponse(code = code, body = this.body)
        }

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMillis: Long,
        ): HindsightHttpResponse {
            urls += url
            return HindsightHttpResponse(code = code, body = this.body)
        }
    }

    private val enabled = GenerationContext(
        hindsightMemoryEnabled = true,
        hindsightMemoryBaseUrl = "http://localhost:8888",
        hindsightMemoryBankId = "my-bank",
        hindsightMemoryProjectName = "agora",
        hindsightMemoryScoping = HindsightScope.PER_PROJECT_TAGGED,
        hindsightMemoryRecallBudget = HindsightScope.DEFAULT_RECALL_BUDGET,
        hindsightMemoryRecallMaxTokens = 1024,
    )

    @Test
    fun definitionsRequireEnabledAndCompleteConfig() {
        val transport = RecordingTransport(
            body = """{"results":[{"text":"fact","type":"world"}]}""",
        )
        val provider = HindsightToolProvider(HindsightMemoryBackend(transport))
        assertEquals(
            listOf("hindsight_recall", "hindsight_retain", "hindsight_reflect"),
            provider.definitions(enabled).map { it.function.name },
        )
        for (ctx in listOf(
            enabled.copy(hindsightMemoryEnabled = false),
            enabled.copy(hindsightMemoryBaseUrl = ""),
            enabled.copy(hindsightMemoryBankId = " "),
        )) {
            assertTrue(provider.definitions(ctx).isEmpty())
        }
    }

    @Test
    fun recallSchemaRequiresQuery() {
        val transport = RecordingTransport()
        val provider = HindsightToolProvider(HindsightMemoryBackend(transport))
        val recall = provider.definitions(enabled).single { it.function.name == "hindsight_recall" }
        assertEquals(listOf("query"), recall.function.parameters.required)
        assertTrue(recall.function.parameters.properties.keys.containsAll(setOf("query", "max_tokens")))
    }

    @Test
    fun executeRoutesToBackendAndMapsOutcome() = runTest {
        val transport = RecordingTransport(
            body = """{"results":[{"text":"fact","type":"world"}]}""",
        )
        val provider = HindsightToolProvider(HindsightMemoryBackend(transport))
        assertEquals("- [world] fact", provider.execute("hindsight_recall", """{"query":"prefs"}""", enabled))
        assertTrue(provider.handles("hindsight_reflect") && provider.handles("hindsight_retain"))
        assertFalse(provider.handles("memory_list"))
        assertEquals("Hindsight retain", provider.presentationMetadata("hindsight_retain")?.displayName)
    }

    @Test
    fun retainMapsContentContextAndTags() = runTest {
        val transport = RecordingTransport()
        val provider = HindsightToolProvider(HindsightMemoryBackend(transport))
        val result = provider.executeOneShotResult(
            "hindsight_retain",
            """{"content":"User prefers dark mode.","context":"preferences","tags":["app:agora"]}""",
            enabled,
        )
        assertFalse(result.isError)
        val body = transport.bodies.single()
        assertTrue(body.contains("\"content\":\"User prefers dark mode.\""))
        assertTrue(body.contains("\"context\":\"preferences\""))
        // The shared bank carries the project tag next to the model's own tags.
        assertTrue(body.contains("\"tags\":[\"project:agora\",\"app:agora\"]"))
    }

    @Test
    fun perProjectScopingUsesDerivedBank() = runTest {
        val transport = RecordingTransport()
        val provider = HindsightToolProvider(HindsightMemoryBackend(transport))
        val ctx = enabled.copy(
            hindsightMemoryBankId = "",
            hindsightMemoryScoping = HindsightScope.PER_PROJECT,
            hindsightMemoryProjectName = "General",
        )
        provider.executeOneShotResult("hindsight_retain", """{"content":"fact"}""", ctx)
        val body = transport.bodies.single()
        assertTrue(body.contains("\"content\":\"fact\""))
        assertFalse(body.contains("project:"))
        assertEquals(
            "http://localhost:8888/v1/default/banks/agora-general/memories",
            transport.urls.single(),
        )
    }

    @Test
    fun globalScopeRequiresTheSwitch() = runTest {
        val transport = RecordingTransport()
        val provider = HindsightToolProvider(HindsightMemoryBackend(transport))
        val denied = provider.executeOneShotResult(
            "hindsight_retain", """{"content":"fact","scope":"global"}""", enabled,
        )
        assertTrue(denied.isError)
        assertTrue(transport.bodies.isEmpty())

        val allowed = provider.executeOneShotResult(
            "hindsight_retain",
            """{"content":"fact","scope":"global"}""",
            enabled.copy(hindsightMemoryGlobalScopeEnabled = true),
        )
        assertFalse(allowed.isError)
        val body = transport.bodies.single()
        assertTrue(body.contains("\"tags\":[]") || !body.contains("project:"))
    }

    @Test
    fun mentalModelToolsFollowTheSwitch() = runTest {
        val transport = RecordingTransport(
            body = """{"items":[{"id":"m1","name":"Prefs","content":"Likes tea"}],"total":1}""",
        )
        val provider = HindsightToolProvider(HindsightMemoryBackend(transport))
        assertTrue(provider.definitions(enabled).none { it.function.name == "hindsight_mental_models" })

        val listResult = provider.executeOneShotResult(
            "hindsight_mental_models", "{}", enabled.copy(hindsightMemoryMentalModelsEnabled = true),
        )
        assertFalse(listResult.isError)
        assertTrue(listResult.text.contains("### Prefs") && listResult.text.contains("Likes tea"))

        transport.body = """{"operation_id":"op-9","status":"queued"}"""
        val refreshResult = provider.executeOneShotResult(
            "hindsight_mental_model_refresh",
            """{"id":"m1","full":true}""",
            enabled.copy(hindsightMemoryMentalModelsEnabled = true),
        )
        assertFalse(refreshResult.isError)
        assertTrue(refreshResult.text.contains("op-9"))
        val definitions = provider.definitions(enabled.copy(hindsightMemoryMentalModelsEnabled = true))
        assertEquals(
            setOf("hindsight_recall", "hindsight_retain", "hindsight_reflect", "hindsight_mental_models", "hindsight_mental_model_refresh"),
            definitions.map { it.function.name }.toSet(),
        )
    }

    @Test
    fun blankQueryIsRejected() = runTest {
        val provider = HindsightToolProvider(HindsightMemoryBackend(RecordingTransport()))
        val result = provider.executeOneShotResult("hindsight_recall", """{"query":"   "}""", enabled)
        assertTrue(result.isError)
    }

    @Test
    fun invalidReflectBudgetIsRejected() = runTest {
        val provider = HindsightToolProvider(HindsightMemoryBackend(RecordingTransport()))
        val result = provider.executeOneShotResult(
            "hindsight_reflect", """{"query":"q","budget":"deep"}""", enabled,
        )
        assertTrue(result.isError)
        assertTrue(result.text.contains("low"))
    }

    @Test
    fun disabledContextIsRejectedEvenWhenCalledDirectly() = runTest {
        val provider = HindsightToolProvider(HindsightMemoryBackend(RecordingTransport()))
        val result = provider.executeOneShotResult(
            "hindsight_recall", """{"query":"q"}""", enabled.copy(hindsightMemoryEnabled = false),
        )
        assertTrue(result.isError)
    }

    @Test
    fun unavailableBackendBecomesToolError() = runTest {
        val provider = HindsightToolProvider(HindsightMemoryBackend(RecordingTransport(code = 503, body = "down")))
        val result = provider.executeOneShotResult("hindsight_recall", """{"query":"q"}""", enabled)
        assertTrue(result.isError)
        assertTrue(result.text.contains("HTTP 503"))
    }

    @Test
    fun malformedArgumentsAreRejected() = runTest {
        val provider = HindsightToolProvider(HindsightMemoryBackend(RecordingTransport()))
        val result = provider.executeOneShotResult("hindsight_retain", "not json", enabled)
        assertTrue(result.isError)
    }
}
