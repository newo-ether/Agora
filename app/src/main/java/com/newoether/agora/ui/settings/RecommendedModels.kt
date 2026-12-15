package com.newoether.agora.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColor
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.GgufSource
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
    onReady: (RecommendedGguf, DownloadedGguf) -> Unit,
    actions: @Composable RowScope.() -> Unit,
    floatingActionButton: @Composable () -> Unit,
    editor: @Composable (openRecommendations: () -> Unit) -> Unit,
) {
    var browsing by remember(imports) { mutableStateOf(false) }
    BackHandler(enabled = browsing && LocalDestinationActive.current) { browsing = false }
    GuardedAnimatedContent(targetState = browsing, forward = browsing) { child ->
        if (child) {
            SettingsSecondaryPane {
                RecommendedModelsPage(imports, embedding, onBack = { browsing = false }) { model, files ->
                    browsing = false
                    onReady(model, files)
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
    onReady: (RecommendedGguf, DownloadedGguf) -> Unit,
) {
    val context = LocalContext.current
    var active by remember(imports) { mutableStateOf<RecommendedGguf?>(null) }
    var source by rememberSaveable { mutableStateOf(GgufSource.HUGGING_FACE) }
    val downloads = remember(context, embedding) {
        val directory = File(context.noBackupFilesDir, "gguf-downloads")
        recommendedGgufs.filter { it.embedding == embedding }.map { GgufDownload(directory, it) }
    }
    CollapsingSettingsScaffold(title = stringResource(R.string.gguf_recommended), onBack = onBack) {
        SettingsGroup(
            title = stringResource(R.string.speech_general),
            items = listOf({
                SpeechDropdownItem(
                    title = stringResource(R.string.speech_download_source),
                    description = stringResource(R.string.gguf_source_desc),
                    icon = Icons.Rounded.Public,
                    selectedLabel = source.label,
                    options = GgufSource.entries.map { it.host to it.label },
                    selectedKey = source.host,
                    onSelect = { host -> source = GgufSource.entries.first { it.host == host } },
                )
            }),
        )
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
                        source = source,
                        onStart = { if (active == null) active = model },
                        onStop = { if (active == model) active = null },
                        onReady = { files -> onReady(model, files) },
                    )
                }
            },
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
    onReady: (DownloadedGguf) -> Unit,
    source: GgufSource = GgufSource.HUGGING_FACE,
) {
    val context = LocalContext.current
    val model = download.model
    val scope = rememberCoroutineScope()
    var bytes by remember(download) { mutableLongStateOf(0) }
    var error by remember(download) { mutableIntStateOf(0) }
    var loaded by remember(download) { mutableStateOf(false) }
    val projector = download.projector
    var withVision by rememberSaveable(model.sha256) { mutableStateOf(false) }
    var projectorStarted by remember(download) { mutableStateOf(false) }
    val total = model.size + if (withVision) projector?.model?.size ?: 0L else 0L
    val currentReady by rememberUpdatedState(onReady)
    val currentStop by rememberUpdatedState(onStop)
    val visible = LocalDestinationActive.current

    // The outgoing page can still be composed while sliding away. Stop before it can claim a file.
    LaunchedEffect(download, running, visible) {
        if (!visible) return@LaunchedEffect
        if (!running) {
            val extra = projector?.partialSize() ?: 0L
            projectorStarted = extra > 0
            if (projectorStarted) withVision = true
            bytes = download.partialSize() + extra
            loaded = true
            return@LaunchedEffect
        }
        error = 0
        try {
            // Capture one source for the pair. Switching hosts applies on the next start or resume.
            download.fetchSelection(withVision, source) { bytes = it }
            ensureActive()
            val file = download.claimSelection(context.filesDir, imports, withVision)
            if (file != null) {
                currentReady(file)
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
    val verifying = running && bytes >= total
    val canAct = loaded && visible && (available || running) && !verifying
    val action = stringResource(when {
        running -> R.string.pause
        bytes > 0 -> R.string.gguf_resume
        error != 0 -> R.string.retry
        else -> R.string.speech_model_download
    })
    val toggle = if (running) onStop else onStart
    Column(
        modifier = Modifier.fillMaxWidth().clickable(enabled = canAct, onClickLabel = action, onClick = toggle),
    ) {
        SettingsItem(
            bottomPadding = if (projector == null) 16.dp else 0.dp,
            headlineContent = { Text(model.title) },
            leadingContent = { Icon(LocalModelIcon, null, tint = MaterialTheme.colorScheme.primary) },
            supportingContent = {
                val size = if (verifying) stringResource(R.string.gguf_verifying)
                    else if (running || bytes > 0) "${formatSize(bytes)} / ${formatSize(total)}"
                    else formatSize(total)
                Text("${model.quantization} · $size")
                if (error != 0) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!running && bytes > 0) {
                        IconButton(enabled = canAct, onClick = {
                            loaded = false
                            scope.launch {
                                projector?.discard()
                                download.discard()
                                projectorStarted = false
                                bytes = download.partialSize()
                                error = 0
                                loaded = true
                            }
                        }) { Icon(Icons.Rounded.Close, stringResource(R.string.cancel)) }
                    }
                    // The card owns the press and ripple, including touches on the download icon.
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        Crossfade(targetState = running, animationSpec = tween(250), label = "gguf-download") { busy ->
                            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                                when {
                                    busy && (bytes == 0L || verifying) ->
                                        MotionAwareCircularProgressIndicator(Modifier.fillMaxSize(), strokeWidth = 2.dp)
                                    busy -> MotionAwareCircularProgressIndicator(
                                        progress = { (bytes.toFloat() / total).coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxSize(), strokeWidth = 2.dp,
                                    )
                                    else -> Icon(
                                        if (bytes > 0) Icons.Rounded.PlayArrow else Icons.Rounded.Download,
                                        action,
                                        tint = if (canAct) LocalContentColor.current
                                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                                    )
                                }
                                if (busy && !verifying) Icon(Icons.Rounded.Pause, action, Modifier.size(14.dp))
                            }
                        }
                    }
                }
            },
        )
        if (projector != null) {
            VisionDownloadChip(
                selected = withVision,
                size = formatSize(projector.model.size),
                enabled = loaded && available && visible && !running && !projectorStarted,
                onClick = { withVision = !withVision },
                modifier = Modifier.padding(start = 56.dp, end = 16.dp, bottom = 8.dp),
            )
        }
    }
}

@Composable
internal fun VisionDownloadChip(
    selected: Boolean,
    size: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val selection = updateTransition(selected, label = "vision-selection")
    val fill by selection.animateColor({ tween(220) }, label = "fill") {
        if (it) colors.primaryContainer else colors.primaryContainer.copy(alpha = 0f)
    }
    val content by selection.animateColor({ tween(220) }, label = "content") {
        if (it) colors.onPrimaryContainer else colors.onSurfaceVariant
    }
    val outline by selection.animateColor({ tween(220) }, label = "outline") {
        colors.outline.copy(alpha = if (it) 0f else 1f)
    }
    FilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = CircleShape,
        border = BorderStroke(1.dp, if (enabled) outline else outline.copy(alpha = outline.alpha * 0.38f)),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = fill,
            selectedContainerColor = fill,
            labelColor = content,
            selectedLabelColor = content,
            iconColor = content,
            selectedLeadingIconColor = content,
        ),
        leadingIcon = {
            Crossfade(targetState = selected, animationSpec = tween(220), label = "vision-check") { checked ->
                Icon(
                    if (checked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize),
                )
            }
        },
        label = { Text(stringResource(R.string.gguf_vision, size)) },
    )
}
