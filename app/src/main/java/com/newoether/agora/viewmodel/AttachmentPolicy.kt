package com.newoether.agora.viewmodel

import com.newoether.agora.data.AttachmentModes
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.model.AttachmentImportState
import com.newoether.agora.model.AttachmentStorage
import com.newoether.agora.model.ModelId
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.util.Constants
import com.newoether.agora.util.FileValidator
import kotlinx.coroutines.flow.*

/** Apply defaults once, after MIME classification. Existing items always keep their chosen route. */
internal data class AttachmentPolicy(
    val modes: AttachmentModes,
    val enabled: Boolean,
    val available: Boolean,
    val modelId: String = "",
    val tools: Boolean = true,
    val vision: Boolean = true,
) {
    val links get() = enabled && available && tools

    fun admit(item: SelectedAttachment): SelectedAttachment {
        // An explicit link captured before a toggle must never turn into an inline disclosure.
        val link = (enabled && modes.link(item.type)) ||
            (!enabled && item.storage.isLocalSandbox) || !item.canEmbed()
        return item.copy(storage = if (link) AttachmentStorage.LOCAL_SANDBOX_PENDING else AttachmentStorage.APP_PRIVATE)
    }

    fun conflict(item: SelectedAttachment): Boolean = when {
        item.storage.isLocalSandbox -> !links || item.importState == AttachmentImportState.FAILED
        item.type != "file" -> !vision
        else -> !item.canEmbed()
    }

    fun forModel(settings: SettingsRepository, model: String): AttachmentPolicy {
        val id = ModelId.parse(model)
        if (id.providerName != Constants.PROVIDER_LOCAL) return copy(modelId = model)
        val local = settings.localModels.models.value.firstOrNull { it.modelId == id.modelName }
        return copy(
            modelId = model,
            tools = id.modelName !in settings.localModels.toolIncapableModels.value,
            vision = local == null || local.mmprojPath.isNotBlank(),
        )
    }
}

internal fun SelectedAttachment.canEmbed(): Boolean =
    type != "file" || FileValidator.routeForMimeType(mimeType) == FileValidator.AttachmentRoute.TEXT ||
        (!storage.isLocalSandbox && preparedText != null)

internal fun SelectedAttachment.canReconfigure(): Boolean =
    draftOriginal != null && storage != AttachmentStorage.LOCAL_SANDBOX_RUNTIME && !unavailable

internal fun ConversationComposerController.canSend(items: List<SelectedAttachment>): Boolean {
    if (items.isEmpty()) return true
    val current = attachmentPolicy() ?: return true
    return items.none { current.conflict(it) }
}

/** Pass null for an unprepared page or frame. No file IO is needed for either estimate. */
internal fun AttachmentPolicy.imageCost(item: SelectedAttachment?, count: Int): Long {
    val estimator = com.newoether.agora.api.util.ContextTokenEstimator.forModel(modelId)
    if (item == null || item.imageArtifacts.isEmpty() || item.storage.isLocalSandbox || item.imageArtifacts.size != count) {
        return estimator.imageTokens(com.newoether.agora.api.util.tokens.ImageDescriptor()) * count
    }
    return item.imageArtifacts.sumOf {
        estimator.imageTokens(com.newoether.agora.api.util.tokens.ImageDescriptor(it.sizeBytes, it.width, it.height))
    }
}

internal fun ChatViewModel.activeAttachmentPolicy() = AttachmentPolicy(
    settings.attachments.modes.value, settings.tools.sandboxEnabled.state.value, sandboxAttachmentReady,
).forModel(settings, selection.currentActiveModel.value)

internal fun ChatViewModel.attachmentPolicyFlow() =
    combine(
        settings.attachments.modes, settings.tools.sandboxEnabled.state, selection.currentActiveModel,
        settings.localModels.toolIncapableModels, settings.localModels.models,
    ) { _, _, _, _, _ -> Unit }.combine(sandboxManager?.isInstallingRootfs ?: flowOf(false)) { _, _ ->
        activeAttachmentPolicy()
    }.flowOn(kotlinx.coroutines.Dispatchers.IO).distinctUntilChanged()
