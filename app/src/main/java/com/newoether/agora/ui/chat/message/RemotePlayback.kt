package com.newoether.agora.ui.chat.message

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.newoether.agora.model.RemoteFileReference
import com.newoether.agora.remote.remoteIdentity
import com.newoether.agora.remote.RemoteProgress
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal val LocalRemotePlayback = staticCompositionLocalOf<RemotePlayback?> { null }

internal fun remoteMediaFile(
    playback: RemotePlayback?, ref: RemoteFileReference, directory: File,
    load: RemoteFileLoader,
): RemoteMediaFile {
    val fetch: suspend (RemoteProgress?) -> File? = { load(ref, directory, it) }
    return playback?.media(ref, fetch) ?: RemoteMediaFile(ref, fetch)
}

/** Files come only from the authenticated message slot, never from a Markdown URL. */
internal class RemoteMediaFile(
    ref: RemoteFileReference,
    private val load: suspend (RemoteProgress?) -> File?,
) {
    val name = ref.name
    val key = remoteIdentity(ref.messageId, ref.revision, ref.index.toString(), name)
    private val mutex = Mutex()
    var cached by mutableStateOf<File?>(null)
        private set
    var progress by mutableStateOf<MarkdownVideoDownload.Downloading?>(null)
        private set

    suspend fun restore() = mutex.withLock {
        try { cached = load(null) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { cached = null }
    }

    suspend fun fetch(): File = mutex.withLock {
        // RemoteFileAccess rechecks owner, revision and device on every cache hit.
        try {
            checkNotNull(load { read, total -> progress = MarkdownVideoDownload.Downloading(read, total) })
                .also { cached = it }
        } catch (error: Exception) {
            cached = null
            throw error
        } finally { progress = null }
    }
}

/** Same audio controls as Chat, without granting Remote access to the local shell media resolver. */
internal class RemotePlayback(context: Context, private val scope: CoroutineScope) {
    val audio = MarkdownAudioPlayerController(context, null, scope)
    private val files = mutableMapOf<RemoteFileReference, RemoteMediaFile>()

    fun media(ref: RemoteFileReference, load: suspend (RemoteProgress?) -> File?): RemoteMediaFile =
        files.getOrPut(ref) { RemoteMediaFile(ref, load) }

    fun release() {
        audio.release()
        files.clear()
    }
}

@Composable
internal fun rememberRemotePlayback(owner: String): RemotePlayback = key(owner) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val playback = remember { RemotePlayback(context, scope) }
    DisposableEffect(playback) { onDispose { playback.release() } }
    playback
}
