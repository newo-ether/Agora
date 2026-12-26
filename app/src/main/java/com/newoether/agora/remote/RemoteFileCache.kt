package com.newoether.agora.remote

import com.newoether.agora.model.RemoteFileReference
import com.newoether.agora.util.ShellCrypto
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal typealias RemoteProgress = (Long, Long) -> Unit

internal class RemoteFileAccess(
    scope: CoroutineScope,
    private val state: kotlinx.coroutines.flow.StateFlow<RemoteState>,
    private val clientFor: (RemoteState) -> FiloClient?,
) {
    private val cache = RemoteFileCache(scope)

    suspend fun load(owner: String, file: RemoteFileReference, dir: File, progress: RemoteProgress?): File? {
        fun RemoteState.matches() = payloadOwner == owner && nodes.any {
            it.id == file.messageId && it.revision == file.revision
        }
        val snapshot = state.value
        require(snapshot.matches())
        val client = requireNotNull(clientFor(snapshot))
        val key = remoteIdentity(client.attachmentScope, owner)
        val result = if (progress == null) cache.peek(dir, key, file) else cache.load(dir, key, file, progress) {
            client.artifact(snapshot.session!!.id, file, dir, it)
        }
        val current = state.value
        if (!current.matches() || clientFor(current)?.attachmentScope != client.attachmentScope) throw CancellationException()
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
        val extension = ref.name.substringAfterLast('.').lowercase()
        require(extension.matches(Regex("[a-z0-9]{1,8}")))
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
