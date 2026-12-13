package com.newoether.agora.ui.remote

import android.content.ClipData
import android.content.ContentResolver
import android.net.Uri
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputContentInfo
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import com.newoether.agora.remote.RemoteViewModel
import kotlinx.coroutines.Job

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
internal fun RemoteImagePaste(
    owner: String, vm: RemoteViewModel, enabled: Boolean,
    content: @Composable (Modifier) -> Unit,
) {
    val resolver = LocalContext.current.contentResolver
    val ready by rememberUpdatedState(enabled)
    val currentOwner by rememberUpdatedState(owner)
    // The keyboard may connect before the first capabilities snapshot arrives.
    val interceptor = remember(owner, vm) {
        PlatformTextInputInterceptor { request, next ->
            next.startInputMethod(PlatformTextInputMethodRequest { info ->
                remoteImageConnection(request.createInputConnection(info), info,
                    { ready && owner == currentOwner },
                    { vm.addAttachments(owner, listOf(it)) })
            })
        }
    }
    val receiver = remember(owner, vm, resolver) {
        object : ReceiveContentListener {
            override fun onReceive(transferableContent: TransferableContent): TransferableContent? {
                if (!ready || owner != currentOwner) return transferableContent
                val advertised = transferableContent.hasMediaType(MediaType.Image)
                val images = mutableListOf<Uri>()
                val remaining = transferableContent.consume { item ->
                    val uri = item.imageUri(resolver, advertised) ?: return@consume false
                    images.add(uri)
                }
                if (images.isNotEmpty()) vm.addAttachments(owner, images)
                return remaining
            }
        }
    }
    InterceptPlatformTextInput(interceptor) { content(Modifier.contentReceiver(receiver)) }
}

internal fun imageUris(clip: ClipData, resolver: ContentResolver): List<Uri> {
    val advertised = clip.description.hasMimeType("image/*")
    return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).imageUri(resolver, advertised) }
}

private fun ClipData.Item.imageUri(resolver: ContentResolver, advertised: Boolean): Uri? {
    val source = uri?.takeIf { it.scheme == "content" } ?: return null
    val mime = runCatching { resolver.getType(source) }.getOrNull()
    return source.takeIf { mime?.startsWith("image/") ?: advertised }
}

internal fun remoteImageConnection(
    base: InputConnection, info: EditorInfo, enabled: () -> Boolean, enqueue: (Uri) -> Job?,
): InputConnection {
    info.contentMimeTypes = (info.contentMimeTypes.orEmpty().toList() +
        listOf("image/*", "image/png", "image/jpeg", "image/webp", "image/gif")).distinct().toTypedArray()
    return object : InputConnectionWrapper(base, false) {
        override fun commitContent(inputContentInfo: InputContentInfo, flags: Int, opts: Bundle?): Boolean {
            if (!inputContentInfo.description.hasMimeType("image/*")) {
                return super.commitContent(inputContentInfo, flags, opts)
            }
            val uri = inputContentInfo.contentUri
            if (!enabled() || uri.scheme != "content") return false
            val grant = flags and InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION != 0
            if (grant && runCatching { inputContentInfo.requestPermission() }.isFailure) return false
            // The IME grant belongs to this object, not to the Uri queued for the IO worker.
            var job: Job? = null
            try {
                job = enqueue(uri)
                return job != null
            } finally {
                if (grant) {
                    fun release() { runCatching { inputContentInfo.releasePermission() } }
                    job?.invokeOnCompletion { release() } ?: release()
                }
            }
        }
    }
}
