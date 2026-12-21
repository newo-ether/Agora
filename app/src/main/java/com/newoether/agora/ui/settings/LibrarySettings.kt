package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
    val deleteText = stringResource(R.string.lib_remove)
    val clearText = stringResource(R.string.lib_clear)
    val labels = listOf(R.string.export_category_system_prompts, R.string.skills_title,
        R.string.memory_saved_title, R.string.memory_active_title).map { stringResource(it) }
    var statuses by remember(pair) { mutableStateOf(List(4) { 0 }) }
    var confirm by remember(pair) { mutableIntStateOf(0) }
    var review by remember(pair) { mutableStateOf<LibraryReview?>(null) }
    var details by remember(pair) { mutableStateOf<Pair<Int, Long>?>(null) }
    var error by remember { mutableStateOf(false) }
    var name by remember(pair) { mutableStateOf("") }
    var pick by remember(pair) { mutableStateOf<String?>(null) }
    fun perform(action: suspend () -> Unit) {
        scope.launch {
            try {
                check(pair == peer.pairId)
                action()
                statuses = withContext(Dispatchers.IO) { (1..4).map { grants.status(pair, it) } }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
        }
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
            SettingsItem(
                modifier = Modifier.clickable {
                    if (status == 3) perform {
                        review = withContext(Dispatchers.IO) { checkNotNull(grants.review(pair, kind, deleteText, clearText)) }
                        confirm = kind
                    } else toggle()
                },
                headlineContent = { Text(label) },
                supportingContent = { Text(stringResource(when (status) {
                    1 -> R.string.lib_wait
                    2 -> R.string.lib_active
                    3 -> R.string.lib_review
                    4 -> R.string.peer_storage
                    else -> R.string.lib_local
                })) },
                trailingContent = { Switch(status != 0, { toggle() }) },
            )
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
    fun close() { confirm = 0; name = ""; pick = null; review = null }
    val title = when {
        current != null -> R.string.lib_review_title
        size != null -> R.string.lib_grant_title
        else -> R.string.lib_stop_title
    }
    val action = when {
        current != null -> R.string.save
        size != null -> R.string.lib_sync
        else -> R.string.peer_stop
    }
    AlertDialog(
        onDismissRequest = { close() },
        title = { Text(stringResource(title, labels[kind - 1]), fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (current != null) {
                    Text(stringResource(R.string.lib_review))
                    if (kind in 1..3) OutlinedTextField(name, { name = it }, singleLine = true,
                        label = { Text(stringResource(if (kind == 1) R.string.lib_new_title else R.string.lib_new_file)) })
                    current.options.entries.forEachIndexed { index, (key, value) ->
                        TextButton(onClick = { pick = key }) {
                            Text((if (pick == key) "✓ " else "") + (index + 1) + " · " + value)
                        }
                    }
                } else if (size != null) Text(stringResource(R.string.lib_grant, peer.audience.orEmpty(), size.first, size.second))
                else Text(stringResource(R.string.lib_stop))
            }
        },
        confirmButton = {
            TextButton(enabled = current == null || pick != null, onClick = {
                val choice = pick
                val rename = name
                close()
                perform {
                    withContext(Dispatchers.IO) {
                        check(pair == peer.pairId)
                        if (current != null) grants.resolve(pair, kind, current, checkNotNull(choice), rename)
                        else grants.set(pair, kind, size != null)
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
