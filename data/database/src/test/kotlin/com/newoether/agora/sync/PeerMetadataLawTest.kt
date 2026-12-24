package com.newoether.agora.sync

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class PeerMetadataLawTest {
    private val root = "0".repeat(64)
    private val first = "1".repeat(64)
    private val second = "2".repeat(64)

    private fun state(d: Long, a: Long, title: String, pin: Boolean, manual: Boolean = true) =
        PeerMetadata(root, PeerTitle(d, a, manual, title), PeerPin(d, a, pin), 0, false, emptyList(), emptyList())

    @Test fun supersededSiblingCannotWinAfterConcurrentMerge() {
        val x = state(1, 0, "Alpha", false)
        val y = state(0, 1, "Beta", true)
        val z = state(2, 0, "Gamma", true)
        val merged = PeerMetadata.decode(x.merge(y).encode()).merge(z)
        assertEquals(x.merge(y.merge(z)), merged)
        assertEquals("Beta", merged.title!!.value)
        assertEquals("Gamma", merged.title.other)
        assertTrue(merged.pin!!.value)
        assertEquals(merged, merged.merge(x))
        val resolved = merged.copy(title = PeerTitle(2, 2, true, "Beta"))
        assertEquals(resolved, resolved.merge(merged))
        assertEquals(resolved.title, resolved.merge(x).merge(z).title)
    }

    @Test fun desktopFrontierWithExplicitNullDefaults() {
        val desktop = """
            {"root":"$root",
             "title":{"d":1,"a":1,"manual":true,"value":"Alpha","other":"Beta","candidates":[
                {"d":0,"a":1,"manual":true,"value":"Beta","other":null},
                {"d":1,"a":0,"manual":true,"value":"Alpha","other":null}]},
             "pin":{"d":1,"a":1,"value":false,"candidates":[{"d":0,"a":1,"value":true},{"d":1,"a":0,"value":false}]},
             "deleted":0,"purged":false,"seen":[],"removed":[]}
        """.trimIndent()
        assertEquals(state(1, 0, "Alpha", false).merge(state(0, 1, "Beta", true)), PeerMetadata.decode(desktop))
    }

    @Test fun lawsForManualGeneratedLegacyRemovalAndDeletionStates() {
        val base = state(0, 0, "", false, false)
        val points = listOf(
            base, state(1, 0, "Alpha", false), state(0, 1, "Beta", true), state(2, 0, "Gamma", true),
            state(0, 2, "Unpin", false), state(1, 1, "Concurrent", true), state(3, 3, "Auto", false, false),
            base.copy(title = PeerTitle(1, 1, true, "B", "Z"), removed = listOf(first)),
            base.copy(removed = listOf(second)),
            PeerMetadata(root, null, null, 5, false, listOf(first, second), emptyList()),
            PeerMetadata(root, null, null, 8, true, listOf(second), emptyList()),
        )
        for (x in points) {
            assertEquals(x, x.merge(x))
            for (y in points) {
                val xy = x.merge(y)
                assertEquals(xy, y.merge(x))
                assertEquals(xy, PeerMetadata.decode(xy.encode()))
                for (z in points) assertEquals(xy.merge(z), x.merge(y.merge(z)))
            }
        }
        val rng = Random(2301)
        repeat(500) {
            val events = List(8) { i ->
                state(rng.nextLong(5), rng.nextLong(5), "title-$i", rng.nextBoolean(), rng.nextBoolean())
            }
            val joined = events.reduce(PeerMetadata::merge)
            assertEquals(joined, events.shuffled(rng).reduce(PeerMetadata::merge))
            assertEquals(joined, joined.merge(joined))
        }
    }

    @Test fun rejectNonCanonicalCandidatesAndTamperedProjection() {
        val joined = state(1, 0, "Alpha", false).merge(state(0, 1, "Beta", true))
        val title = joined.title!!
        val pin = joined.pin!!
        val titles = title.candidates!!
        val pins = pin.candidates!!
        val invalid = listOf(
            joined.copy(title = title.copy(value = "Fake")),
            joined.copy(title = title.copy(other = null)),
            joined.copy(title = title.copy(d = 2)),
            joined.copy(title = title.copy(candidates = titles.reversed())),
            joined.copy(title = title.copy(candidates = titles + titles.first())),
            joined.copy(title = title.copy(candidates = titles + TitleCandidate(0, 0, true, "Old"))),
            joined.copy(pin = pin.copy(value = true)),
            joined.copy(pin = pin.copy(a = 2)),
            joined.copy(pin = pin.copy(candidates = pins + pins.first())),
            joined.copy(pin = pin.copy(candidates = listOf(pins.first()))),
        )
        for (event in invalid) assertThrows(IllegalArgumentException::class.java) { event.valid() }
        assertThrows(IllegalArgumentException::class.java) {
            PeerMetadata.decode(joined.encode().replace("Alpha", "Zeta"))
        }
    }
}
