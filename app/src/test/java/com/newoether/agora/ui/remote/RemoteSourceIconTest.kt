package com.newoether.agora.ui.remote

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import com.newoether.agora.R
import com.newoether.agora.remote.RemoteAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "en-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RemoteSourceIconTest {
    private fun icon(family: String, origin: String = "desktop") =
        remoteSourceIcon(RemoteAdapter("$family-$origin", family, origin, "connected"))

    private fun bounds(family: String, size: Int): Rect {
        val image = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val mark = requireNotNull(RuntimeEnvironment.getApplication().getDrawable(icon(family)))
        mark.setBounds(0, 0, size, size)
        mark.draw(Canvas(image))
        val result = Rect()
        for (y in 0 until size) for (x in 0 until size) {
            if (Color.alpha(image.getPixel(x, y)) >= 90) result.union(x, y, x + 1, y + 1)
        }
        image.recycle()
        return result
    }

    @Test fun agoraHasTheSameVisualScaleAsPeerMarksInBothSlots() {
        for (size in listOf(18, 80)) {
            val peers = listOf("codex", "opencode", "claude", "deepseek").map { bounds(it, size) }
            val typical = peers.map { maxOf(it.width(), it.height()) }.sorted()[1]
            val logo = bounds("agora", size)
            assertTrue("at $size, Agora $logo and peers $peers",
                minOf(logo.width(), logo.height()) >= typical * .85f)
            assertEquals(size / 2f, logo.exactCenterX(), 1f)
            assertEquals(size / 2f, logo.exactCenterY(), 1f)
        }
    }

    @Test fun bothAntigravitySourcesUseTheSameProductSymbol() {
        val mark = icon("antigravity")
        assertNotEquals(R.drawable.provider_google, mark)
        assertEquals(mark, icon("antigravity", "cli"))
        assertTrue(bounds("antigravity", 18).width() >= 15)
    }
}
