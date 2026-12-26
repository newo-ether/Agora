package com.newoether.agora.ui.remote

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
import com.newoether.agora.ui.common.LocalAgoraHaptics

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RemoteAttachmentPicker(owner: String, enabled: Boolean, itemsEnabled: Boolean, vm: RemoteViewModel) {
    var photoOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var fileOwner by rememberSaveable { mutableStateOf<String?>(null) }
    val haptics = LocalAgoraHaptics.current
    fun accept(target: String?, uris: List<android.net.Uri>) {
        if (target == null) return
        val added = vm.addAttachments(target, uris)
        if (added != null && target == owner && target == vm.state.value.owner) haptics.selection()
    }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(16)) { uris ->
        accept(photoOwner, uris)
        photoOwner = null
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        accept(fileOwner, uris)
        fileOwner = null
    }
    AttachmentAddMenu(enabled = enabled, showCamera = false, showVideos = true, itemsEnabled = itemsEnabled,
        onCamera = {}, onVideos = { photoOwner = owner; photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
        onPhotos = { photoOwner = owner; photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        onFiles = { fileOwner = owner; files.launch(arrayOf("*/*")) })
}
