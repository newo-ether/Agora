package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.newoether.agora.R
import com.newoether.agora.data.RecommendedGguf
import com.newoether.agora.data.recommendedGgufs
import com.newoether.agora.speech.formatSize
import com.newoether.agora.ui.components.DialogWindowEdgeToEdge
import com.newoether.agora.ui.icons.LocalModelIcon
import com.newoether.agora.ui.motion.MotionAwareModalBottomSheet
import java.io.File
import kotlinx.coroutines.*

@Composable
internal fun RecommendedModels(
    imports: LocalChatModelImports,
    embedding: Boolean = false,
    onboarding: Boolean = false,
    enabled: Boolean = true,
    onReady: (RecommendedGguf, String) -> Unit,
) {
    var expanded by remember(imports) { mutableStateOf(false) }
    val title = stringResource(R.string.gguf_recommended)
    if (onboarding) {
        FilledTonalButton(
            modifier = Modifier.fillMaxWidth(), enabled = enabled, onClick = { expanded = true },
        ) {
            Icon(Icons.Rounded.Download, null)
            Spacer(Modifier.width(8.dp))
            Text(title)
        }
    } else {
        SettingsItem(
            modifier = Modifier.clickable(enabled = enabled) { expanded = true },
            headlineContent = { Text(title) },
            supportingContent = { Text(stringResource(if (embedding) R.string.gguf_search else R.string.gguf_chat)) },
            leadingContent = { Icon(Icons.Rounded.Download, null, tint = MaterialTheme.colorScheme.primary) },
            trailingContent = { Icon(Icons.Rounded.ChevronRight, null) },
        )
    }
    if (!expanded || !enabled) return
    var selected by remember { mutableStateOf<RecommendedGguf?>(null) }
    Dialog(
        onDismissRequest = { expanded = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        DialogWindowEdgeToEdge()
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                IconButton(onClick = { expanded = false }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back))
                }
                Text(title, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(vertical = 24.dp))
                SettingsGroup(
                    title = stringResource(if (embedding) R.string.gguf_search else R.string.gguf_chat),
                    items = recommendedGgufs.filter { it.embedding == embedding }.map { model ->
                        @Composable {
                            SettingsItem(
                                modifier = Modifier.clickable { selected = model },
                                headlineContent = { Text(model.title) },
                                supportingContent = { Text(model.subtitle()) },
                                leadingContent = { Icon(LocalModelIcon, null, tint = MaterialTheme.colorScheme.primary) },
                                trailingContent = { Icon(Icons.Rounded.Download, null) },
                            )
                        }
                    },
                )
            }
        }
        selected?.let { model ->
            DownloadDetails(model, imports, onBack = { selected = null }) { path ->
                expanded = false
                onReady(model, path)
            }
        }
    }
}

private fun RecommendedGguf.subtitle() =
    "$quantization · ${formatSize(size)} · ${repo.substringBefore('/')}"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DownloadDetails(
    model: RecommendedGguf,
    imports: LocalChatModelImports,
    onBack: () -> Unit,
    onUse: (String) -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val download = remember(model) { GgufDownload(File(context.noBackupFilesDir, "gguf-downloads"), model) }
    var bytes by remember { mutableLongStateOf(0) }
    var job by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableIntStateOf(0) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(download) {
        bytes = download.partialSize()
        loaded = true
    }
    fun start() {
        if (job != null) return
        error = 0
        job = scope.launch {
            try {
                download.fetch { bytes = it }
                ensureActive()
                val file = download.claim(context.filesDir, imports)
                if (file != null) onUse(file.absolutePath) else error = R.string.gguf_failed
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ensureActive()
                error = when (failure) {
                    is GgufSpaceException -> R.string.gguf_space
                    is GgufIntegrityException -> R.string.gguf_integrity
                    else -> R.string.gguf_failed
                }
                bytes = download.partialSize()
            } finally {
                job = null
            }
        }
    }
    MotionAwareModalBottomSheet(onDismissRequest = onBack) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(model.title, style = MaterialTheme.typography.titleLarge)
            Text(model.subtitle())
            Text(stringResource(if (model.embedding) R.string.gguf_embedding_note else R.string.gguf_text_note))
            Text(
                "${model.repo} · ${model.license}",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable { uriHandler.openUri("https://huggingface.co/${model.repo}/tree/${model.revision}") },
            )
            Text(stringResource(R.string.speech_download_source_desc), style = MaterialTheme.typography.bodySmall)
            if (job != null || bytes > 0) {
                LinearProgressIndicator(progress = { bytes.toFloat() / model.size }, modifier = Modifier.fillMaxWidth())
                Text(if (bytes == model.size && job != null) stringResource(R.string.gguf_verifying)
                    else "${formatSize(bytes)} / ${formatSize(model.size)}")
            }
            if (error != 0) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    enabled = loaded,
                    onClick = {
                        val active = job
                        scope.launch {
                            loaded = false
                            active?.cancelAndJoin()
                            download.discard()
                            onBack()
                        }
                    },
                ) { Text(stringResource(R.string.cancel)) }
                if (job != null) {
                    FilledTonalButton(enabled = loaded, onClick = { job?.cancel() }) { Text(stringResource(R.string.pause)) }
                } else {
                    Button(enabled = loaded, onClick = ::start) {
                        Text(stringResource(when {
                            bytes > 0 -> R.string.gguf_resume
                            error != 0 -> R.string.retry
                            else -> R.string.speech_model_download
                        }))
                    }
                }
            }
        }
    }
}
