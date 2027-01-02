package com.newoether.agora.speech

import com.newoether.agora.R
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SmartTurnModelStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val target get() = temp.root.resolve(SmartTurnModelStore.NAME)
    private val requests = AtomicInteger()

    private fun store(reply: () -> String): SmartTurnModelStore {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals(SmartTurnModelStore.URL, request.url.toString())
            assertEquals("GET", request.method)
            assertNull(request.header("Authorization"))
            assertNull(request.body)
            requests.incrementAndGet()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(reply().toResponseBody()).build()
        }.build()
        return SmartTurnModelStore(
            3, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
        ) { client }
    }

    @Test fun concurrentColdStartPublishesOnlyVerifiedBytesAndReusesAcrossRestart() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cache = store {
            entered.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            "abc"
        }
        assertEquals(0, requests.get())
        val notices = AtomicInteger()
        val readers = List(8) { async(Dispatchers.Default) { cache.obtain(temp.root) { notices.incrementAndGet() } } }
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            assertFalse(target.exists())
            assertTrue(SmartTurnDetector().predictEndOfTurn(floatArrayOf()).fallback)
        } finally {
            release.countDown()
        }
        readers.awaitAll().forEach { assertEquals("abc", it.readText()) }
        assertEquals(1, notices.get())
        assertEquals("abc", store { error("offline") }.obtain(temp.root) { fail() }.readText())
        assertEquals(1, requests.get())
    }

    @Test fun rejectsDamagedCacheWrongDigestAndWrongLengthsThenRetries() = runBlocking {
        target.writeText("abc".reversed())
        temp.root.resolve(target.name + ".part").writeText("stale")
        val replies = ArrayDeque(listOf("abd", "ab", "abcd", "abc"))
        val cache = store { replies.removeFirst() }
        repeat(3) {
            try {
                cache.obtain(temp.root) {}
                fail()
            } catch (_: IOException) {
                assertTrue(temp.root.listFiles()!!.isEmpty())
            }
        }
        assertEquals("abc", cache.obtain(temp.root) {}.readText())
        assertEquals(4, requests.get())
    }

    @Test fun hangupCancelsPendingInstallAndAllowsNextCall() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val cache = store {
            entered.complete(Unit)
            check(release.await(10, TimeUnit.SECONDS))
            "abc"
        }
        val request = launch { cache.obtain(temp.root) {} }
        try {
            withTimeout(10_000) { entered.await() }
            request.cancel()
        } finally {
            release.countDown()
        }
        request.join()
        assertTrue(temp.root.listFiles()!!.isEmpty())
        assertEquals("abc", cache.obtain(temp.root) {}.readText())
        assertEquals(2, requests.get())
    }

    @Test fun offlineNoticesLeaveSileroSilenceDeadlineIntact() = runBlocking {
        val notices = mutableListOf<Int>()
        val detector = SmartTurnDetector()
        detector.prepare({ temp.root }, store { throw IOException("offline") }) { notices += it }
        assertEquals(listOf(R.string.voice_chat_smart_turn_download, R.string.voice_chat_smart_turn_fallback), notices)
        val vad = StreamingVadStateMachine(smartTurnSilenceMs = 96, fallbackSilenceMs = 512)
        repeat(6) { vad.onFrame(ShortArray(512) { 1200 }, isSpeechFrame = true) }
        var evaluated = false
        repeat(16) { index ->
            val events = vad.onFrame(ShortArray(512), isSpeechFrame = false)
            events.filterIsInstance<VadStepEvent.EvaluateSmartTurn>().forEach {
                evaluated = true
                vad.onSmartTurnResult(it.generation, detector.predictEndOfTurn(it.samples))
            }
            assertEquals(index == 15, events.any { it is VadStepEvent.UtteranceReady })
        }
        assertTrue(evaluated)
        assertFalse(target.exists())
    }
}
