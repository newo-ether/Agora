package com.newoether.agora.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.model.ImageData
import com.mikepenz.markdown.model.ImageTransformer
import com.mikepenz.markdown.model.ImageWidth
import com.mikepenz.markdown.model.PlaceholderConfig
import com.newoether.agora.model.MarkdownImage
import com.newoether.agora.ui.chat.message.MarkdownImageThumbnail
import com.newoether.agora.ui.chat.message.ShellMarkdownMedia
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt

// ── Image transformer ──────────────────────────────────────────────────

internal class LatexImageTransformer(
    private val textSize: Float = 40f,
    private val color: Int = 0xFF000000.toInt(),
    private val inlineImages: Map<String, MarkdownImage> = emptyMap(),
    private val onMediaClick: (List<String>, Int) -> Unit = { _, _ -> },
    /** Native-chat loader for `shell://` images; Remote passes null and keeps its own images. */
    private val shellMedia: ShellMarkdownMedia? = null,
    internal val imageOwnerId: String? = null,
) : ImageTransformer {
    private fun messageImage(link: String): MarkdownImage? {
        fun decoded(value: String) = android.net.Uri.decode(value.removeSurrounding("<", ">"))
        return inlineImages[link] ?: inlineImages.entries.firstOrNull { decoded(it.key) == decoded(link) }?.value
    }
    private fun inlineImage(link: String): MarkdownImage? = messageImage(link) ?: shellMedia?.peek(link)

    /** True when this transformer (or the video/audio/HTML cards paired with it) renders [link]. */
    fun isSupportedImage(link: String): Boolean =
        com.newoether.agora.ui.chat.message.markdownVideoLink(link) != null ||
            com.newoether.agora.ui.chat.message.markdownAudioLink(link) != null ||
            com.newoether.agora.ui.chat.message.markdownHtmlLink(link) != null ||
            inlineImage(link) != null ||
            latexImageRequest(link) != null

    @Composable
    fun renderInlineImage(link: String, slot: String? = null): Boolean {
        val owned = messageImage(link)
        val occurrence = imageOwnerId?.let { owner -> slot?.let { "$owner:$it" } }
        val imageDownload = if (owned == null) shellMedia?.peekImageDownload(link, occurrence) else null
        val image = owned
            ?: (imageDownload as? com.newoether.agora.ui.chat.message.MarkdownImageDownload.Ready)?.image
            ?: shellMedia?.peek(link, occurrence)
            ?: return false
        if (owned == null && shellMedia != null && occurrence != null) {
            LaunchedEffect(shellMedia, link, occurrence) {
                when (imageDownload) {
                    null -> shellMedia.load(link, occurrence)
                    is com.newoether.agora.ui.chat.message.MarkdownImageDownload.Idle ->
                        shellMedia.startDownload(link, occurrence)
                    else -> Unit
                }
            }
        }
        val paths = remember(inlineImages) {
            inlineImages.values.mapNotNull { it.attachment?.path }.distinct()
        }
        // Inside an answer the picture pages with the answer's other pictures and videos.
        val entry = com.newoether.agora.ui.chat.message.rememberMarkdownMediaEntry(image.attachment?.path)
        val onDownloadClick = remember(shellMedia, link, occurrence) {
            if (shellMedia != null && occurrence != null) {
                { shellMedia.startDownload(link, occurrence) }
            } else null
        }
        Box(Modifier.padding(vertical = 8.dp).then(entry?.modifier ?: Modifier)) {
            MarkdownImageThumbnail(
                link = link,
                image = image,
                onClick = {
                    val path = image.attachment?.path ?: return@MarkdownImageThumbnail
                    if (entry != null) return@MarkdownImageThumbnail entry.open(path)
                    val index = paths.indexOf(path)
                    if (index >= 0) onMediaClick(paths, index) else onMediaClick(listOf(path), 0)
                },
                download = imageDownload,
                onDownloadClick = onDownloadClick,
            )
        }
        return true
    }

    /** Starts every parsed occurrence, including slots below the viewport, once per owner. */
    suspend fun loadParsedImages(content: String, occurrences: Map<org.intellij.markdown.ast.ASTNode, String>,
        references: com.mikepenz.markdown.model.ReferenceLinkHandler?) {
        val owner = imageOwnerId ?: return
        val media = shellMedia ?: return
        for ((node, slot) in occurrences) {
            val link = com.newoether.agora.ui.chat.message.markdownImageLink(content, node, references) ?: continue
            media.preload(link, "$owner:$slot")
        }
    }

    /**
     * The formula's size in pixels: the rendered bitmap once it exists, the placeholder estimate
     * before. Reading it in composition recomposes when the bitmap finishes. Null for other links.
     */
    fun formulaSize(link: String): Size? {
        val request = latexImageRequest(link) ?: return null
        val key = LatexRenderKey(request.latex, textSize, color, request.display)
        return LatexBitmapCache.observedSize(key)
            ?: estimateLatexPlaceholderSize(request.latex, textSize, request.display)
    }

    @Composable
    override fun transform(link: String): ImageData? {
        // Video destinations reserve their card size without joining the image snapshot store.
        if (com.newoether.agora.ui.chat.message.markdownVideoLink(link) != null) {
            val width = with(LocalDensity.current) { 160.dp.toPx() }
            val height = with(LocalDensity.current) { 90.dp.toPx() }
            val viewport = remember(width, height) {
                object : Painter() {
                    override val intrinsicSize = Size(width, height)
                    override fun DrawScope.onDraw() = Unit
                }
            }
            return ImageData(painter = viewport)
        }
        // Audio destinations reserve their player card size without joining the image snapshot store.
        if (com.newoether.agora.ui.chat.message.markdownAudioLink(link) != null) {
            val width = with(LocalDensity.current) { 300.dp.toPx() }
            val height = with(LocalDensity.current) { 80.dp.toPx() }
            val viewport = remember(width, height) {
                object : Painter() {
                    override val intrinsicSize = Size(width, height)
                    override fun DrawScope.onDraw() = Unit
                }
            }
            return ImageData(painter = viewport)
        }
        // HTML file destinations render an inline preview card without joining the image snapshot store.
        if (com.newoether.agora.ui.chat.message.markdownHtmlLink(link) != null) {
            val width = with(LocalDensity.current) { 320.dp.toPx() }
            val height = with(LocalDensity.current) { 412.dp.toPx() }
            val viewport = remember(width, height) {
                object : Painter() {
                    override val intrinsicSize = Size(width, height)
                    override fun DrawScope.onDraw() = Unit
                }
            }
            return ImageData(painter = viewport)
        }
        // Markdown measures the slot here; both image components render the shared viewport.
        if (inlineImage(link) != null) {
            val side = with(LocalDensity.current) { 300.dp.toPx() }
            val verticalSpace = with(LocalDensity.current) { 16.dp.toPx() }
            val viewport = remember(side, verticalSpace) {
                object : Painter() {
                    override val intrinsicSize = Size(side, side + verticalSpace)
                    override fun DrawScope.onDraw() = Unit
                }
            }
            // A known size promotes the image to a measured block before decoding.
            // An unspecified transparent painter leaves it in the text line, whose
            // height can be smaller than the actual thumbnail on Android.
            return ImageData(painter = viewport)
        }
        val request = remember(link) { latexImageRequest(link) } ?: return null
        val key = LatexRenderKey(request.latex, textSize, color, request.display)
        var bitmap by remember(key) { mutableStateOf(LatexBitmapCache.get(key)) }
        val fade = remember(key) { Animatable(if (bitmap != null) 1f else 0f) }
        LaunchedEffect(key) {
            val cached = LatexBitmapCache.get(key)
            if (cached != null) {
                bitmap = cached
                fade.snapTo(1f)
                return@LaunchedEffect
            }

            bitmap = null
            fade.snapTo(0f)
            val rendered = try {
                LatexBitmapCache.awaitRendered(key)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (rendered != null) {
                bitmap = rendered
                fade.snapTo(0f)
                fade.animateTo(1f, tween(durationMillis = 180))
            }
        }
        val bmp: Bitmap? = bitmap
        val density = LocalDensity.current
        val placeholderModifier = if (bmp == null) {
            val estimated = estimateLatexPlaceholderSize(request.latex, textSize, request.display)
            with(density) {
                Modifier.size(estimated.width.toDp(), estimated.height.toDp())
            }
        } else {
            Modifier
        }
        return ImageData(
            painter = remember(bmp, fade) {
                bmp?.let { FadingBitmapPainter(it.asImageBitmap(), fade.asState()) }
                    ?: ColorPainter(Color.Transparent)
            },
            contentDescription = request.latex,
            modifier = placeholderModifier,
            alignment = Alignment.CenterStart,
            contentScale = ContentScale.Fit,
        )
    }

    override fun placeholderConfig(
        link: String,
        density: Density,
        containerSize: Size,
        imageWidth: ImageWidth,
        imageSize: Size,
        imageSizeChanged: ((link: String, Size) -> Unit)?,
    ): PlaceholderConfig {
        if (com.newoether.agora.ui.chat.message.markdownVideoLink(link) != null) {
            return PlaceholderConfig(Size(160f, 90f))
        }
        if (com.newoether.agora.ui.chat.message.markdownAudioLink(link) != null) {
            val width = with(density) {
                if (containerSize.isUnspecified) 300f else containerSize.width.toDp().value.coerceIn(1f, 320f)
            }
            return PlaceholderConfig(Size(width, 80f))
        }
        if (com.newoether.agora.ui.chat.message.markdownHtmlLink(link) != null) {
            val width = with(density) {
                if (containerSize.isUnspecified) 320f else containerSize.width.toDp().value.coerceAtLeast(1f)
            }
            return PlaceholderConfig(Size(width, 412f))
        }
        if (inlineImage(link) != null) {
            val side = with(density) {
                if (containerSize.isUnspecified) 300f else containerSize.width.toDp().value.coerceIn(1f, 300f)
            }
            return PlaceholderConfig(Size(side, side + 16f))
        }
        // Unsupported links do not fall through to the library's 200x200 blank placeholder.
        val request = latexImageRequest(link) ?: return PlaceholderConfig(Size(1f, 1f))
        val key = LatexRenderKey(request.latex, textSize, color, request.display)
        val resolvedSize = if (imageSize.isUnspecified) {
            LatexBitmapCache.get(key)?.let { bmp ->
                Size(bmp.width.toFloat(), bmp.height.toFloat())
            } ?: estimateLatexPlaceholderSize(request.latex, textSize, request.display)
        } else {
            imageSize
        }
        val sizeDp = with(density) {
            Size(
                width = resolvedSize.width.toDp().value,
                height = resolvedSize.height.toDp().value,
            )
        }
        // The bitmap's transparent rows centre the formula's math axis, so centring the placeholder
        // on the text line keeps inline math level with the words around it.
        return PlaceholderConfig(size = sizeDp, verticalAlign = PlaceholderVerticalAlign.TextCenter)
    }
}

private class FadingBitmapPainter(
    private val image: ImageBitmap,
    private val alpha: State<Float>,
) : Painter() {
    override val intrinsicSize: Size
        get() = Size(image.width.toFloat(), image.height.toFloat())

    override fun DrawScope.onDraw() {
        drawImage(
            image = image,
            dstSize = IntSize(
                width = size.width.roundToInt().coerceAtLeast(1),
                height = size.height.roundToInt().coerceAtLeast(1),
            ),
            alpha = alpha.value.coerceIn(0f, 1f),
        )
    }
}
