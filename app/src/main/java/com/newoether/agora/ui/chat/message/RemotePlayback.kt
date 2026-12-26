package com.newoether.agora.ui.chat.message

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.newoether.agora.model.RemoteFileReference
import com.newoether.agora.remote.remoteIdentity
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal val LocalRemotePlayback = staticCompositionLocalOf<RemotePlayback?> { null }

internal fun remoteMediaFile(
    playback: RemotePlayback?, ref: RemoteFileReference, directory: File,
    load: suspend (RemoteFileReference, File) -> File,
): RemoteMediaFile {
    val fetch: suspend () -> File = { load(ref, directory) }
    return playback?.media(ref, fetch) ?: RemoteMediaFile(ref, fetch)
}

/** Files come only from the authenticated message slot, never from a Markdown URL. */
internal class RemoteMediaFile(
    ref: RemoteFileReference,
    private val load: suspend () -> File,
) {
    val name = ref.name
    val key = remoteIdentity(ref.messageId, ref.revision, ref.index.toString(), name)
    private val mutex = Mutex()
    var cached by mutableStateOf<File?>(null)
        private set

    suspend fun fetch(): File = mutex.withLock {
        val file = cached
        if (file != null && withContext(Dispatchers.IO) { file.isFile }) return file
        load().also { cached = it }
    }
}

/** Same audio controls as Chat, without granting Remote access to the local shell media resolver. */
internal class RemotePlayback(context: Context, private val scope: CoroutineScope) {
    val audio = MarkdownAudioPlayerController(context, null, scope)
    private val files = mutableMapOf<RemoteFileReference, RemoteMediaFile>()

    fun media(ref: RemoteFileReference, load: suspend () -> File): RemoteMediaFile =
        files.getOrPut(ref) { RemoteMediaFile(ref, load) }

    fun release() {
        audio.release()
        val downloaded = files.values.mapNotNull { it.cached }
        files.clear()
        if (downloaded.isNotEmpty()) scope.launch(NonCancellable + Dispatchers.IO) {
            downloaded.forEach { it.delete() }
        }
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
