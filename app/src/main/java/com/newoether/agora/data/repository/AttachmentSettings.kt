package com.newoether.agora.data.repository

import com.newoether.agora.data.AttachmentModes
import com.newoether.agora.data.ImageQualitySettings
import com.newoether.agora.data.ImageQualitySettingsStore
import com.newoether.agora.data.SettingsAttachmentStore
import kotlinx.coroutines.CoroutineScope

/** Attachment routing and image encoding are independent records with separate write order. */
internal class AttachmentSettings(
    private val routing: SettingsAttachmentStore,
    private val encoding: ImageQualitySettingsStore,
    publication: SettingsFlowPublication,
    scope: CoroutineScope,
) {
    val modes = publication.hot(routing.modes, AttachmentModes())
    val quality = publication.hot(encoding.settings, ImageQualitySettings())
    private val modeWrites = SettingWrites(scope)
    private val qualityWrites = SettingWrites(scope)

    fun setMode(type: String, link: Boolean) = modeWrites.enqueue { routing.save(type, link) }

    fun updateQuality(mode: String? = null, customMaxLongEdge: Int? = null, customJpegQuality: Int? = null) =
        qualityWrites.enqueue { encoding.update(mode, customMaxLongEdge, customJpegQuality) }
}
