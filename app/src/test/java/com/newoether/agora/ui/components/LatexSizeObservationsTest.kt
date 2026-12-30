package com.newoether.agora.ui.components

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LatexSizeObservationsTest {
    @Test fun oneCompletionOnlyInvalidatesItsOwnReadingAndKeepsStyleSeparate() {
        val cache = LatexSizeObservations()
        val inline = LatexRenderKey("x", 20f, 0, false)
        val display = inline.copy(display = true)
        val inlineReads = mutableSetOf<Any>()
        val displayReads = mutableSetOf<Any>()
        val writes = mutableSetOf<Any>()
        Snapshot.observe({ inlineReads += it }, null) { assertNull(cache.read(inline)) }
        Snapshot.observe({ displayReads += it }, null) { assertNull(cache.read(display)) }
        Snapshot.observe(null, { writes += it }) { cache.publish(inline, Size(30f, 10f)) }
        assertTrue(inlineReads.intersect(writes).isNotEmpty())
        assertTrue(displayReads.intersect(writes).isEmpty())
        assertEquals(Size(30f, 10f), cache.read(inline))
        assertNull(cache.read(inline.copy(color = 1)))
        assertNull(cache.read(inline.copy(textSize = 40f)))
        assertNull(cache.read(display))
    }
}
