package com.newoether.agora.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenFrameStoreTest {
    @Test
    fun lateFramesAndStopsCannotPublishIntoAnotherProjection() {
        val frames = ScreenFrameStore<String>()
        val old = Any()
        val next = Any()
        frames.begin(old)
        frames.publish(old, "first", "first-preview")
        assertEquals("first", frames.read { it })
        frames.end(old)
        frames.publish(old, "late", "late-preview")
        assertNull(frames.preview.value)
        assertNull(frames.read { it })

        frames.begin(next)
        frames.publish(next, "next", "next-preview")
        frames.publish(old, "late", "late-preview")
        frames.end(old)
        frames.publish(next, "newest", null)
        assertEquals("next-preview", frames.preview.value)
        assertEquals("newest", frames.read { it })
    }

    @Test
    fun replacementDuringCompressionDropsTheOldJpeg() {
        val frames = ScreenFrameStore<String>()
        val first = Any()
        frames.begin(first)
        frames.publish(first, "pixels", "preview")
        val compressed = frames.read { bitmap ->
            frames.begin(Any())
            "jpeg-$bitmap"
        }
        assertNull(compressed)
        assertNull(frames.preview.value)
    }
}
