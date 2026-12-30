package com.newoether.agora.ui.settings.datacontrol

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.ConversationDeletionTarget
import com.newoether.agora.data.ConversationStorage
import com.newoether.agora.data.StorageBreakdown
import com.newoether.agora.ui.chat.ChatDeleteConfirmDialog
import com.newoether.agora.ui.chat.ChatDeleteDialogPhase
import com.newoether.agora.ui.chat.bottombar.LegendRow
import com.newoether.agora.ui.chat.bottombar.SegmentedBar
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.ui.settings.CollapsingSettingsLazyScaffold
import com.newoether.agora.ui.settings.PillTabSwitcher
import com.newoether.agora.ui.settings.SettingsGroup
import com.newoether.agora.ui.settings.SettingsGroupLabel
import com.newoether.agora.ui.settings.SettingsItem
import com.newoether.agora.ui.settings.StatsLoadingValue
import com.newoether.agora.ui.settings.StatsPlaceholder
import com.newoether.agora.ui.settings.settingsGroupRowShape
import com.newoether.agora.ui.settings.statsSegmentColors
import com.newoether.agora.ui.settings.statsStaleAlpha
import com.newoether.agora.viewmodel.DataControlController
import kotlin.coroutines.resume
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/** Order of the Conversations group; a message tie falls back to size and then id. */
private enum class StorageSort { SIZE, MESSAGES }

