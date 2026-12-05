package com.newoether.agora.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSyncTombstonesTest {
    @Test
    fun namesAreStableHexOnlyAndPathSafe() {
        val name = ChatSyncTombstones.fileName("a/b../c")
        assertEquals("612f622e2e2f63.json", name)
        assertTrue(name.removeSuffix(".json").all { it in "0123456789abcdef" })
        assertNotEquals(name, ChatSyncTombstones.fileName("nested/file"))
        assertEquals(name, ChatSyncTombstones.fileName("a/b../c"))
    }
}
