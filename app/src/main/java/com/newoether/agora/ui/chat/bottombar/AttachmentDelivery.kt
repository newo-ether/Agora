package com.newoether.agora.ui.chat.bottombar

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.model.AttachmentImportState
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.ui.chat.PdfPageSelectDialog
import com.newoether.agora.ui.chat.VideoSliceDefaults
import com.newoether.agora.ui.chat.VideoSliceDialog
import com.newoether.agora.ui.components.DialogWindowEdgeToEdge
import com.newoether.agora.ui.settings.PillTabSwitcher
import com.newoether.agora.ui.settings.embedLabel
import com.newoether.agora.viewmodel.*
import java.io.File
import kotlinx.coroutines.launch

internal data class DeliveryOwner(
    val ownerId: String, val controller: ConversationComposerController, val policy: AttachmentPolicy?,
)

@Composable
internal fun rememberDeliveryOwner(ownerId: String, controller: ConversationComposerController): DeliveryOwner {
    val flow = remember(controller) { controller.policyChanges?.invoke() }
    val policy = flow?.collectAsState(initial = null)?.value
    return DeliveryOwner(ownerId, controller, policy)
}

@Composable
internal fun DeliveryWarning(link: Boolean) {
    Text(stringResource(if (link) R.string.delivery_blocked else R.string.delivery_vision),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeliverySheet(
    owner: DeliveryOwner, item: SelectedAttachment, policy: AttachmentPolicy,
    remove: (String) -> Unit, close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val source = item.draftOriginal ?: return
    val total = item.pageCount ?: 0
    val duration = item.videoDurationMs ?: 0L
    var link by remember { mutableStateOf(item.storage.isLocalSandbox) }
    var pages by remember {
        mutableStateOf(item.originalPages ?: (0 until minOf(total, 5)).toSet())
    }
    var frames by remember { mutableIntStateOf(item.frameCount ?: VideoSliceDefaults.defaultFrameCount(duration)) }
    var interval by remember { mutableLongStateOf(item.sliceIntervalMs ?: duration / frames.coerceAtLeast(2)) }
    var picking by remember { mutableStateOf(false) }
    var applying by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val inlineAllowed = item.canEmbed() && (item.type == "file" || policy.vision)
    val options = buildList {
        if (policy.links) add(true)
        if (inlineAllowed) add(false)
    }
    val allowed = link in options && (link || item.type != "pdf" || pages.isNotEmpty())
    val changed = link != item.storage.isLocalSandbox || item.importState == AttachmentImportState.FAILED ||
        (!link && when (item.type) {
            "pdf" -> pages != item.originalPages
            "video" -> frames != item.frameCount || interval != item.sliceIntervalMs
            else -> false
        })
    ModalBottomSheet(
        onDismissRequest = { if (!applying) close() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceContainer,
    ) {
        DialogWindowEdgeToEdge()
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 12.dp)) {
            Text(stringResource(R.string.delivery_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(item.fileName.orEmpty(), maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            if (options.isNotEmpty()) {
                PillTabSwitcher(
                    tabs = options.map { isLink ->
                        stringResource(if (isLink) R.string.delivery_link else embedLabel(item.type))
                    },
                    selectedIndex = options.indexOf(link),
                    onSelect = { link = options[it] },
                    enabled = !applying,
                )
            }
            // Measure the new body immediately. Only the switcher animates when modes change.
            if (link !in options) {
                DeliveryWarning(link)
            } else {
                if (!link && (item.type == "video" || item.type == "pdf")) {
                    OutlinedButton(onClick = { picking = true }, enabled = !applying,
                        modifier = Modifier.padding(top = 12.dp)) {
                        Text(if (item.type == "video") stringResource(R.string.delivery_frame_count, frames)
                            else stringResource(R.string.pdf_pages_selected, pages.size) + " / " + total)
                    }
                }
                val count = when (item.type) {
                    "video" -> if (changed) frames else item.processedFrames?.size ?: frames
                    "pdf" -> pages.size
                    else -> 1
                }
                Text(deliveryExplanation(item, policy, link, count),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp))
            }
            if (failed) Text(stringResource(R.string.delivery_failed), color = colors.error)
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { remove(item.localId); close() }, enabled = !applying) {
                    Text(stringResource(R.string.remove), color = colors.error)
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = close, enabled = !applying) { Text(stringResource(R.string.cancel)) }
                Button(enabled = allowed && !applying && changed, onClick = {
                    applying = true
                    scope.launch {
                        failed = !owner.controller.changeDelivery(owner.ownerId, item.localId, link, pages, frames, interval)
                        applying = false
                        if (!failed) close()
                    }
                }) { Text(stringResource(R.string.delivery_apply)) }
            }
        }
    }
    if (picking && item.type == "pdf") {
        PdfPageSelectDialog(totalPages = total, thumbnailSource = source, selectedPages = pages,
            onTogglePage = { pages = if (it in pages) pages - it else pages + it },
            onSelectAll = { pages = if (it) (0 until total).toSet() else emptySet() },
            onConfirm = { pages = it.selectedPages; picking = false }, onDismiss = { picking = false })
    }
    if (picking && item.type == "video") {
        VideoSliceDialog(videoUri = Uri.fromFile(File(source)).toString(), durationMs = duration,
            initialFrames = frames, onConfirm = { frames = it.frameCount; interval = it.intervalMs; picking = false },
            onDismiss = { picking = false })
    }
}

@Composable
private fun deliveryExplanation(
    item: SelectedAttachment,
    policy: AttachmentPolicy,
    link: Boolean,
    count: Int,
): String {
    if (link) return stringResource(when (item.type) {
        "pdf" -> R.string.delivery_link_pdf
        "video" -> R.string.delivery_link_video
        else -> R.string.delivery_link_original
    })
    if (item.type == "file") return stringResource(R.string.delivery_embed_text)
    val cost = remember(policy.modelId, item, count) { policy.imageCost(item, count) }
    val label = when (item.type) {
        "pdf" -> R.string.delivery_embed_pdf
        "video" -> R.string.delivery_embed_video
        else -> R.string.delivery_embed_image
    }
    return stringResource(label, cost)
}
