package com.newoether.agora.speech

import android.content.Context
import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.TextToSpeechConfig
import com.newoether.agora.data.TtsProtocols
import com.newoether.agora.util.DebugLog
import com.sun.net.httpserver.HttpServer
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTurnOwnershipTest {
    @Test fun stopInterruptsThePrimarySpeechRequestWhileAwaitingHeaders() = blockedSpeech(false)

    @Test fun stopInterruptsAnEncodedAudioDownloadWhileReadingTheResponse() = blockedSpeech(true)

    /** The peer is released only after the caller has either unwound or missed its deadline. */
    private fun blockedSpeech(fallback: Boolean) = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val url = "http://127.0.0.1:${server.address.port}"
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        server.createContext("/") { exchange ->
            exchange.use {
                it.requestBody.readBytes()
                if (fallback && it.requestURI.path != "/audio") {
                    val event = """data: {"output":{"audio":{"url":"$url/audio"}}}""" + "\n\n"
                    val bytes = event.toByteArray()
                    it.sendResponseHeaders(200, bytes.size.toLong())
                    it.responseBody.write(bytes)
                } else {
                    if (fallback) {
                        it.sendResponseHeaders(200, 1024)
                        it.responseBody.write(1)
                        it.responseBody.flush()
                    }
                    entered.complete(Unit)
                    release.await(8, TimeUnit.SECONDS)
                }
            }
        }
        server.start()
        val aborted = AtomicBoolean()
        val config = TextToSpeechConfig(
            name = "fixture", type = SpeechEngineType.CLOUD, baseUrl = url, model = "synthetic",
            protocol = if (fallback) TtsProtocols.DASHSCOPE else TtsProtocols.OPENAI,
        )
        val speech = launch(Dispatchers.Default) {
            CloudTtsClient.speak(config, listOf("test"), mockk<TtsAudioSink>(), aborted) {
                error("No audio should be delivered")
            }
        }
        try {
            withTimeout(5_000) { entered.await() }
            aborted.set(true)
            speech.cancel()
            assertTrue("stop waited for the peer", withTimeoutOrNull(2_000) { speech.join(); true } == true)
        } finally {
            aborted.set(true)
            speech.cancel()
            release.countDown()
            server.stop(0)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun retiringTurnCannotSilenceOrWriteIntoNewPlayback() = runTest {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        val engine = mockk<LocalTtsEngine>()
        val releaseOld = CompletableDeferred<Unit>()
        val releaseNew = CompletableDeferred<Unit>()
        val players = mutableListOf<TtsAudioSink>()
        val speaking = mutableListOf<Boolean>()
        coEvery { engine.speak(any(), any(), any(), any(), any()) } coAnswers {
            players += arg<TtsAudioSink>(2)
            val callback = arg<() -> Unit>(4)
            val release = if (players.size == 1) releaseOld else releaseNew
            callback()
            withContext(NonCancellable) { release.await() }
            callback()
        }
        val pipeline = StreamingTtsPipeline(
            context, engine, mockk(relaxed = true), this, mockk(), {}, { speaking += it }, { error(it) },
        )
        val config = TextToSpeechConfig(name = "fixture", type = SpeechEngineType.LOCAL)
        mockkObject(DebugLog)
        try {
            every { DebugLog.voiceStage(any()) } returns Unit
            repeat(2) {
                pipeline.startTurn(config)
                pipeline.enqueueChunk("utterance")
                runCurrent()
                assertTrue(pipeline.isSpeaking)
            }
            releaseOld.complete(Unit)
            runCurrent()
            assertTrue("retired finally cleared the active turn", pipeline.isSpeaking)
            assertEquals(listOf(true, false, true), speaking)
            assertNotSame(players.first(), players.last())
            pipeline.stopNow()
            assertFalse(pipeline.isSpeaking)
        } finally {
            pipeline.stopNow()
            releaseOld.complete(Unit)
            releaseNew.complete(Unit)
            runCurrent()
            unmockkObject(DebugLog)
        }
    }

    @Test fun cancelledViewModelStillReleasesOnlyAfterSynthesisReturns() = runBlocking {
        val cancelled = Job().apply { cancel() }
        val owner = CoroutineScope(cancelled + Dispatchers.Default)
        val synthesis = Mutex(locked = true)
        val released = CompletableDeferred<Unit>()
        val cleanup = owner.releaseAfterSynthesis(synthesis) { released.complete(Unit) }
        try {
            assertFalse(released.isCompleted)
            assertFalse(cleanup.isCompleted)
        } finally {
            synthesis.unlock()
        }
        withTimeout(5_000) { cleanup.join() }
        assertTrue(released.isCompleted)
    }
}
