package com.newoether.agora.ui.chat.message

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.staticCompositionLocalOf
import com.newoether.agora.api.HttpClient
import com.newoether.agora.data.ShellDeviceConfig
import com.newoether.agora.model.MarkdownImage
import com.newoether.agora.model.ToolImageAttachment
import com.newoether.agora.remote.RemoteImageCache
import com.newoether.agora.sandbox.SandboxManager
import com.newoether.agora.tool.ConchBackend
import com.newoether.agora.tool.FileTransferEndpoint
import com.newoether.agora.tool.TRANSFER_CHUNK_BYTES
import com.newoether.agora.tool.ToolImageStore
import com.newoether.agora.tool.transferLong
import com.newoether.agora.tool.transferString
import com.newoether.agora.util.ShellClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Download state of one embedded Markdown image that requires a network fetch. */
internal sealed interface MarkdownImageDownload {
    data object Idle : MarkdownImageDownload
    data class Downloading(val loaded: Long, val total: Long) : MarkdownImageDownload
    data class Ready(val image: MarkdownImage) : MarkdownImageDownload
    data class Failed(val message: String) : MarkdownImageDownload
}

/**
 * Display-only loader for shell and HTTP(S) Markdown images in Agora-owned conversations.
 *
 * Bytes are inspected without model preparation and land in immutable first-read snapshots in
 * app-private files. The receipt retains an occurrence identity and content hash across process
 * restarts; neither bytes nor receipt enter Provider context. Loading starts with the admitted parse.
 */