/**
 * Storage page under Data Control: app-private usage by owner as a segmented bar, then
 * conversations sorted by size or message count with expandable breakdowns and multi-select delete.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SettingsStoragePage(
    dataControl: DataControlController,
    deleteConversation: (ConversationDeletionTarget, (Boolean) -> Unit) -> Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val report = dataControl.storageReport.collectAsState().value
    val counting = dataControl.storageRefreshing.collectAsState().value

    // A fresh report must never silently retarget a selection or a retry.
    var selected by remember { mutableStateOf<Map<String, ConversationDeletionTarget>>(emptyMap()) }
    fun toggleSelection(target: ConversationDeletionTarget) {
        selected = if (target.id in selected) selected - target.id else selected + (target.id to target)
    }
    var sort by rememberSaveable { mutableStateOf(StorageSort.SIZE) }
    var expanded by remember { mutableStateOf<Set<String>>(emptySet()) }
    // Bulk delete: null hides the dialog; the targets are those still to delete (failures after a pass).
    var deletePhase by remember { mutableStateOf<ChatDeleteDialogPhase?>(null) }
    var deletions by remember { mutableStateOf<List<ConversationDeletionTarget>>(emptyList()) }
    var deletedCount by remember { mutableIntStateOf(0) }
    val selecting = selected.isNotEmpty()
    val pending = deletePhase == ChatDeleteDialogPhase.PENDING

    LaunchedEffect(Unit) { dataControl.refreshStorage() }
    BackHandler(enabled = selecting) { selected = emptyMap() }

    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)

    val staleAlpha = statsStaleAlpha(counting && report != null)

    CollapsingSettingsLazyScaffold(
        title = if (selecting) {
            stringResource(R.string.storage_selected, selected.size)
        } else {
            stringResource(R.string.storage_title)
        },
        onBack = { if (selecting) selected = emptyMap() else onBack() },
        actions = {
            if (selecting) {
                IconButton(onClick = { selected = emptyMap() }) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.cancel))
                }
                IconButton(
                    onClick = {
                        deletions = selected.values.toList()
                        deletedCount = 0
                        deletePhase = ChatDeleteDialogPhase.CONFIRM
                    },
                    enabled = !pending,
                ) {
                    Icon(Icons.Rounded.Delete, stringResource(R.string.delete))
                }
            }
        },
    ) {
        item(key = "storage_total") {
            TotalGroup(report?.breakdown, counting, staleAlpha, ::size)
        }
        item(key = "storage_conversations_title") {
            SettingsGroupLabel(stringResource(R.string.storage_conversations))
        }
        val conversations = report?.conversations
        // The report arrives sorted by size; the message order re-sorts the same rows.
        val ordered = when (sort) {
            StorageSort.SIZE -> conversations
            StorageSort.MESSAGES -> conversations?.sortedWith(
                compareByDescending<ConversationStorage> { it.messageCount }
                    .thenByDescending { it.totalBytes }
                    .thenBy { it.id },
            )
        }
        if (!ordered.isNullOrEmpty()) {
            item(key = "storage_sort") {
                // The order control is the first row of the same card stack: an icon and a title like
                // any other item, with the pills on the supporting line so every locale fits.
                StorageRowCard(index = 0, count = ordered.size + 1) {
                    SettingsItem(
                        headlineContent = { Text(stringResource(R.string.storage_sort_by)) },
                        leadingContent = {
                            Icon(
                                Icons.AutoMirrored.Rounded.Sort,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        },
                        supportingContent = {
                            Spacer(Modifier.height(6.dp))
                            PillTabSwitcher(
                                tabs = listOf(
                                    stringResource(R.string.storage_sort_size),
                                    stringResource(R.string.storage_sort_messages),
                                ),
                                selectedIndex = sort.ordinal,
                                onSelect = { sort = StorageSort.entries[it] },
                                tabHeight = 40.dp,
                            )
                        },
                    )
                }
            }
        }
        when {
            ordered == null -> items(
                count = PLACEHOLDER_ROWS,
                key = { "storage_placeholder_$it" },
            ) { index ->
                StorageRowCard(index, PLACEHOLDER_ROWS) { PlaceholderRow() }
            }
            ordered.isEmpty() -> item(key = "storage_empty") {
                StorageRowCard(0, 1) {
                    SettingsItem(headlineContent = {
                        Text(
                            stringResource(R.string.storage_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    })
                }
            }
            else -> itemsIndexed(
                items = ordered,
                key = { _, conversation -> conversation.id },
            ) { index, conversation ->
                StorageRowCard(index + 1, ordered.size + 1) {
                    ConversationStorageRow(
                        conversation = conversation,
                        selecting = selecting,
                        isSelected = conversation.id in selected,
                        isExpanded = conversation.id in expanded,
                        size = ::size,
                        modifier = Modifier.alpha(staleAlpha),
                        onClick = {
                            if (selecting) {
                                toggleSelection(conversation.target)
                            } else {
                                expanded = expanded.toggle(conversation.id)
                            }
                        },
                        onLongClick = { toggleSelection(conversation.target) },
                    )
                }
            }
        }
        // The group used to own the gap under its last row; a lazy list needs it as its own item.
        item(key = "storage_bottom_gap") { Spacer(Modifier.height(24.dp)) }
    }

    deletePhase?.let { phase ->
        val total = deletedCount + deletions.size
        ChatDeleteConfirmDialog(
            phase = phase,
            title = stringResource(R.string.storage_delete_title, total),
            message = stringResource(R.string.storage_delete_message) + "\n\n" +
                stringResource(R.string.peer_local_delete_desc),
            progress = if (total > 0) deletedCount.toFloat() / total else 0f,
            progressLabel = stringResource(R.string.storage_delete_progress, deletedCount, total),
            onConfirm = {
                if (deletePhase == ChatDeleteDialogPhase.PENDING) return@ChatDeleteConfirmDialog
                deletePhase = ChatDeleteDialogPhase.PENDING
                scope.launch {
                    // Let the pending dialog draw before the first delete starts, as the chat menu does.
                    withFrameNanos { }
                    val failed = ArrayList<ConversationDeletionTarget>()
                    for (target in deletions) {
                        val id = target.id
                        if (deleteConversationAwait(target, deleteConversation)) {
                            deletedCount++
                            selected = selected - id
                            expanded = expanded - id
                        } else {
                            failed += target
                        }
                        deletions = deletions - target
                    }
                    dataControl.refreshStorage()
                    if (failed.isEmpty()) {
                        deletePhase = null
                        deletions = emptyList()
                    } else {
                        deletions = failed
                        deletedCount = 0
                        deletePhase = ChatDeleteDialogPhase.FAILED
                    }
                }
            },
            onDismiss = {
                if (deletePhase != ChatDeleteDialogPhase.PENDING) {
                    deletePhase = null
                    deletions = emptyList()
                }
            },
        )
    }
}

/** Runs the UI's conversation delete and suspends until it reports its result. */
internal suspend fun deleteConversationAwait(
    target: ConversationDeletionTarget,
    deleteConversation: (ConversationDeletionTarget, (Boolean) -> Unit) -> Boolean,
): Boolean =
    suspendCancellableCoroutine { continuation ->
        val accepted = deleteConversation(target) { ok ->
            if (continuation.isActive) continuation.resume(ok)
        }
        if (!accepted && continuation.isActive) continuation.resume(false)
    }

