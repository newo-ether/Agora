package com.newoether.agora.sync

import org.junit.Assert.*
import org.junit.Test

class PeerInventoryTest {
    private fun key(i: Int) = i.toString(16).padStart(64, '0')

    @Test
    fun reachesTailWithBlockedRootsAndBrokenSessions() {
        val inventory = PeerInventory()
        val keys = (0..262).map(::key).reversed()
        assertTrue(inventory.page(emptyList()).none())
        assertEquals(key(0), inventory.page(keys).first())
        assertEquals((1..128).map(::key), inventory.page(keys).toList())
        assertEquals((129..256).map(::key), inventory.page(keys).toList())
        assertEquals((257..262).map(::key), inventory.page(keys).take(6).toList())
        assertEquals(listOf(key(0), key(17)), inventory.page(listOf(key(17), key(0))).toList())
        assertEquals(listOf(key(20), key(1)), inventory.page(listOf(key(1), key(20))).toList())
    }

    @Test
    fun rejectsDuplicateAndOversizeInventory() {
        val seen = mutableSetOf<String>()
        PeerInventory.accept(seen, key(0))
        assertThrows(IllegalArgumentException::class.java) { PeerInventory.accept(seen, key(0)) }
        for (i in 1..127) PeerInventory.accept(seen, key(i))
        assertThrows(IllegalArgumentException::class.java) { PeerInventory.accept(seen, key(128)) }
    }
}
