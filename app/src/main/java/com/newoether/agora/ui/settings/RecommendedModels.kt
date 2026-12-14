package com.newoether.agora.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.RecommendedGguf
import com.newoether.agora.data.recommendedGgufs
import com.newoether.agora.speech.formatSize
import com.newoether.agora.ui.components.LocalDestinationActive
import com.newoether.agora.ui.icons.LocalModelIcon
import com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator
import java.io.File
import kotlinx.coroutines.*

// Keep the editor draft and its file ownership above the child-page transition.
@Composable
internal fun ModelEditorScaffold(
    title: String,
    onBack: () -> Unit,
    imports: LocalChatModelImports,
    embedding: Boolean = false,
    onReady: (RecommendedGguf, String) -> Unit,
    actions: @Composable RowScope.() -> Unit,
    floatingActionButton: @Composable () -> Unit,
    editor: @Composable (openRecommendations: () -> Unit) -> Unit,
) {
    var browsing by remember(imports) { mutableStateOf(false) }
    BackHandler(enabled = browsing && LocalDestinationActive.current) { browsing = false }
    GuardedAnimatedContent(targetState = browsing, forward = browsing) { child ->
        if (child) {
            SettingsSecondaryPane {
                RecommendedModelsPage(imports, embedding, onBack = { browsing = false }) { model, path ->
                    browsing = false
                    onReady(model, path)
                }
            }
        } else {
            CollapsingSettingsScaffold(
                title = title, onBack = onBack, actions = actions, floatingActionButton = floatingActionButton,
            ) { editor { browsing = true } }
        }
    }
}

@Composable
internal fun RecommendedModelsEntry(embedding: Boolean = false, enabled: Boolean, onClick: () -> Unit) {
    SettingsItem(
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
        headlineContent = { Text(stringResource(R.string.gguf_recommended)) },
        supportingContent = { Text(stringResource(if (embedding) R.string.gguf_search else R.string.gguf_chat)) },
        leadingContent = { Icon(Icons.Rounded.Download, null, tint = MaterialTheme.colorScheme.primary) },
    )
}

@Composable
internal fun RecommendedModelsPage(
    imports: LocalChatModelImports,
    embedding: Boolean,
    onBack: () -> Unit,
    onReady: (RecommendedGguf, String) -> Unit,
) {
    val context = LocalContext.current
    var active by remember(imports) { mutableStateOf<RecommendedGguf?>(null) }
    val downloads = remember(context, embedding) {
        val directory = File(context.noBackupFilesDir, "gguf-downloads")
        recommendedGgufs.filter { it.embedding == embedding }.map { GgufDownload(directory, it) }
    }
    CollapsingSettingsScaffold(title = stringResource(R.string.gguf_recommended), onBack = onBack) {
        SettingsGroup(
            title = stringResource(if (embedding) R.string.gguf_search else R.string.gguf_chat),
            items = downloads.map { download ->
                @Composable {
                    val model = download.model
                    RecommendedDownloadRow(
                        download = download,
                        imports = imports,
                        running = active == model,
                        available = active == null,
                        onStart = { if (active == null) active = model },
                        onStop = { if (active == model) active = null },
                        onReady = { path -> onReady(model, path) },
                    )
                }
            },
        )
        Text(
            stringResource(if (embedding) R.string.gguf_embedding_note else R.string.gguf_text_note) +
                " " + stringResource(R.string.speech_download_source_desc),
            modifier = Modifier.padding(horizontal = 16.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun RecommendedDownloadRow(
    download: GgufDownload,
    imports: LocalChatModelImports,
    running: Boolean,
    available: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onReady: (String) -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val model = download.model
    val scope = rememberCoroutineScope()
    var bytes by remember(download) { mutableLongStateOf(0) }
    var error by remember(download) { mutableIntStateOf(0) }
    var loaded by remember(download) { mutableStateOf(false) }
    val currentReady by rememberUpdatedState(onReady)
    val currentStop by rememberUpdatedState(onStop)
    val visible = LocalDestinationActive.current

    // The outgoing page can still be composed while sliding away. Stop before it can claim a file.
    LaunchedEffect(download, running, visible) {
        if (!visible) return@LaunchedEffect
        if (!running) {
            bytes = download.partialSize()
            loaded = true
            return@LaunchedEffect
        }
        error = 0
        try {
            download.fetch { bytes = it }
            ensureActive()
            val file = download.claim(context.filesDir, imports)
            if (file != null) {
                currentReady(file.absolutePath)
                return@LaunchedEffect
            }
            error = R.string.gguf_failed
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            ensureActive()
            error = when (failure) {
                is GgufSpaceException -> R.string.gguf_space
                is GgufIntegrityException -> R.string.gguf_integrity
                else -> R.string.gguf_failed
            }
        }
        currentStop()
    }
    val verifying = running && bytes >= model.size
    val canAct = loaded && visible && (available || running) && !verifying
    val action = stringResource(when {
        running -> R.string.pause
        bytes > 0 -> R.string.gguf_resume
        error != 0 -> R.string.retry
        else -> R.string.speech_model_download
    })
    val toggle = if (running) onStop else onStart
    SettingsItem(
        modifier = Modifier.clickable(enabled = canAct, onClickLabel = action, onClick = toggle),
        headlineContent = { Text(model.title) },
        leadingContent = { Icon(LocalModelIcon, null, tint = MaterialTheme.colorScheme.primary) },
        supportingContent = {
            val size = if (verifying) stringResource(R.string.gguf_verifying)
                else if (running || bytes > 0) "${formatSize(bytes)} / ${formatSize(model.size)}"
                else formatSize(model.size)
            Text("${model.quantization} · $size")
            Text(
                "${model.repo} · ${model.license}",
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.clickable { uriHandler.openUri("https://huggingface.co/${model.repo}/tree/${model.revision}") },
            )
            if (error != 0) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!running && bytes > 0) {
                    IconButton(enabled = canAct, onClick = {
                        loaded = false
                        scope.launch {
                            download.discard()
                            bytes = download.partialSize()
                            error = 0
                            loaded = true
                        }
                    }) { Icon(Icons.Rounded.Close, stringResource(R.string.cancel)) }
                }
                IconButton(enabled = canAct, onClick = toggle) {
                    Crossfade(targetState = running, animationSpec = tween(250), label = "gguf-download") { busy ->
                        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                            when {
                                busy && (bytes == 0L || verifying) ->
                                    MotionAwareCircularProgressIndicator(Modifier.fillMaxSize(), strokeWidth = 2.dp)
                                busy -> MotionAwareCircularProgressIndicator(
                                    progress = { (bytes.toFloat() / model.size).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxSize(), strokeWidth = 2.dp,
                                )
                                else -> Icon(if (bytes > 0) Icons.Rounded.PlayArrow else Icons.Rounded.Download, action)
                            }
                            if (busy && !verifying) Icon(Icons.Rounded.Pause, action, Modifier.size(14.dp))
                        }
                    }
                }
            }
        },
    )
}
