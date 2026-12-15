package com.newoether.agora.ui.chat.bottombar

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Link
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
import com.newoether.agora.ui.settings.SettingsSelectionPill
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
internal fun DeliveryWarning(item: SelectedAttachment) {
    Text(stringResource(if (item.storage.isLocalSandbox) R.string.delivery_blocked else R.string.delivery_vision),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
}

@Composable
internal fun DeliveryChip(
    item: SelectedAttachment, policy: AttachmentPolicy, editable: Boolean, edit: () -> Unit,
) {
    val link = item.storage.isLocalSandbox
    val blocked = policy.conflict(item)
    val canEdit = item.canReconfigure() && (policy.links || link || item.type in setOf("pdf", "video"))
    val label = when {
        blocked -> stringResource(R.string.delivery_pending)
        link -> stringResource(R.string.delivery_link)
        item.type == "pdf" && item.selectedPages != null ->
            stringResource(R.string.delivery_page_count, item.selectedPages.orEmpty().size)
        item.type == "video" && item.frameCount != null ->
            stringResource(R.string.delivery_frame_count, item.processedFrames?.size ?: item.frameCount ?: 0)
        else -> stringResource(embedLabel(item.type))
    }
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape, onClick = edit, enabled = editable && canEdit,
        color = if (blocked) colors.errorContainer else colors.secondaryContainer,
        contentColor = if (blocked) colors.onErrorContainer else colors.onSecondaryContainer,
        modifier = Modifier.padding(top = 4.dp).heightIn(min = 30.dp),
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (link && !blocked) Icon(Icons.Rounded.Link, null, Modifier.size(14.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            if (canEdit) Icon(Icons.Rounded.ExpandMore, null, Modifier.size(14.dp))
        }
    }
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
    val allowed = if (link) policy.links else inlineAllowed && (item.type != "pdf" || pages.isNotEmpty())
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
            .padding(horizontal = 24.dp, vertical = 12.dp).animateContentSize()) {
            Text(stringResource(R.string.delivery_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(item.fileName.orEmpty(), maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            if (policy.conflict(item)) DeliveryWarning(item)
            if (policy.links) {
                SettingsSelectionPill(stringResource(R.string.delivery_link), link, { link = true },
                    Modifier.fillMaxWidth(), !applying, colors.secondaryContainer, colors.onSecondaryContainer)
            }
            if (item.canEmbed()) {
                SettingsSelectionPill(stringResource(embedLabel(item.type)), !link, { link = false },
                    Modifier.fillMaxWidth(), inlineAllowed && !applying, colors.secondaryContainer, colors.onSecondaryContainer)
            }
            AnimatedVisibility(link && policy.links) {
                Text(stringResource(R.string.delivery_whole), style = MaterialTheme.typography.bodyMedium)
            }
            AnimatedVisibility(!link && item.type in setOf("video", "pdf")) {
                Column {
                    if (item.type == "video") Text(stringResource(R.string.delivery_silent), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { picking = true }, enabled = !applying) {
                        Text(if (item.type == "video") stringResource(R.string.delivery_frame_count, frames)
                            else stringResource(R.string.pdf_pages_selected, pages.size) + " / " + total)
                    }
                }
            }
            if (!link && item.type != "file") {
                val count = when (item.type) {
                    "video" -> if (changed) frames else item.processedFrames?.size ?: frames
                    "pdf" -> pages.size
                    else -> 1
                }
                val cost = remember(policy.modelId, item, count) { policy.imageCost(item, count) }
                Text("≈ $cost tokens", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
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
