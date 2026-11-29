package com.newoether.agora.ui.chat.message

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.R
import com.newoether.agora.model.MarkdownImage
import com.newoether.agora.model.ToolImageAttachment
import com.newoether.agora.ui.common.LocalSnackbarMessage
import com.newoether.agora.ui.motion.AgoraMotionPolicy
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w400dp-h900dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarkdownMediaDownloadTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temporary = TemporaryFolder()

    private val resources get() = ApplicationProvider.getApplicationContext<Application>().resources

    @Test
    fun imageDownloadRequirementMatchesRemoteSourcesOnly() {
        assertTrue(markdownImageRequiresDownload("https://example.test/photo.png"))
        assertTrue(markdownImageRequiresDownload("http://example.test/photo.jpg"))
        assertTrue(markdownImageRequiresDownload("shell://Quantum/F:/renders/frame.png"))
        assertFalse(markdownImageRequiresDownload("shell://Local%20Sandbox/tmp/frame.png"))
        assertFalse(markdownImageRequiresDownload("shell://Local%20Sandbox/home/agora/frame.png"))
        assertFalse(markdownImageRequiresDownload("/storage/emulated/0/Download/frame.png"))
        assertFalse(markdownImageRequiresDownload("shell://Quantum/F:/renders/clip.mp4"))
    }

    @Test
    fun remoteImageAutoDownloadsOnPreloadAndRestoresFromReceipt() = runBlocking {
        val bytes = png(Color.CYAN)
        val payload = AtomicReference(bytes)
        val requests = AtomicInteger()
        val server = httpServer(payload, requests)
        val url = "http://127.0.0.1:${server.address.port}/image.png"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val context = isolatedContext()
        try {
            val loader = ShellMarkdownMedia(
                context = context,
                devices = { emptyList() },
                sandboxEnabled = { false },
                sandbox = { null },
                scope = scope,
            )
            // Preloading a remote image starts downloading immediately and commits a receipt.
            loader.preload(url, "m:answer:0")
            val ready = awaitImageTerminal(loader, url, "m:answer:0") as MarkdownImageDownload.Ready
            assertEquals(1, requests.get())
            assertTrue(File(ready.image.attachment!!.path).isFile)

            // Reopening restores the committed snapshot without touching the network again.
            server.stop(0)
            val reopened = ShellMarkdownMedia(
                context = context,
                devices = { emptyList() },
                sandboxEnabled = { false },
                sandbox = { null },
                scope = scope,
            )
            val restored = reopened.peekImageDownload(url, "m:answer:0") as MarkdownImageDownload.Ready
            assertEquals(ready.image.attachment!!.path, restored.image.attachment!!.path)
            assertEquals(1, requests.get())
        } finally {
            server.stop(0)
            scope.cancel()
        }
    }

    @Test
    fun markdownLinkOpenerStaysQuietDuringDownloadAndNotifiesOnlyOnError() = runBlocking {
        val messages = mutableListOf<Int>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val tempFile = temporary.newFile("note.txt").apply { writeText("hello") }
        try {
            val successOpener = MarkdownLinkOpener(
                context = RuntimeEnvironment.getApplication(),
                scope = scope,
                fetchDeviceFile = { _, onTransfer ->
                    onTransfer()
                    ShellMarkdownMedia.DeviceFileCopy(tempFile, fromCache = false)
                },
                openRemote = {},
                showMedia = {},
                notify = { messages += it },
            )
            successOpener.activate("shell://Quantum/F:/note.txt")
            assertFalse(R.string.markdown_link_file_downloading in messages)
            assertFalse(R.string.markdown_link_file_downloaded in messages)

            messages.clear()
            val errorOpener = MarkdownLinkOpener(
                context = RuntimeEnvironment.getApplication(),
                scope = scope,
                fetchDeviceFile = { _, _ -> throw IOException("network down") },
                openRemote = {},
                showMedia = {},
                notify = { messages += it },
            )
            errorOpener.activate("shell://Quantum/F:/note.txt")
            assertEquals(listOf(R.string.markdown_link_file_unavailable), messages)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun imageThumbnailShowsProgressRingAndRetrySnackbarOnlyOnExplicitRetryFailure() {
        val downloadState = mutableStateOf<MarkdownImageDownload>(MarkdownImageDownload.Downloading(50L, 100L))
        val snackbars = mutableListOf<String>()
        var downloadClicks = 0
        val downloadLabel = resources.getString(R.string.speech_model_download)
        val file = temporary.newFile("ready.png").apply { writeBytes(png(Color.MAGENTA)) }

        compose.setContent {
            CompositionLocalProvider(
                LocalAgoraMotionPolicy provides AgoraMotionPolicy(reduceMotion = true),
                LocalSnackbarMessage provides { snackbars += it },
            ) {
                MaterialTheme {
                    MarkdownImageThumbnail(
                        link = "shell://Quantum/F:/ready.png",
                        image = MarkdownImage(),
                        download = downloadState.value,
                        onDownloadClick = {
                            downloadClicks++
                            downloadState.value = MarkdownImageDownload.Downloading(50L, 100L)
                        },
                        onClick = {},
                    )
                }
            }
        }

        // Auto-downloading remote image shows progress without a snackbar.
        compose.onNodeWithText("50%").assertIsDisplayed()
        assertTrue(snackbars.isEmpty())

        // Background auto-download failure reveals the retry download icon without spamming a snackbar.
        compose.runOnIdle { downloadState.value = MarkdownImageDownload.Failed("Initial failure") }
        compose.waitForIdle()
        assertTrue(snackbars.isEmpty())
        compose.onNodeWithContentDescription(downloadLabel).assertIsDisplayed()

        // Explicit retry failure emits one error snackbar and restores the download icon.
        compose.onNodeWithContentDescription(downloadLabel).performClick()
        compose.waitForIdle()
        assertEquals(1, downloadClicks)
        compose.onNodeWithText("50%").assertIsDisplayed()
        compose.runOnIdle { downloadState.value = MarkdownImageDownload.Failed("Connection lost") }
        compose.waitForIdle()
        assertEquals(listOf("Connection lost"), snackbars)
        compose.onNodeWithContentDescription(downloadLabel).assertIsDisplayed()

        // Successful retry transitions without emitting another snackbar.
        compose.onNodeWithContentDescription(downloadLabel).performClick()
        compose.runOnIdle {
            downloadState.value = MarkdownImageDownload.Ready(
                MarkdownImage(ToolImageAttachment(file.absolutePath, "image/png", file.length())),
            )
        }
        compose.waitForIdle()
        assertEquals(listOf("Connection lost"), snackbars)
    }

    @Test
    fun remoteShellVideoShowsDownloadIconThenProgressThenPlayIconWithoutNonErrorSnackbar() {
        val snackbars = mutableListOf<String>()
        val downloadLabel = resources.getString(R.string.speech_model_download)
        val playLabel = resources.getString(R.string.play)
        val context = isolatedContext()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val media = ShellMarkdownMedia(
            context = context,
            devices = { emptyList() },
            sandboxEnabled = { false },
            sandbox = { null },
            scope = scope,
        )
        try {
            compose.setContent {
                CompositionLocalProvider(
                    LocalAgoraMotionPolicy provides AgoraMotionPolicy(reduceMotion = true),
                    LocalSnackbarMessage provides { snackbars += it },
                    LocalShellMarkdownMedia provides media,
                ) {
                    MaterialTheme {
                        MarkdownVideoCard(
                            link = "shell://Quantum/F:/demo.mp4",
                            modifier = Modifier.size(width = 240.dp, height = 135.dp),
                        )
                    }
                }
            }

            // Remote shell video starts with a download icon, not a play icon.
            compose.onNodeWithContentDescription(downloadLabel).assertIsDisplayed()
            compose.onNodeWithContentDescription(playLabel).assertDoesNotExist()
            assertTrue(snackbars.isEmpty())

            // Tapping an unconfigured shell device triggers failure and surfaces an error snackbar.
            compose.onNodeWithContentDescription(downloadLabel).performClick()
            compose.waitUntil(5_000) {
                ShadowLooper.idleMainLooper()
                snackbars.isNotEmpty()
            }
            assertEquals(1, snackbars.size)
            assertTrue(snackbars.single().contains("Unknown shell device"))
            compose.onNodeWithContentDescription(downloadLabel).assertIsDisplayed()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun httpVideoDownloadsOnTapWithManagedMediaAndRestoresFromReceipt() = runBlocking {
        val payload = ByteArray(16 * 1024) { (it % 251).toByte() }
        val requests = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/clip.mp4") { exchange ->
                requests.incrementAndGet()
                exchange.responseHeaders.add("Content-Type", "video/mp4")
                exchange.sendResponseHeaders(200, payload.size.toLong())
                exchange.responseBody.use { it.write(payload) }
            }
            start()
        }
        val url = "http://127.0.0.1:${server.address.port}/clip.mp4"
        val snackbars = mutableListOf<String>()
        val downloadLabel = resources.getString(R.string.speech_model_download)
        val playLabel = resources.getString(R.string.play)
        val context = isolatedContext()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val media = ShellMarkdownMedia(
            context = context,
            devices = { emptyList() },
            sandboxEnabled = { false },
            sandbox = { null },
            scope = scope,
        )
        try {
            compose.setContent {
                CompositionLocalProvider(
                    LocalAgoraMotionPolicy provides AgoraMotionPolicy(reduceMotion = true),
                    LocalSnackbarMessage provides { snackbars += it },
                    LocalShellMarkdownMedia provides media,
                ) {
                    MaterialTheme {
                        MarkdownVideoCard(
                            link = url,
                            modifier = Modifier.size(width = 240.dp, height = 135.dp),
                        )
                    }
                }
            }

            // Managed HTTP video starts with the download badge.
            compose.onNodeWithContentDescription(downloadLabel).assertIsDisplayed()
            compose.onNodeWithContentDescription(downloadLabel).performClick()
            compose.waitUntil(5_000) {
                ShadowLooper.idleMainLooper()
                media.videos.peek(url) is MarkdownVideoDownload.Ready
            }
            val ready = media.videos.peek(url) as MarkdownVideoDownload.Ready
            assertArrayEquals(payload, ready.file.readBytes())
            assertTrue(snackbars.isEmpty())
            compose.onNodeWithContentDescription(playLabel).assertIsDisplayed()

            // Reopening restores the cached copy from its receipt without another HTTP request.
            server.stop(0)
            val reopened = ShellMarkdownMedia(
                context = context,
                devices = { emptyList() },
                sandboxEnabled = { false },
                sandbox = { null },
                scope = scope,
            )
            val restored = reopened.videos.peek(url) as MarkdownVideoDownload.Ready
            assertEquals(ready.file.canonicalFile, restored.file.canonicalFile)
        } finally {
            server.stop(0)
            scope.cancel()
        }
    }

    @Test
    fun chunkedMediaDataSourceReadsAcrossBoundariesCachesAndCapsFetchBudget() {
        assertEquals(
            HttpContentRange(start = 0L, endInclusive = 262_143L, total = 1_055_736L),
            parseHttpContentRange("bytes 0-262143/1055736"),
        )
        assertNull(parseHttpContentRange("bytes 0-262143/*"))
        assertNull(parseHttpContentRange("invalid"))

        val backing = ByteArray(100) { it.toByte() }
        val fetches = AtomicInteger()
        val dataSource = ChunkedMediaDataSource(
            totalSize = backing.size.toLong(),
            chunkSize = 32,
            maxFetchBytes = 64L,
            initialChunk0 = backing.copyOfRange(0, 32),
        ) { chunkOffset, expectedLength ->
            fetches.incrementAndGet()
            backing.copyOfRange(chunkOffset.toInt(), chunkOffset.toInt() + expectedLength)
        }
        try {
            // Crossing from chunk 0 (seeded) into chunk 1 triggers one fetch.
            val slice = ByteArray(20)
            assertEquals(20, dataSource.readAt(24L, slice, 0, 20))
            assertArrayEquals(backing.copyOfRange(24, 44), slice)
            assertEquals(1, fetches.get())

            // Re-reading chunk 1 hits the cache without fetching again.
            val cached = ByteArray(8)
            assertEquals(8, dataSource.readAt(32L, cached, 0, 8))
            assertArrayEquals(backing.copyOfRange(32, 40), cached)
            assertEquals(1, fetches.get())

            // Exceeding maxFetchBytes (64 bytes already loaded: chunk 0 + chunk 1) stops further network reads.
            val blocked = ByteArray(8)
            assertEquals(-1, dataSource.readAt(64L, blocked, 0, 8))
            assertEquals(1, fetches.get())
        } finally {
            dataSource.close()
        }
    }

    @Test
    fun httpStreamVideoWithoutMediaOwnerKeepsPlayIconFallback() {
        val playLabel = resources.getString(R.string.play)
        val downloadLabel = resources.getString(R.string.speech_model_download)
        compose.setContent {
            CompositionLocalProvider(
                LocalAgoraMotionPolicy provides AgoraMotionPolicy(reduceMotion = true),
            ) {
                MaterialTheme {
                    MarkdownVideoCard(
                        link = "https://example.test/stream.mp4",
                        modifier = Modifier.size(width = 240.dp, height = 135.dp),
                    )
                }
            }
        }
        compose.onNodeWithContentDescription(playLabel).assertIsDisplayed()
        compose.onNodeWithContentDescription(downloadLabel).assertDoesNotExist()
    }

    private suspend fun awaitImageTerminal(
        loader: ShellMarkdownMedia,
        link: String,
        occurrence: String,
    ): MarkdownImageDownload {
        repeat(100) {
            ShadowLooper.idleMainLooper()
            when (val state = loader.peekImageDownload(link, occurrence)) {
                is MarkdownImageDownload.Ready, is MarkdownImageDownload.Failed -> return state
                else -> delay(20)
            }
        }
        error("Timed out waiting for image download state: ${loader.peekImageDownload(link, occurrence)}")
    }

    private fun isolatedContext(): Context {
        val files = temporary.newFolder("files_${System.nanoTime()}")
        val cache = temporary.newFolder("cache_${System.nanoTime()}")
        return object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = files
            override fun getCacheDir(): File = cache
        }
    }

    private fun httpServer(payload: AtomicReference<ByteArray>, requests: AtomicInteger): HttpServer =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/image.png") { exchange ->
                requests.incrementAndGet()
                val bytes = payload.get()
                exchange.responseHeaders.add("Content-Type", "image/png")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            start()
        }

    private fun png(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(16, 12, Bitmap.Config.ARGB_8888)
        return try {
            bitmap.eraseColor(color)
            ByteArrayOutputStream().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                output.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }
}
