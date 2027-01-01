package com.newoether.agora.ui.chat

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SnackbarGeometryTest {
    @Test fun transientPlacementOutsideTheWindowCannotPublishANegativeAnchor() {
        assertEquals(0f, drawerSnackbarAnchor(900, 1140f, 3f))
        assertEquals(0f, drawerSnackbarAnchor(0, 280f, 2f))
        assertEquals(80f, drawerSnackbarAnchor(900, 660f, 3f))
        assertEquals(450f, drawerSnackbarAnchor(900, -30f, 2f))
        assertEquals(0f, drawerSnackbarAnchor(900, Float.NaN, 3f))
    }

    @Test fun drawerInterpolationKeepsItsEndpointsAndNormalChatInsets() {
        fun anchor(t: Float, expanded: Boolean = false, top: Float = 80f) =
            chatSnackbarAnchor(t, expanded, 120.dp, top, 16.dp)
        assertEquals(116.dp, anchor(0f))
        assertEquals(90.dp, anchor(.5f, expanded = true))
        assertEquals(100.dp, anchor(.75f))
        assertEquals(80.dp, anchor(1.05f))
        assertEquals(60.dp, anchor(.75f, top = -80f))
        assertEquals(0.dp, anchor(1f, top = -80f))
    }

    @Test fun invalidOrReversingInsetsCannotReachComposePadding() {
        for (inset in listOf((-12).dp, Dp.Unspecified, Dp.Infinity, 0.dp, 64.dp)) {
            for (progress in listOf(0f, .75f, 1f, Float.NaN, .6f, 0f)) {
                val target = chatSnackbarAnchor(progress, false, inset, inset.value, inset)
                assertTrue(target.value.isFinite() && target.value >= 0f)
            }
            val frame = inset.safeSnackbarInset() + 2.dp
            assertEquals(if (inset == 64.dp) 66.dp else 2.dp, frame)
            Modifier.padding(bottom = frame)
        }
    }
}
