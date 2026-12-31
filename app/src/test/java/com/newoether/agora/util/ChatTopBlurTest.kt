package com.newoether.agora.util

import android.app.Application
import android.graphics.Bitmap
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.media.ImageReader
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w400dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatTopBlurTest {
    @get:Rule val compose = createComposeRule()

    @Test fun regionBoundsTheFiltersAndRoundsOddExtentsUp() {
        val portrait = ChatBlurRegion(IntSize(1216, 2640), 24f, 450f)
        assertEquals(IntSize(1216, 546), portrait.top)
        assertEquals(IntSize(608, 273), portrait.half)
        assertEquals(IntSize(304, 137), portrait.quarter)
        val short = ChatBlurRegion(IntSize(745, 179), 15f, 450f)
        assertEquals(IntSize(745, 179), short.top)
        assertEquals(IntSize(373, 90), short.half)
        assertEquals(IntSize(187, 45), short.quarter)
    }

    @Test fun filteredStripesLoseContrastAndPremultipliedAlphaFadesToZero() {
        val size = IntSize(120, 150)
        val input = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        for (x in 0 until size.width) {
            for (y in 0 until size.height) {
                input.setPixel(x, y, if (x % 3 == 0) 0 else 0x80ffffff.toInt())
            }
        }
        fun filtered(effect: RenderEffect, source: Bitmap): Bitmap {
            val node = RenderNode("filter")
            node.setPosition(0, 0, size.width, size.height)
            node.setRenderEffect(effect)
            node.beginRecording().drawBitmap(source, 0f, 0f, null)
            node.endRecording()
            return readFrame(node)
        }
        val filters = ChatBlurFilters(24f)
        val down = filtered(filters.down(size), input)
        for (pass in listOf(filters.coarse(size, 120f), filters.restore(size, 120f))) {
            val output = filtered(pass, down)
            val alpha = (24..95).map { output.getPixel(it, 40) ushr 24 }
            assertTrue("Stripe contrast $alpha", alpha.max() - alpha.min() < 32)
            assertEquals(85.0, alpha.average(), 2.0)
            assertEquals(255, output.getPixel(60, 40) and 255)
            assertEquals(0, output.getPixel(60, 130))
        }
    }

    private fun readFrame(node: RenderNode): Bitmap {
        val renderer = HardwareRenderer()
        try {
            ImageReader.newInstance(node.width, node.height, PixelFormat.RGBA_8888, 1).use { reader ->
                renderer.isOpaque = false
                renderer.setSurface(reader.surface)
                renderer.setContentRoot(node)
                renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
                return reader.acquireNextImage()!!.use { image ->
                    Bitmap.createBitmap(node.width, node.height, Bitmap.Config.ARGB_8888).apply {
                        copyPixelsFromBuffer(image.planes[0].buffer)
                    }
                }
            }
        } finally {
            renderer.destroy()
        }
    }

    @Test fun composedBlurSuppressesStripesOnlyAtTheTopAndPreservesTheBottomMask() {
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            Box(Modifier.size(240.dp, 360.dp)
                .gradientBlur(8f, 0f, 40f, 96.dp)
                .drawWithContent {
                    for (x in 0 until 240 step 6) {
                        drawLine(Color.White, Offset(x + 1f, 0f), Offset(x + 1f, size.height), 2f)
                    }
                })
        }
        compose.runOnIdle {
            val node = RenderNode("chat")
            node.setPosition(0, 0, 240, 360)
            view.draw(node.beginRecording())
            node.endRecording()
            val bitmap = readFrame(node)
            fun row(y: Int) = (60..179).map { bitmap.getPixel(it, y) ushr 24 }
            val blurred = row(50)
            assertEquals(85.0, blurred.average(), 4.0)
            assertTrue("Unexpected contrast $blurred", blurred.max() - blurred.min() < 40)
            for (y in listOf(151, 181, 182, 183, 225)) {
                assertEquals(255, row(y).max())
                assertEquals(0, row(y).min())
            }
            assertEquals(124.0, row(284).max().toDouble(), 5.0)
            assertEquals(0, row(320).max())
        }
    }

    @Test fun chatHonorsEightDpAndKeepsTheSameMaskWhenDisabled() {
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            Row {
                for (radius in listOf(0f, 5f, 8f)) {
                    Box(Modifier.size(112.dp, 250.dp)
                        .gradientBlur(radius, 0f, 40f, 96.dp)
                        .drawWithContent {
                            drawRect(Color.White, Offset(56f, 0f), Size(56f, size.height))
                        })
                }
            }
        }
        compose.runOnIdle {
            val node = RenderNode("spread")
            node.setPosition(0, 0, 336, 250)
            view.draw(node.beginRecording())
            node.endRecording()
            val bitmap = readFrame(node)
            fun spread(i: Int) = (0..55).sumOf { x -> bitmap.getPixel(i * 112 + x, 12) ushr 24 }
            assertEquals(0, spread(0))
            assertTrue(spread(1) > 0)
            assertTrue("8 dp must be wider than 5 dp", spread(2) > spread(1) * 1.2f)
            for (i in 0..2) {
                assertEquals(124.0, (bitmap.getPixel(i * 112 + 80, 174) ushr 24).toDouble(), 5.0)
                assertEquals(0, bitmap.getPixel(i * 112 + 80, 210))
            }
        }
    }

    @Test fun movingComposerUpdatesTheMaskWithoutRecomposingItsContent() {
        lateinit var view: View
        val height = mutableIntStateOf(96)
        var commits = 0
        compose.setContent {
            view = LocalView.current
            Box(Modifier.size(240.dp, 360.dp)
                .gradientBlur(8f, 0f, 40f) { height.intValue.dp }
                .drawWithContent { drawRect(Color.White) }) {
                androidx.compose.runtime.SideEffect { commits++ }
            }
        }
        val baseline = compose.runOnIdle { commits }
        assertTrue(baseline > 0)
        for (cover in listOf(96, 144, 96)) {
            compose.runOnIdle { height.intValue = cover }
            compose.runOnIdle {
                val node = RenderNode("moving mask")
                node.setPosition(0, 0, 240, 360)
                view.draw(node.beginRecording())
                node.endRecording()
                val frame = readFrame(node)
                assertEquals(124.0, (frame.getPixel(120, 360 - cover + 20) ushr 24).toDouble(), 5.0)
                assertEquals(baseline, commits)
            }
        }
    }

    @Test fun changingContentIsRecordedOnceAtFullSize() {
        lateinit var view: View
        val update = mutableIntStateOf(0)
        val records = mutableListOf<Int>()
        compose.setContent {
            view = LocalView.current
            Box(Modifier.size(211.dp, 317.dp)
                .gradientBlur(8f, 0f, 40f, 96.dp)
                .drawWithContent {
                    if (drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
                        records.add(update.intValue)
                        assertTrue(size.height > size.width)
                    }
                    drawRect(if (update.intValue == 0) Color.Red else Color.Green)
                })
        }
        repeat(2) { index ->
            compose.runOnIdle {
                update.intValue = index
                records.clear()
                val node = RenderNode("chat")
                node.setPosition(0, 0, view.width, view.height)
                try {
                    view.draw(node.beginRecording())
                } finally {
                    node.endRecording()
                }
                assertEquals(listOf(index), records)
            }
        }
    }
}
