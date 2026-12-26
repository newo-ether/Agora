package com.newoether.agora.ui.chat.message

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Supply the host styles used by standalone VIS fragments without injecting scripts or loading a CDN. */
internal fun visualizationStyles(background: String, foreground: String): String {
    val dark = background.substring(1, 3).toInt(16) < 128
    val palette = if (dark) "#8bd4ff,#ffb397,#ace3bc,#cdb9ff,#ffe089,#f999bd"
        else "#00658b,#b24215,#187346,#7043b3,#846000,#af2866"
    val series = palette.split(',').mapIndexed { i, color -> "--viz-series-${i + 1}:$color;" }.joinToString("")
    return """
        <style>
        :root{color-scheme:${if (dark) "dark" else "light"};--background:$background;--foreground:$foreground;
        --muted-foreground:color-mix(in srgb,$foreground 70%,$background);$series
        --primary:var(--viz-series-1);--primary-foreground:$background;
        --border:color-mix(in srgb,$foreground 20%,$background);accent-color:var(--primary)}
        .viz-row{display:flex;align-items:center;flex-wrap:wrap;gap:8px}
        .btn{font:inherit;font-size:14px;border:1px solid var(--border);color:inherit;background:transparent;
        border-radius:999px;padding:8px 14px}
        .btn[aria-pressed=true],.btn-primary{background:var(--primary);color:var(--primary-foreground)}
        .text-small{font-size:13px}.text-muted{color:var(--muted-foreground)}
        .tabular-nums{font-variant-numeric:tabular-nums}.form-range{max-width:100%;vertical-align:middle}
        video,audio{max-width:100%}
        </style>
    """.trimIndent()
}

private val mediaExtensions = mapOf(
    "image/png" to "png", "image/jpeg" to "jpg", "image/gif" to "gif", "image/webp" to "webp",
    "audio/mpeg" to "mp3", "audio/mp4" to "m4a", "audio/wav" to "wav", "audio/ogg" to "ogg",
    "video/mp4" to "mp4", "video/webm" to "webm",
)

internal class VisualizationAsset(val name: String, val mime: String, private val encoded: String) {
    fun bytes(): ByteArray = Base64.getDecoder().decode(encoded)
}

/** Only literal, embedded data in the bounded authenticated document. Never resolve a URL or local path. */
internal fun visualizationAssets(source: String): List<VisualizationAsset> {
    val items = linkedMapOf<String, VisualizationAsset>()
    rewritePreviewSources(source, setOf("video", "audio", "img", "source")) { url ->
        if (items.size < HtmlPreviewDocument.MAX_IMAGES && url.startsWith("data:", true) && url !in items) {
            val header = url.substringBefore(',', "").lowercase()
            val mime = header.removePrefix("data:").removeSuffix(";base64")
            val extension = mediaExtensions[mime]
            if (extension != null && header.endsWith(";base64") && url.length > header.length + 1) {
                val name = "visualize-${items.size + 1}.$extension"
                items[url] = VisualizationAsset(name, mime, url.substring(header.length + 1))
            }
        }
        null
    }
    return items.values.toList()
}

@Composable
internal fun rememberVisualizationExport(onFailure: () -> Unit): (VisualizationAsset) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<VisualizationAsset?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val asset = pending
        pending = null
        val uri = result.data?.data
        if (result.resultCode == android.app.Activity.RESULT_OK && asset != null && uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val bytes = asset.bytes()
                    checkNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(bytes) }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { onFailure() }
        }
    }
    return { asset ->
        pending = asset
        try {
            save.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = asset.mime
                putExtra(Intent.EXTRA_TITLE, asset.name)
            })
        } catch (_: android.content.ActivityNotFoundException) {
            pending = null
            onFailure()
        }
    }
}
