package com.newoether.agora.util

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import androidx.annotation.RequiresApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toIntSize
import kotlin.math.ceil

internal class ChatBlurRegion(viewport: IntSize, maxBlur: Float, fade: Float) {
    // Leave room below the visible band for the reconstruction filters.
    val height = minOf(viewport.height, ceil(fade + 4f * maxBlur).toInt())
    val top = IntSize(viewport.width, height)
    val half = IntSize((top.width + 1) / 2, (height + 1) / 2)
    val quarter = IntSize((top.width + 3) / 4, (height + 3) / 4)
}

private fun DrawScope.fit(layer: GraphicsLayer) {
    scale(size.width / layer.size.width, size.height / layer.size.height, Offset.Zero) {
        drawLayer(layer)
    }
}

// The incoming layer contributes w * premultiplied RGBA with Plus. Attenuate the
// previous layer by (1 - w), including transparent gaps between glyphs.
private fun outgoingMask(maxBlur: Float, fade: Float, start: Float, end: Float): Brush =
    Brush.verticalGradient(
        colors = listOf(Color.Black, Color.Transparent),
        startY = fade * (1f - end / maxBlur),
        endY = fade * (1f - start / maxBlur),
    )

private const val SHARP_START = 0.5f
private const val SHARP_END = 2f
private const val COARSE_START = 2f
private const val COARSE_END = 5f

@RequiresApi(33)
internal fun Modifier.chatTopBlur(maxBlur: Float, fade: Float): Modifier {
    // Keep compiled programs across viewport changes (IME, split screen, rotation).
    val filters = ChatBlurFilters(maxBlur)
    return drawWithCache {
        val viewport = size.toIntSize()
        if (viewport.width < 4 || viewport.height < 4) return@drawWithCache onDrawWithContent { drawContent() }
        val region = ChatBlurRegion(viewport, maxBlur, fade)
        val halfFade = fade * region.half.height / region.height
        val quarterFade = fade * region.quarter.height / region.height
        val sharpMask = outgoingMask(maxBlur, fade, SHARP_START, SHARP_END)
        val fineMask = outgoingMask(maxBlur, halfFade, COARSE_START, COARSE_END)
        val band = Size(size.width, minOf(fade, size.height))
        // A display list only. Record the list once at its real size so that scrolling,
        // draw modifiers and LazyColumn coordinates stay identical in the two uses.
        val source = obtainGraphicsLayer()
        val top = obtainGraphicsLayer().apply {
            compositingStrategy = CompositingStrategy.Offscreen
            clip = true
        }
        val half = obtainGraphicsLayer().apply {
            renderEffect = filters.down(region.half).asComposeRenderEffect()
        }
        val quarter = obtainGraphicsLayer().apply {
            renderEffect = filters.coarse(region.quarter, quarterFade).asComposeRenderEffect()
            blendMode = BlendMode.Plus
        }
        val restored = obtainGraphicsLayer().apply {
            renderEffect = filters.restore(region.half, halfFade).asComposeRenderEffect()
            blendMode = BlendMode.Plus
        }
        onDrawWithContent {
            if (!drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
                drawContent()
                return@onDrawWithContent
            }
            source.record(size = viewport) { this@onDrawWithContent.drawContent() }
            top.record(size = region.top) { drawLayer(source) }
            half.record(size = region.half) { fit(top) }
            quarter.record(size = region.quarter) { fit(half) }
            restored.record(size = region.half) {
                drawLayer(half)
                drawRect(fineMask, blendMode = BlendMode.DstOut)
                fit(quarter)
            }
            // Reuse the rasterized top. Only replay the rest of the display list below it.
            drawLayer(top)
            if (region.height < viewport.height) {
                clipRect(top = region.height.toFloat()) { drawLayer(source) }
            }
            drawRect(sharpMask, size = band, blendMode = BlendMode.DstOut)
            scale(size.width / region.half.width, region.height.toFloat() / region.half.height, Offset.Zero) {
                drawLayer(restored)
            }
        }
    }
}

@RequiresApi(33)
internal class ChatBlurFilters(private val maxBlur: Float) {
    private val downsample = RuntimeShader(KAWASE_DOWN)
    private val prefilter = RuntimeShader(KAWASE_PREFILTER)
    private val coarse = RuntimeShader(KAWASE_COARSE)
    private val restore = RuntimeShader(KAWASE_RESTORE)

    fun down(size: IntSize): RenderEffect = downsample.bind(size)

    fun coarse(size: IntSize, fade: Float): RenderEffect = RenderEffect.createChainEffect(
        coarse.bind(size, fade), prefilter.bind(size, fade),
    )

    fun restore(size: IntSize, fade: Float): RenderEffect = restore.bind(size, fade)

    private fun RuntimeShader.bind(size: IntSize, fade: Float? = null): RenderEffect {
        setFloatUniform("extent", size.width.toFloat(), size.height.toFloat())
        if (fade != null) setFloatUniform("params", maxBlur, fade)
        return RenderEffect.createRuntimeShaderEffect(this, "content")
    }
}

private const val INPUT = """
    uniform shader content;
    uniform float2 extent;
    half4 tap(float2 p) {
        return content.eval(clamp(p, float2(0.5), extent - 0.5));
    }
"""

// Center-weighted diagonal filter after reducing the original to half resolution.
private const val KAWASE_DOWN = INPUT + """
    half4 main(float2 p) {
        float2 d = float2(1.0, 1.0);
        float2 e = float2(1.0, -1.0);
        return (tap(p) * 4.0 + tap(p+d) + tap(p-d) + tap(p+e) + tap(p-e)) * 0.125;
    }
"""

private const val UP = INPUT + """
    uniform float2 params;
    half4 reconstruct(float2 p, float r) {
        float2 x = float2(r, 0.0);
        float2 y = float2(0.0, r);
        half4 axes = tap(p+2.0*x) + tap(p-2.0*x) + tap(p+2.0*y) + tap(p-2.0*y);
        half4 corners = tap(p+x+y) + tap(p+x-y) + tap(p-x+y) + tap(p-x-y);
        return (axes + 2.0 * corners) / 12.0;
    }
    float strength(float y) {
        return params.x * saturate(1.0 - y / params.y);
    }
"""

// Split the spread over two quarter-resolution rings and a half-resolution
// reconstruction. A single large spacing leaves periodic text strokes visible.
private const val KAWASE_PREFILTER = UP + """
    half4 main(float2 p) {
        return reconstruct(p, strength(p.y) * 0.070);
    }
"""

private val KAWASE_COARSE = UP + """
    half4 main(float2 p) {
        float s = strength(p.y);
        float w = saturate((s - $COARSE_START) / ($COARSE_END - $COARSE_START));
        if (w <= 0.0) return half4(0.0);
        return reconstruct(p, s * 0.138) * w;
    }
"""

private val KAWASE_RESTORE = UP + """
    half4 main(float2 p) {
        float s = strength(p.y);
        float w = saturate((s - $SHARP_START) / ($SHARP_END - $SHARP_START));
        if (w <= 0.0) return half4(0.0);
        return reconstruct(p, s * 0.264) * w;
    }
"""
