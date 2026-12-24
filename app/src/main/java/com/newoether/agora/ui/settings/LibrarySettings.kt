package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.newoether.agora.R
import com.newoether.agora.sync.LibraryReview
import com.newoether.agora.sync.PeerSyncService
import kotlinx.coroutines.*

@Composable
internal fun LibrarySettings(peer: PeerSyncService, pair: String) {
    val grants = peer.libraries
    val scope = rememberCoroutineScope()
    val icons = listOf(Icons.Rounded.Psychology, Icons.Rounded.Extension, Icons.Rounded.Description, Icons.Rounded.Memory)
    val labels = listOf(R.string.export_category_system_prompts, R.string.skills_title,
        R.string.memory_saved_title, R.string.memory_active_title).map { stringResource(it) }
    var statuses by remember(pair) { mutableStateOf(List(4) { 0 }) }
    var confirm by remember(pair) { mutableIntStateOf(0) }
    var review by remember(pair) { mutableStateOf<LibraryReview?>(null) }
    var details by remember(pair) { mutableStateOf<Pair<Int, Long>?>(null) }
    var error by remember { mutableStateOf(false) }
    var busy by remember(pair) { mutableStateOf(false) }
    var stale by remember(pair) { mutableStateOf(false) }
    fun perform(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                check(pair == peer.pairId)
                action()
                statuses = withContext(Dispatchers.IO) { (1..4).map { grants.status(pair, it) } }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
            finally { busy = false }
        }
    }
    fun openReview(kind: Int, index: Int) = perform {
        val next = withContext(Dispatchers.IO) { grants.review(pair, kind, index) }
        check(pair == peer.pairId)
        stale = false
        review = next
        confirm = if (next == null) 0 else kind
    }
    LaunchedEffect(pair) {
        while (isActive) {
            try { statuses = withContext(Dispatchers.IO) { (1..4).map { grants.status(pair, it) } } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true; break }
            delay(3000)
        }
    }
    SettingsGroup(stringResource(R.string.lib_title), items = labels.mapIndexed { index, label ->
        @Composable {
            val kind = index + 1
            val status = statuses[index]
            val toggle = {
                perform {
                    details = if (status == 0) withContext(Dispatchers.IO) { grants.preview(kind) } else null
                    review = null
                    confirm = kind
                }
            }
            LibraryCategoryRow(kind, label, icons[index], status, busy, toggle) { openReview(kind, 0) }
        }
    })
    if (error) {
        AlertDialog(
            onDismissRequest = { error = false },
            title = { Text(stringResource(R.string.lib_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.peer_storage)) },
            confirmButton = {
                TextButton(onClick = { error = false }) { Text(stringResource(R.string.provider_close)) }
            },
        )
        return
    }
    if (confirm == 0) return
    val kind = confirm
    val current = review
    val size = details
    fun close() { confirm = 0; review = null; stale = false }
    if (current != null) {
        key(current) {
            LibraryReviewDialog(
                current, kind, labels[kind - 1], peer.audience, busy, stale,
                onDismiss = { close() },
                onPage = { openReview(kind, it) },
                onSave = { option, name ->
                    perform {
                        val saved = withContext(Dispatchers.IO) {
                            check(pair == peer.pairId)
                            grants.resolve(pair, kind, current, option.ref, name)
                        }
                        if (saved) close() else {
                            review = withContext(Dispatchers.IO) { grants.review(pair, kind, current.index) }
                            if (review == null) close() else stale = true
                        }
                    }
                },
            )
        }
        return
    }
    val title = if (size != null) R.string.lib_grant_title else R.string.lib_stop_title
    val action = if (size != null) R.string.lib_sync else R.string.peer_stop
    AlertDialog(
        onDismissRequest = { close() },
        title = { Text(stringResource(title, labels[kind - 1]), fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (size != null) {
                    Text(stringResource(R.string.lib_grant, peer.audience, size.first, size.second))
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.lib_auto_resume))
                } else Text(stringResource(R.string.lib_stop))
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                close()
                perform {
                    withContext(Dispatchers.IO) {
                        check(pair == peer.pairId)
                        grants.set(pair, kind, size != null)
                    }
                }
            }) {
                if (action == R.string.peer_stop) Text(stringResource(action), color = MaterialTheme.colorScheme.error)
                else Text(stringResource(action))
            }
        },
        dismissButton = {
            TextButton(onClick = { close() }) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
internal fun LibraryCategoryRow(
    kind: Int, label: String, icon: ImageVector, status: Int, busy: Boolean,
    toggle: () -> Unit, onReview: () -> Unit,
) {
    Column {
        SettingsItem(
            modifier = Modifier.clickable(enabled = !busy) {
                if (status == 3) onReview() else toggle()
            },
            leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) },
            headlineContent = { Text(label) },
            supportingContent = { Text(stringResource(when (status) {
                1 -> R.string.lib_wait
                2 -> R.string.lib_active
                3 -> R.string.lib_needs_review
                4 -> R.string.peer_storage
                else -> R.string.lib_local
            })) },
            trailingContent = { Switch(status != 0, { toggle() }, enabled = !busy, modifier = Modifier.testTag("Library$kind")) },
            bottomPadding = if (status == 3) 0.dp else null,
        )
        if (status == 3) {
            FilledTonalButton(
                onClick = onReview, enabled = !busy,
                modifier = Modifier.padding(start = 56.dp, end = 16.dp, bottom = 12.dp).testTag("ReviewLibrary$kind"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(stringResource(R.string.lib_review_action))
                Spacer(Modifier.width(8.dp))
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(18.dp))
            }
        }
    }
}