@Composable
private fun TotalGroup(
    breakdown: StorageBreakdown?,
    refreshing: Boolean,
    staleAlpha: Float,
    size: (Long) -> String,
) {
    val colors = statsSegmentColors()
    val parts = listOf(
        R.string.storage_database to breakdown?.databaseBytes,
        R.string.storage_attachments to breakdown?.attachmentBytes,
        R.string.storage_local_models to breakdown?.localModelBytes,
        R.string.storage_sandbox to breakdown?.sandboxBytes,
        R.string.storage_cache to breakdown?.cacheBytes,
    )
    val loading = breakdown == null || refreshing
    SettingsGroup(
        title = stringResource(R.string.storage_total),
        items = listOf({
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                // Storage has no counting indicator: while a scan runs the figure cross-fades into
                // the same loading block the list rows use for a missing report.
                StatsLoadingValue(
                    loading = loading,
                    placeholderWidth = 120.dp,
                    placeholderHeight = 28.dp,
                    text = breakdown?.let { size(it.totalBytes) }.orEmpty(),
                    alignment = Alignment.CenterStart,
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(16.dp))
                Column(Modifier.alpha(staleAlpha)) {
                    val total = breakdown?.totalBytes?.coerceAtLeast(1) ?: 1
                    SegmentedBar(
                        fractions = parts.map { (_, bytes) -> (bytes ?: 0L).toFloat() / total },
                        colors = parts.indices.map { colors[it % colors.size] },
                    )
                    Spacer(Modifier.height(16.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        parts.forEachIndexed { index, (label, bytes) ->
                            LegendRow(colors[index % colors.size], stringResource(label)) {
                                StatsLoadingValue(
                                    loading = loading,
                                    placeholderWidth = 44.dp,
                                    placeholderHeight = 12.dp,
                                    text = bytes?.let(size) ?: "—",
                                )
                            }
                        }
                    }
                }
            }
        }),
    )
}

/** One row of the conversations group, shaped like a row inside [SettingsGroup]. */
@Composable
private fun StorageRowCard(index: Int, count: Int, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        if (index > 0) Spacer(Modifier.height(2.dp))
        Surface(
            shape = settingsGroupRowShape(index, count),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            content()
        }
    }
}

@Composable
private fun PlaceholderRow() {
    Row(
        Modifier.fillMaxWidth().padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StatsPlaceholder(160.dp, 14.dp)
            StatsPlaceholder(80.dp, 12.dp)
        }
        Spacer(Modifier.width(16.dp))
        StatsPlaceholder(48.dp, 14.dp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationStorageRow(
    conversation: ConversationStorage,
    selecting: Boolean,
    isSelected: Boolean,
    isExpanded: Boolean,
    size: (Long) -> String,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick).then(modifier)) {
        SettingsItem(
            headlineContent = {
                Text(
                    conversation.title.ifBlank { stringResource(R.string.storage_untitled) },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            supportingContent = {
                val messages = stringResource(R.string.storage_message_count, conversation.messageCount)
                val text = if (conversation.isTaskExecution) {
                    "${stringResource(R.string.storage_task_badge)} · $messages"
                } else {
                    messages
                }
                Text(text)
            },
            leadingSpacing = 0.dp,
            leadingContent = {
                // The check appears with the selection, so a normal tap never shifts the title. The gap
                // after it animates inside this block; a slot-level spacer would indent every row.
                val motion = LocalAgoraMotionPolicy.current
                AnimatedVisibility(
                    visible = selecting,
                    enter = if (motion.allowSpatialTransitions) {
                        expandHorizontally(tween(200)) + fadeIn(tween(200))
                    } else {
                        fadeIn(tween(0))
                    },
                    exit = if (motion.allowSpatialTransitions) {
                        shrinkHorizontally(tween(150)) + fadeOut(tween(150))
                    } else {
                        fadeOut(tween(0))
                    },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = isSelected, onCheckedChange = null)
                        Spacer(Modifier.width(16.dp))
                    }
                }
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        size(conversation.totalBytes),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (!selecting) {
                        Spacer(Modifier.width(4.dp))
                        val motion = LocalAgoraMotionPolicy.current
                        val rotation by animateFloatAsState(
                            targetValue = if (isExpanded) 180f else 0f,
                            animationSpec = if (motion.allowSpatialTransitions) tween(200) else snap(),
                            label = "storageRowArrow",
                        )
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp).rotate(rotation),
                        )
                    }
                }
            },
        )
        AnimatedVisibility(visible = isExpanded && !selecting) {
            val colors = statsSegmentColors()
            val parts = listOf(
                R.string.storage_text to conversation.textBytes,
                R.string.storage_tool_calls to conversation.toolBytes,
                R.string.storage_attachments to conversation.attachmentBytes,
                R.string.storage_embeddings to conversation.embeddingBytes,
                R.string.storage_metadata to conversation.metadataBytes,
            )
            val total = conversation.totalBytes.coerceAtLeast(1)
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                SegmentedBar(
                    fractions = parts.map { (_, bytes) -> bytes.toFloat() / total },
                    colors = parts.indices.map { colors[it % colors.size] },
                )
                Spacer(Modifier.height(12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    parts.forEachIndexed { index, (label, bytes) ->
                        LegendRow(colors[index % colors.size], stringResource(label), size(bytes))
                    }
                }
            }
        }
    }
}

private fun Set<String>.toggle(id: String): Set<String> = if (id in this) this - id else this + id

private const val PLACEHOLDER_ROWS = 3
