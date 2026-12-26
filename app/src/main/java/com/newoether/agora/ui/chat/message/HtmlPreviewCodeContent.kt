package com.newoether.agora.ui.chat.message

import com.newoether.agora.ui.common.LocalSnackbarMessage
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.newoether.agora.R
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.DialogWindowEdgeToEdge
import com.newoether.agora.ui.components.DialogWindowNoSystemDim

/** Uses the ordinary code header and source leaf; only the body gains a browser alternative. */
@Composable
internal fun HtmlPreviewCodeContent(
    code: String,
    language: String?,
    eligible: Boolean,
    searching: Boolean,
    headerTitle: String? = null,
    onReload: (() -> Unit)? = null,
    visualization: HtmlPreviewDocument? = null,
    source: @Composable () -> Unit,
) {
    if (!eligible) {
        ChatCodeBlockHeader(language = language, code = code, displayTitle = headerTitle)
        source()
        return
    }
    var preview by remember(code, language) { mutableStateOf(language.equals("html-preview", true)) }
    var fullScreen by remember(code) { mutableStateOf(false) }
    var revision by remember(code) { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    val resources = LocalResources.current
    val notify = LocalSnackbarMessage.current
    val export = rememberHtmlPreviewExport(code) {
        notify(resources.getString(R.string.html_preview_export_failed))
    }
    val showingPreview = preview && !searching
    val assets = visualization?.embeddedMedia.orEmpty()
    val saveAsset = if (assets.isEmpty()) null else rememberVisualizationExport {
        notify(resources.getString(R.string.html_preview_export_failed))
    }
    ChatCodeBlockHeader(language = language, code = code, showCopy = !showingPreview, displayTitle = headerTitle, actions = {
        ChatCodeBlockAction(
            icon = if (showingPreview) Icons.Rounded.Code else Icons.Rounded.PlayArrow,
            label = stringResource(if (showingPreview) R.string.html_preview_source else R.string.html_preview_run),
            onClick = { preview = !showingPreview },
            enabled = !searching,
            emphasized = true,
        )
        if (showingPreview) ChatCodeBlockAction(
            icon = Icons.Rounded.Fullscreen,
            label = stringResource(R.string.html_preview_fullscreen),
            onClick = { fullScreen = true },
        )
    }, trailingActions = {
        ChatCodeBlockAction(
            icon = Icons.Rounded.Download,
            label = stringResource(R.string.html_preview_save),
            onClick = { export(false) },
        )
        Box {
            ChatCodeBlockAction(
                icon = Icons.Rounded.MoreVert,
                label = stringResource(R.string.more),
                onClick = { menu = true },
            )
            AgoraDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (showingPreview) AgoraDropdownMenuItem(
                    text = { Text(stringResource(R.string.html_preview_reload)) },
                    leadingIcon = { Icon(Icons.Rounded.Refresh, null, Modifier.size(24.dp)) },
                    onClick = { menu = false; onReload?.invoke(); revision++ },
                )
                AgoraDropdownMenuItem(
                    text = { Text(stringResource(R.string.html_preview_share)) },
                    leadingIcon = { Icon(Icons.Rounded.Share, null, Modifier.size(24.dp)) },
                    onClick = { menu = false; export(true) },
                )
                if (saveAsset != null) for (asset in assets) {
                    AgoraDropdownMenuItem(
                        text = { Text(asset.name) },
                        leadingIcon = { Icon(Icons.Rounded.Download, null, Modifier.size(24.dp)) },
                        onClick = { menu = false; saveAsset(asset) },
                    )
                }
            }
        }
    })
    if (showingPreview) {
        if (!fullScreen) key(revision) { HtmlPreviewBrowser(code, Modifier.fillMaxWidth(), visualization = visualization) }
        else Box(Modifier.fillMaxWidth().height(360.dp))
    } else source()
    if (fullScreen && !searching) {
        // A focused dialog uses the existing Chat window-focus gate to suspend covered haptics.
        // This window must not inherit the message's selection registrar from another layout root.
        DisableSelection {
            Dialog(
                onDismissRequest = { fullScreen = false },
                properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
            ) {
                DialogWindowEdgeToEdge()
                DialogWindowNoSystemDim()
                Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp)) {
                        ChatCodeBlockSurface(modifier = Modifier.weight(1f)) {
                            ChatCodeBlockHeader(language = language, code = code, showCopy = false, displayTitle = headerTitle, actions = {
                                ChatCodeBlockAction(
                                    icon = Icons.Rounded.Refresh,
                                    label = stringResource(R.string.html_preview_reload),
                                    onClick = { onReload?.invoke(); revision++ },
                                )
                            }, trailingActions = {
                                ChatCodeBlockAction(
                                    icon = Icons.Rounded.Download,
                                    label = stringResource(R.string.html_preview_save),
                                    onClick = { export(false) },
                                )
                                ChatCodeBlockAction(
                                    icon = Icons.Rounded.Close,
                                    label = stringResource(R.string.provider_close),
                                    onClick = { fullScreen = false },
                                )
                            })
                            key(revision) {
                                HtmlPreviewBrowser(code, Modifier.weight(1f).fillMaxWidth(), fullScreen = true,
                                    visualization = visualization)
                            }
                        }
                    }
                }
            }
        }
    }
}
