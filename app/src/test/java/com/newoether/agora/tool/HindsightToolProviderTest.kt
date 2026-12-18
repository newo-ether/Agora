package com.newoether.agora.tool

import com.newoether.agora.data.HindsightHttpResponse
import com.newoether.agora.data.HindsightMemoryBackend
import com.newoether.agora.data.HindsightHttpTransport
import com.newoether.agora.viewmodel.GenerationContext
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HindsightToolProviderTest {

    private class RecordingTransport(
        private val code: Int = 200,
        private val body: String = "{}",
    ) : HindsightHttpTransport {
        val bodies = mutableListOf<String>()

        override suspend fun post(
            url: String,
            body: String,
            headers: Map<String, String>,
            replaySafe: Boolean,
            callTimeoutMillis: Long,
        ): HindsightHttpResponse {
            bodies += body
            return HindsightHttpResponse(code = code, body = this.body)
        }
    }

    private val enabled = GenerationContext(
        hindsightMemoryEnabled = true,
        hindsightMemoryBaseUrl = "http://localhost:8888",
        hindsightMemoryBankId = "my-bank",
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
        assertTrue(body.contains("\"tags\":[\"app:agora\"]"))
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
