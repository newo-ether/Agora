package com.newoether.agora.remote

import com.newoether.agora.model.RemoteFileReference
import com.newoether.agora.util.ShellCrypto
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

// A stored text excerpt may have a source filename such as build.gradle.kts.
// Give the Android viewer the content type of the bytes we actually received.
internal fun RemoteFileReference.downloadExtension(): String = when (mime) {
    "text/plain" -> "txt"
    "application/octet-stream" -> "bin"
    else -> name.substringAfterLast('.', "").lowercase().also {
        require(it in setOf("mp4", "m4v", "mov", "webm", "mp3", "wav", "m4a", "ogg", "flac",
            "pdf", "pptx", "docx", "xlsx", "csv", "zip", "html"))
        require(it != "html" || mime == "text/html")
    }
}

internal typealias RemoteProgress = (Long, Long) -> Unit

internal class RemoteFileAccess(
    scope: CoroutineScope,
    private val state: kotlinx.coroutines.flow.StateFlow<RemoteState>,
    private val clientFor: (RemoteState) -> FiloClient?,
) {
    private val cache = RemoteFileCache(scope)
    // A restored address can have the same token, message IDs and revisions. Isolate both
    // attachment and image downloads still running in the ViewModel after detachment.
    private val replacements = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun registerDevice(id: String, cacheId: String) {
        // In this lifetime a detach has already rotated the in-flight transfer key.
        if (cacheId.isNotBlank()) replacements.putIfAbsent(id, cacheId)
    }

    fun forgetDevice(id: String) {
        replacements[id] = java.util.UUID.randomUUID().toString()
    }

    fun attachmentScope(client: FiloClient): String = replacements[client.address]?.let {
        remoteIdentity(client.attachmentScope, it)
    } ?: client.attachmentScope

    suspend fun load(owner: String, file: RemoteFileReference, dir: File, progress: RemoteProgress?): File? {
        fun RemoteState.matches() = payloadOwner == owner && nodes.any {
            it.id == file.messageId && it.revision == file.revision
        }
        val snapshot = state.value
        require(snapshot.matches())
        val client = requireNotNull(clientFor(snapshot))
        val credential = attachmentScope(client)
        val key = remoteIdentity(credential, owner)
        val result = if (progress == null) cache.peek(dir, key, file) else cache.load(dir, key, file, progress) {
            client.artifact(snapshot.session!!.id, file, dir, it)
        }
        val current = state.value
        if (!current.matches() || clientFor(current)?.let(::attachmentScope) != credential) throw CancellationException()
        return result
    }
}

/** Only files that have passed authenticated EOF and size checks become reusable. */
internal class RemoteFileCache(private val scope: CoroutineScope, private val budget: Long = 512L shl 20) {
    private class Transfer {
        val bytes = MutableStateFlow(0L to -1L)
        lateinit var file: Deferred<File>
    }
    private val transfers = mutableMapOf<String, Transfer>()
    private val slots = Semaphore(2)
    private val disk = Any()

    private fun target(dir: File, owner: String, ref: RemoteFileReference): File {
        val key = remoteIdentity(owner, ref.messageId, ref.revision, ref.index.toString(), ref.name, ref.mime)
        val extension = ref.downloadExtension()
        return File(dir, "asset-" + ShellCrypto.sha256Hex(key.toByteArray()) + "." + extension)
    }

    suspend fun peek(dir: File, owner: String, ref: RemoteFileReference): File? = withContext(Dispatchers.IO) {
        val file = target(dir, owner, ref)
        synchronized(disk) {
            file.takeIf { it.isFile && it.length() > 0 }?.also { it.setLastModified(System.currentTimeMillis()) }
        }
    }

    suspend fun load(dir: File, owner: String, ref: RemoteFileReference, progress: RemoteProgress,
        fetch: suspend (RemoteProgress) -> File): File = coroutineScope {
        val target = target(dir, owner, ref)
        val key = target.path
        val transfer = synchronized(transfers) {
            transfers[key] ?: Transfer().also { task ->
                task.file = scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
                    slots.withPermit {
                        peek(dir, owner, ref) ?: run {
                            val temp = fetch { read, total -> task.bytes.value = read to total }
                            try {
                                ensureActive()
                                synchronized(disk) {
                                    check(temp.length() > 0 && temp.renameTo(target))
                                    trim(dir, target)
                                }
                                target
                            } finally { temp.delete() }
                        }
                    }
                }
                transfers[key] = task
                task.file.invokeOnCompletion { synchronized(transfers) { transfers.remove(key, task) } }
            }
        }
        val observer = launch { transfer.bytes.collect { (received, total) -> progress(received, total) } }
        try { transfer.file.await() } finally { observer.cancel() }
    }

    private fun trim(dir: File, current: File) {
        val files = dir.listFiles().orEmpty().filter { it.name.startsWith("asset-") && it.isFile }
        var remaining = files.sumOf { it.length() }
        var count = files.size
        for (file in files.sortedBy { it.lastModified() }) {
            if (remaining <= budget && count <= 256) break
            if (file == current) continue
            val size = file.length()
            if (file.delete()) { remaining -= size; count-- }
        }
    }
}