internal class ShellMarkdownMedia(
    private val context: Context,
    private val devices: () -> List<ShellDeviceConfig>,
    private val sandboxEnabled: () -> Boolean,
    private val sandbox: () -> SandboxManager?,
    /** Lives as long as the ViewModel; work started here survives the message that asked for it. */
    val scope: CoroutineScope,
) {
    // Created on the first rendered image, never during ViewModel construction.
    internal val peerAnswers by lazy {
        (context.applicationContext as? com.newoether.agora.AgoraApplication)?.requireContainer()?.peerSync?.answers
    }
    private val directory by lazy { File(context.applicationContext.filesDir, "markdown-media") }
    private val store by lazy { ToolImageStore(context, directory, prepareForModel = false) }
    private val cache by lazy { MarkdownImageSnapshotStore(directory) }
    private val previewDirectory by lazy { File(context.applicationContext.cacheDir, "markdown-media") }
    private val previewStore by lazy { ToolImageStore(context, previewDirectory, prepareForModel = false) }
    private val previewCache by lazy { RemoteImageCache(previewDirectory) }
    private val states = mutableStateMapOf<String, MarkdownImage>()
    private val imageDownloads = mutableStateMapOf<String, MarkdownImageDownload>()
    private val resolvedImageDownloads = HashMap<String, MarkdownImageDownload>()
    private val inFlight = HashMap<String, Deferred<Unit>>()
    private val htmlPreviewCache = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 16
    }
    private val lock = Any()

    /** Remote `shell://` and Local Sandbox rootfs videos/audio are copied on demand into the media cache before playback. */
    val videos = ShellMarkdownVideo(
        context = context,
        devices = devices,
        scope = scope,
        cacheDirectoryName = "markdown-video",
        sandboxEnabled = sandboxEnabled,
        sandbox = sandbox,
    )
    val audio = ShellMarkdownVideo(
        context = context,
        devices = devices,
        scope = scope,
        cacheDirectoryName = "markdown-audio",
        sandboxEnabled = sandboxEnabled,
        sandbox = sandbox,
    )
    /** ViewModel-scoped audio player so playback continues when message cards scroll off screen. */
    val audioPlayer = MarkdownAudioPlayerController(
        context = context,
        audioLoader = audio,
        scope = scope,
    )

    fun release() {
        audioPlayer.release()
    }

    /** Current slot state. Destination alone determines geometry, never snapshot identity. */
    fun peek(link: String, occurrence: String? = null): MarkdownImage? {
        val target = markdownImageSnapshotKey(link) ?: return null
        val key = occurrence?.let { "$it\n$target" } ?: return MarkdownImage()
        states[key]?.let { return it }
        val ready = (peekImageDownload(link, occurrence) as? MarkdownImageDownload.Ready)?.image
        return ready ?: MarkdownImage()
    }

    /**
     * Download state for an embedded image that requires a network fetch (remote Conch `shell://`
     * or HTTP(S)). Returns null for local images that load automatically without a tap.
     */
    fun peekImageDownload(link: String, occurrence: String? = null): MarkdownImageDownload? {
        if (!markdownImageRequiresDownload(link)) return null
        val target = markdownImageSnapshotKey(link) ?: return null
        val key = occurrence?.let { "$it\n$target" } ?: return MarkdownImageDownload.Idle
        imageDownloads[key]?.let { return it }
        states[key]?.takeIf { it.attachment != null }?.let { return MarkdownImageDownload.Ready(it) }
        synchronized(lock) {
            resolvedImageDownloads[key]?.let { return it }
            val known = cache.peek(key)?.let { snapshot ->
                MarkdownImageDownload.Ready(MarkdownImage(snapshot.image, snapshotSha256 = snapshot.sha256))
            } ?: MarkdownImageDownload.Idle
            resolvedImageDownloads[key] = known
            return known
        }
    }

    /** Starts (or retries) downloading an on-demand remote image for [link] at [occurrence]. */
    fun startDownload(link: String, occurrence: String) {
        startLoad(link, occurrence)
    }

    /** Each message occurrence freezes its first successful read, independently of later writes. */
    suspend fun load(link: String, occurrence: String) {
        startLoad(link, occurrence)?.await()
    }

    /**
     * Admits every parsed image occurrence immediately, including remote HTTP(S) and Conch
     * `shell://` destinations.
     */
    fun preload(link: String, occurrence: String) {
        startLoad(link, occurrence)
    }

    private fun startLoad(link: String, occurrence: String): Deferred<Unit>? {
        val target = markdownImageSnapshotKey(link) ?: return null
        val key = "$occurrence\n$target"
        val existingReady = states[key]?.takeIf { it.attachment != null }
            ?: synchronized(lock) { (resolvedImageDownloads[key] as? MarkdownImageDownload.Ready)?.image }
        if (existingReady != null) {
            if (imageDownloads[key] !is MarkdownImageDownload.Ready) {
                imageDownloads[key] = MarkdownImageDownload.Ready(existingReady)
            }
            if (states[key]?.attachment == null) {
                states[key] = existingReady
            }
            return null
        }
        synchronized(lock) { inFlight[key] }?.let { running ->
            running.start()
            return running
        }
        imageDownloads[key] = MarkdownImageDownload.Downloading(0L, 0L)
        // Parsing or an explicit tap admits the read. A streaming reparse or an offscreen slot must not cancel it.
        val task = synchronized(lock) {
            inFlight[key] ?: scope.async(start = CoroutineStart.LAZY) {
                var lastReportedLoaded = -1L
                var lastReportedTotal = -1L
                var lastReportedNanos = 0L
                val onProgress: (Long, Long) -> Unit = { loaded, total ->
                    val now = System.nanoTime()
                    val reachedEnd = total > 0L && loaded >= total
                    val shouldPublish = loaded == 0L ||
                        reachedEnd ||
                        total != lastReportedTotal ||
                        loaded - lastReportedLoaded >= 32 * 1024L ||
                        now - lastReportedNanos >= 40_000_000L
                    if (shouldPublish) {
                        lastReportedLoaded = loaded
                        lastReportedTotal = total
                        lastReportedNanos = now
                        scope.launch(Dispatchers.Main.immediate) {
                            if (imageDownloads[key] is MarkdownImageDownload.Downloading) {
                                imageDownloads[key] = MarkdownImageDownload.Downloading(loaded, total)
                            }
                        }
                    }
                }
                val outcome = try {
                    val snapshot = answerImage(link, occurrence, key, onProgress)
                    MarkdownImageDownload.Ready(MarkdownImage(snapshot.image, snapshotSha256 = snapshot.sha256))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    MarkdownImageDownload.Failed(failure.message?.takeIf { it.isNotBlank() } ?: "Image download failed")
                }
                withContext(Dispatchers.Main.immediate) {
                    states[key] = when (outcome) {
                        is MarkdownImageDownload.Ready -> outcome.image
                        else -> MarkdownImage(failed = true)
                    }
                    imageDownloads[key] = outcome
                    synchronized(lock) { resolvedImageDownloads[key] = outcome }
                }
            }.also { job ->
                inFlight[key] = job
                job.invokeOnCompletion { synchronized(lock) { inFlight.remove(key, job) } }
            }
        }
        task.start()
        return task
    }

    private suspend fun answerImage(
        link: String, occurrence: String, key: String, progress: (Long, Long) -> Unit = { _, _ -> },
    ): MarkdownImageSnapshotStore.Snapshot = withContext(Dispatchers.IO) {
        val index = occurrence.substringAfterLast(":answer:", "").toIntOrNull()
        val message = occurrence.substringBeforeLast(":answer:")
        val peer = if (index != null) peerAnswers else null
        val snapshot = cache.load(key) {
            val local = peer?.pull(message, link, 1, index!!)
            val copy = local ?: try {
                return@load fetch(link, progress)
            } catch (failure: IOException) {
                peer?.pull(message, link, 1, index!!, fallback = true) ?: throw failure
            }
            com.newoether.agora.util.ImageArtifactProcessor(context).inspect(copy.path)
        }
        if (index != null) peer?.publish(message, link, 1, index, File(snapshot.image.path))
        snapshot
    }

    /** Explicit preview capabilities supply their validated message occurrence identity. */
    suspend fun previewImage(link: String, occurrence: String? = null): ToolImageAttachment? {
        val target = markdownImageSnapshotKey(link) ?: return null
        return try {
            if (occurrence == null) {
                // HTML previews keep a disposable cache and still refuse network destinations.
                val destination = resolveMarkdownDestination(link)
                if (destination == null || destination is MarkdownDestination.Web) return null
                previewCache.load(target) { fetchInto(link, previewStore) }
            } else answerImage(link, occurrence, "$occurrence\n$target").image
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun fetch(
        link: String,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): ToolImageAttachment = fetchInto(link, store, onProgress)

    /** One read path per destination kind, so a spelling opens the same bytes everywhere. */
    private suspend fun fetchInto(
        link: String,
        imageStore: ToolImageStore,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): ToolImageAttachment {
        return when (val destination = resolveMarkdownDestination(link)) {
            is MarkdownDestination.File -> fetchLocal(destination.target, imageStore)
            is MarkdownDestination.Device -> fetchShell(destination.link, imageStore, onProgress)
            is MarkdownDestination.Web -> fetchWeb(destination.url, imageStore, onProgress)
            null -> throw IOException("Unsupported image destination")
        }
    }

    private suspend fun fetchWeb(
        url: String,
        imageStore: ToolImageStore,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): ToolImageAttachment {
        val bytes = HttpClient.getBytesWithProgress(
            url = url,
            maxBytes = ToolImageStore.MAX_IMAGE_BYTES,
            onProgress = onProgress,
        ) ?: throw IOException("Image download failed")
        val mime = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            .also { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }
            .outMimeType?.takeIf { it.startsWith("image/") }
            ?: throw IOException("Unsupported image type")
        return imageStore.persistBytes(bytes, mime, "markdown")
    }

    /** A path on this phone, read in place: the sandbox home or shared storage. */
    private suspend fun fetchLocal(target: LocalFileTarget, imageStore: ToolImageStore = store): ToolImageAttachment {
        val file = when (val resolved = resolveLocalFileTarget(context, target)) {
            is LocalFileResolution.Ready -> resolved.file
            LocalFileResolution.NotFound -> throw IOException("Not a regular file")
            LocalFileResolution.NeedsSharedStorageAccess -> throw IOException("Shared storage access is required")
            LocalFileResolution.Unavailable -> throw IOException("File is unavailable")
        }
        if (file.length() !in 1..ToolImageStore.MAX_IMAGE_BYTES) throw IOException("Image size is out of bounds")
        val mime = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            .also { BitmapFactory.decodeFile(file.absolutePath, it) }
            .outMimeType?.takeIf { it.startsWith("image/") }
            ?: throw IOException("Unsupported image type")
        return file.inputStream().use { imageStore.persistStream(it, mime, "markdown") }
    }

    private suspend fun fetchShell(
        target: ShellMediaLink,
        imageStore: ToolImageStore = store,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): ToolImageAttachment {
        if (target.server.equals(LOCAL_SANDBOX_SERVER, ignoreCase = true)) {
            if (!sandboxEnabled()) throw IOException("Local Sandbox is disabled")
            val manager = sandbox() ?: throw IOException("Local Sandbox is unavailable")
            if (!manager.isAvailable()) throw IOException("Local Sandbox is not installed")
            val file = manager.resolveHostFile(target.path) ?: throw IOException("Local Sandbox is unavailable")
            if (!file.isFile) throw IOException("Not a regular file")
            if (file.length() !in 1..ToolImageStore.MAX_IMAGE_BYTES) throw IOException("Image size is out of bounds")
            val mime = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                .also { BitmapFactory.decodeFile(file.absolutePath, it) }
                .outMimeType?.takeIf { it.startsWith("image/") }
                ?: throw IOException("Unsupported image type")
            return file.inputStream().use { imageStore.persistStream(it, mime, "markdown") }
        }
        val device = devices().firstOrNull { it.enabled && it.name.equals(target.server, ignoreCase = true) }
            ?: throw IOException("Unknown shell device")
        if (device.type == "ssh") throw IOException("SSH devices do not serve images")
        val endpoint = FileTransferEndpoint(
            device.name,
            client = ShellClient(device.serverUrl.trimEnd('/'), device.apiKey, device.conchPublicKey),
        )
        val supportsTransfer = try {
            endpoint.checkSupport()
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IllegalStateException) {
            false
        }
        if (supportsTransfer) {
            val info = endpoint.info(target.path)
            val actual = info.transferString("path")
            val size = info.transferLong("size")
            val hash = info.transferString("sha256").lowercase()
            if (size !in 1..ToolImageStore.MAX_IMAGE_BYTES) throw IOException("Image size is out of bounds")
            require(MARKDOWN_FILE_SHA256.matches(hash)) { "Invalid image source metadata" }
            onProgress(0L, size)
            val stagingDir = previewDirectory.apply { mkdirs() }
            val staging = File.createTempFile(".markdown-image-", ".tmp", stagingDir)
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                var offset = 0L
                FileOutputStream(staging).use { output ->
                    while (offset < size) {
                        currentCoroutineContext().ensureActive()
                        val chunk = endpoint.read(actual, offset, size)
                        check(chunk.size == minOf(TRANSFER_CHUNK_BYTES.toLong(), size - offset).toInt()) {
                            "Source returned an invalid image chunk"
                        }
                        output.write(chunk)
                        digest.update(chunk)
                        offset += chunk.size
                        onProgress(offset, size)
                    }
                    output.fd.sync()
                }
                val computed = digest.digest().joinToString("") { "%02x".format(it) }
                check(computed.equals(hash, ignoreCase = true)) { "Image changed during transfer" }
                val mime = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    .also { BitmapFactory.decodeFile(staging.absolutePath, it) }
                    .outMimeType?.takeIf { it.startsWith("image/") }
                    ?: throw IOException("Unsupported image type")
                return staging.inputStream().use { imageStore.persistStream(it, mime, "markdown") }
            } finally {
                staging.delete()
            }
        }
        val result = ConchBackend(device).viewImage(target.path)
        result.error?.let { throw IOException(it) }
        return imageStore.persistBase64(result.data, result.mimeType, "markdown")
    }

    /**
     * A device file resolved for opening, plus whether this call had to move its bytes. A cache hit
     * reports false so the caller stays quiet instead of announcing a download already on disk.
     */
    internal data class DeviceFileCopy(val file: File, val fromCache: Boolean)

    internal sealed interface HtmlPreviewFileResult {
        data class Ready(val html: String) : HtmlPreviewFileResult
        data class Failed(val messageResId: Int, val detail: String? = null) : HtmlPreviewFileResult
    }

    /**
     * Reads one local, Local Sandbox, or Conch HTML file for inline `html-preview` rendering.
     * Bytes stay bounded by [MAX_HTML_PREVIEW_FILE_BYTES] and [HtmlPreviewDocument.MAX_SOURCE_CHARS].
     */
    suspend fun loadHtmlPreviewFile(
        link: String,
        forceRefresh: Boolean = false,
    ): HtmlPreviewFileResult {
        val raw = markdownHtmlLink(link)
            ?: return HtmlPreviewFileResult.Failed(com.newoether.agora.R.string.markdown_link_file_unavailable)
        val destination = resolveMarkdownDestination(raw)
            ?: return HtmlPreviewFileResult.Failed(com.newoether.agora.R.string.markdown_link_file_unavailable)
        val cacheKey = destination.identity()
        if (!forceRefresh) {
            synchronized(lock) { htmlPreviewCache[cacheKey] }?.let { cached ->
                return HtmlPreviewFileResult.Ready(cached)
            }
        }
        return withContext(Dispatchers.IO) {
            try {
                val file = when (destination) {
                    is MarkdownDestination.File -> when (val resolved = resolveLocalFileTarget(context, destination.target)) {
                        is LocalFileResolution.Ready -> resolved.file
                        LocalFileResolution.NotFound ->
                            return@withContext HtmlPreviewFileResult.Failed(com.newoether.agora.R.string.markdown_link_file_missing)
                        LocalFileResolution.NeedsSharedStorageAccess ->
                            return@withContext HtmlPreviewFileResult.Failed(com.newoether.agora.R.string.markdown_link_shared_storage_required)
                        LocalFileResolution.Unavailable ->
                            return@withContext HtmlPreviewFileResult.Failed(com.newoether.agora.R.string.markdown_link_file_unavailable)
                    }
                    is MarkdownDestination.Device -> {
                        if (destination.link.server.equals(LOCAL_SANDBOX_SERVER, ignoreCase = true)) {
                            if (!sandboxEnabled()) throw IOException("Local Sandbox is disabled")
                            val manager = sandbox() ?: throw IOException("Local Sandbox is unavailable")
                            if (!manager.isAvailable()) throw IOException("Local Sandbox is not installed")
                            val hostFile = manager.resolveHostFile(destination.link.path)
                                ?: throw IOException("Local Sandbox is unavailable")
                            if (!hostFile.isFile) {
                                return@withContext HtmlPreviewFileResult.Failed(com.newoether.agora.R.string.markdown_link_file_missing)
                            }
                            hostFile
                        } else {
                            downloadDeviceFile(
                                target = destination.link,
                                maxBytes = MAX_HTML_PREVIEW_FILE_BYTES,
                            ).file
                        }
                    }
                    is MarkdownDestination.Web ->
                        return@withContext HtmlPreviewFileResult.Failed(com.newoether.agora.R.string.markdown_link_file_unavailable)
                }
                val size = file.length()
                if (size > MAX_HTML_PREVIEW_FILE_BYTES) {
                    return@withContext HtmlPreviewFileResult.Failed(
                        com.newoether.agora.R.string.html_preview_failed,
                        "HTML file exceeds 1 MB preview limit",
                    )
                }
                val html = file.readText(Charsets.UTF_8)
                if (html.length > HtmlPreviewDocument.MAX_SOURCE_CHARS) {
                    return@withContext HtmlPreviewFileResult.Failed(
                        com.newoether.agora.R.string.html_preview_failed,
                        "HTML source exceeds 512 KB preview limit",
                    )
                }
                synchronized(lock) { htmlPreviewCache[cacheKey] = html }
                HtmlPreviewFileResult.Ready(html)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: MarkdownDeviceFileTooLarge) {
                HtmlPreviewFileResult.Failed(
                    com.newoether.agora.R.string.html_preview_failed,
                    "HTML file exceeds 1 MB preview limit",
                )
            } catch (failure: Exception) {
                HtmlPreviewFileResult.Failed(
                    com.newoether.agora.R.string.html_preview_failed,
                    failure.message?.takeIf { it.isNotBlank() },
                )
            }
        }
    }

    /**
     * Copies one non-image file named by a Markdown link into the shared cache, so the system app
     * that opens it reads a local file. A copy is named after the source SHA-256, which makes an
     * existing file provably current and lets a repeated tap skip the transfer.
     *
     * [onTransfer] runs right before the first byte moves, and only for a real transfer; the caller
     * uses it to announce progress without a notice on cache hits.
     */
    suspend fun downloadDeviceFile(
        target: ShellMediaLink,
        onTransfer: () -> Unit = {},
        maxBytes: Long = MARKDOWN_FILE_MAX_BYTES,
    ): DeviceFileCopy = withContext(Dispatchers.IO) {
        if (target.server.equals(LOCAL_SANDBOX_SERVER, ignoreCase = true)) {
            return@withContext copySandboxFile(target.path, onTransfer, maxBytes)
        }
        val device = devices().firstOrNull { it.enabled && it.name.equals(target.server, ignoreCase = true) }
            ?: throw IOException("Unknown shell device")
        if (device.type == "ssh") throw IOException("SSH devices do not serve files")
        val endpoint = FileTransferEndpoint(
            device.name,
            client = ShellClient(device.serverUrl.trimEnd('/'), device.apiKey, device.conchPublicKey),
        )
        endpoint.checkSupport()
        val info = endpoint.info(target.path)
        val actual = info.transferString("path")
        val size = info.transferLong("size")
        val hash = info.transferString("sha256").lowercase()
        if (size !in 1..MARKDOWN_FILE_MAX_BYTES) throw MarkdownDeviceFileTooLarge(size)
        require(MARKDOWN_FILE_SHA256.matches(hash)) { "Invalid file source metadata" }
        val directory = sharedFileDirectory()
        val file = File(directory, "${hash.take(16)}_${downloadFileName(actual)}")
        if (file.isFile && file.length() == size) {
            return@withContext DeviceFileCopy(file, fromCache = true)
        }
        onTransfer()
        val staging = File.createTempFile(".markdown-file-", ".tmp", directory)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var offset = 0L
            FileOutputStream(staging).use { output ->
                while (offset < size) {
                    currentCoroutineContext().ensureActive()
                    val chunk = endpoint.read(actual, offset, size)
                    check(chunk.size == minOf(TRANSFER_CHUNK_BYTES.toLong(), size - offset).toInt()) {
                        "Source returned an invalid file chunk"
                    }
                    output.write(chunk)
                    digest.update(chunk)
                    offset += chunk.size
                }
                output.fd.sync()
            }
            check(digest.digest().joinToString("") { "%02x".format(it) }.equals(hash, ignoreCase = true)) {
                "File changed during transfer"
            }
            Files.move(
                staging.toPath(),
                file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            DeviceFileCopy(file, fromCache = false)
        } finally {
            staging.delete()
        }
    }

    /** A rootfs file of the Local Sandbox has no FileProvider root of its own; copy it out. */
    private suspend fun copySandboxFile(
        path: String,
        onTransfer: () -> Unit,
        maxBytes: Long = MARKDOWN_FILE_MAX_BYTES,
    ): DeviceFileCopy {
        if (!sandboxEnabled()) throw IOException("Local Sandbox is disabled")
        val manager = sandbox() ?: throw IOException("Local Sandbox is unavailable")
        if (!manager.isAvailable()) throw IOException("Local Sandbox is not installed")
        val source = manager.resolveHostFile(path) ?: throw IOException("Local Sandbox is unavailable")
        if (!source.isFile) throw IOException("Not a regular file")
        val size = source.length()
        if (size <= 0L) throw IOException("File is empty")
        if (size > maxBytes) throw MarkdownDeviceFileTooLarge(size)
        val directory = sharedFileDirectory()
        // Path, size and mtime name one version, so repeated taps reuse the copy instead of
        // leaving one cache file per tap.
        val key = MessageDigest.getInstance("SHA-256")
            .digest("$path\u0000$size\u0000${source.lastModified()}".toByteArray())
            .joinToString("") { "%02x".format(it) }
        val file = File(directory, "sandbox_${key.take(16)}_${downloadFileName(path)}")
        if (file.isFile && file.length() == size) {
            return DeviceFileCopy(file, fromCache = true)
        }
        onTransfer()
        val staging = File.createTempFile(".markdown-file-", ".tmp", directory)
        return try {
            source.inputStream().use { input ->
                staging.outputStream().use { output -> input.copyTo(output, TRANSFER_CHUNK_BYTES) }
            }
            Files.move(
                staging.toPath(),
                file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            DeviceFileCopy(file, fromCache = false)
        } finally {
            staging.delete()
        }
    }

    /** `cache/shared` is declared for the app FileProvider, so the copy can reach a system app. */
    private fun sharedFileDirectory(): File =
        File(context.applicationContext.cacheDir, "shared").apply { mkdirs() }
}

/** A Conch file over the cache limit; a preview of its bytes cannot be produced. */
internal class MarkdownDeviceFileTooLarge(size: Long) :
    IOException("File is $size bytes, over the ${MARKDOWN_FILE_MAX_BYTES shr 20} MiB limit")

internal const val MARKDOWN_FILE_MAX_BYTES = 512L shl 20
internal const val MAX_HTML_PREVIEW_FILE_BYTES = 1L shl 20

private val MARKDOWN_FILE_SHA256 = Regex("[a-f0-9]{64}")

/** Safe cache name that keeps the extension FileProvider uses to pick a MIME type. */
private fun downloadFileName(path: String): String {
    val raw = path.substringBefore('?').substringBefore('#').substringAfterLast('/')
    val extension = raw.substringAfterLast('.', "").lowercase()
        .filter { it.isLetterOrDigit() }.take(8)
    val stem = raw.substringBeforeLast('.', raw).filter { it.isLetterOrDigit() || it in "_-" }
        .take(48).ifEmpty { "file" }
    return if (extension.isEmpty()) stem else "$stem.$extension"
}

/** Provided by native chat only; Remote sessions keep their own image ownership. */
internal val LocalShellMarkdownMedia = staticCompositionLocalOf<ShellMarkdownMedia?> { null }
