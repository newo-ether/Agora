package com.newoether.agora.ui.remote

import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import com.newoether.agora.R
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.newoether.agora.remote.RemoteViewModel
import com.newoether.agora.ui.chat.bottombar.AttachmentAddMenu

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RemoteAttachmentPicker(owner: String, enabled: Boolean, itemsEnabled: Boolean, vm: RemoteViewModel) {
    val context = LocalContext.current
    var photoOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var fileOwner by rememberSaveable { mutableStateOf<String?>(null) }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(16)) { uris ->
        photoOwner?.let { vm.addAttachments(it, uris) }; photoOwner = null
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        fileOwner?.let { vm.addAttachments(it, uris) }; fileOwner = null
    }
    AttachmentAddMenu(enabled = enabled, showCamera = false, showVideos = false, itemsEnabled = itemsEnabled,
        onCamera = {}, onVideos = {},
        onPasteImage = {
            // Read only after an explicit click, never on focus, menu open or recomposition.
            val clip = runCatching { context.getSystemService(ClipboardManager::class.java)?.primaryClip }.getOrNull()
            val images = clip?.let { imageUris(it, context.contentResolver) }.orEmpty()
            if (images.isEmpty()) {
                Toast.makeText(context, R.string.no_clipboard_image, Toast.LENGTH_SHORT).show()
            } else {
                vm.addAttachments(owner, images)
            }
        },
        onPhotos = { photoOwner = owner; photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        onFiles = { fileOwner = owner; files.launch(arrayOf("*/*")) })
}
