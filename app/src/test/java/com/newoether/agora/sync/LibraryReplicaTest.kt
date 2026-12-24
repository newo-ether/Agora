package com.newoether.agora.sync

import com.newoether.agora.model.sync.LibraryReplica
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibraryReplicaTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun designCasesBothOrdersReplayAndResolution() {
        val text = checkNotNull(javaClass.getResourceAsStream("/sync-library-cases.json")).bufferedReader().use { it.readText() }
        val fields = listOf("life", "title", "template", "name", "description", "body")
        val cases = Json.parseToJsonElement(text).jsonObject.getValue("cases").jsonArray
        assertEquals(10, cases.size)
        for (item in cases) {
            val c = item.jsonObject
            fun record(key: String) = c.getValue(key).takeUnless { it == JsonNull }?.jsonObject?.entries
                ?.associate { fields.indexOf(it.key) to it.value.jsonPrimitive.content }
            val initial = checkNotNull(record("A1"))
            val base = LibraryReplica().write(0, initial, "A1")
            val a = base.write(0, record("A2")?.let { initial + it }, "A2")
            val b = base.write(1, record("B1")?.let { initial + it }, "B1")
            val merged = a.join(b)
            assertEquals(listOf(2L, 1L), merged.clock)
            assertEquals(merged, b.join(a).join(base).join(b))
            assertEquals(merged, merged.join(merged))
            for ((field, expected) in c.getValue("expectedFields").jsonObject) {
                assertEquals(expected.jsonArray.map { it.jsonPrimitive.content },
                    merged.fields.getValue(fields.indexOf(field)).map { (if (it.actor == 0) "A" else "B") + it.counter })
            }
            val resolved = merged.write(1, initial, "B2", true)
            assertEquals(resolved, resolved.join(a).join(b))
        }
    }

    private class Owner : LibraryOwner {
        var body = "one"
        var reads = 0
        var blocked = false
        override fun isolate(kind: Int, names: Set<String>) { blocked = names.isNotEmpty() }
        override suspend fun items(kind: Int) = listOf(LibraryItem("active", body) {
            reads++
            mapOf(5 to body.toByteArray())
        })
        override suspend fun publish(kind: Int, key: String, before: NativeLibrary?, after: NativeLibrary?) {
            check(body == before!!.getValue(5).decodeToString())
            body = after!!.getValue(5).decodeToString()
        }
    }

    @Test fun incrementalAckClearConflictAndRestart() = runBlocking {
        val owner = Owner()
        val codec = LibraryCodec(temp.newFolder(), listOf(1, nonce(), 4, nonce(), nonce()), 4)
        val journal = LibraryJournal(codec, 0, owner)
        journal.scan()
        val first = journal.page().single()
        val rev = journal.revision(first)
        journal.scan()
        assertEquals(1, owner.reads)
        owner.body = "two"
        journal.scan()
        journal.ack(activeId, rev)
        val next = journal.page().single()
        journal.ack(activeId, journal.revision(next))
        val opened = LibraryJournal(codec, 0, owner)
        assertTrue(opened.page().isEmpty())
        val lost = next.state.values(5).single()
        assertTrue(codec.file(lost).delete())
        assertEquals(activeId, opened.repairRequests().single().hex())
        journal.reoffer(opened.repairRequests())
        assertEquals(next.id, journal.page().single().id)
        assertEquals(lost, codec.put(1, owner.body.toByteArray()))
        assertTrue(opened.repairRequests().isEmpty())
        val body = mapOf(5 to codec.put(1, "remote".toByteArray()))
        val remote = first.state.write(1, body, codec.life(body))
        val review = opened.receive(activeId, remote)
        assertTrue(owner.blocked)
        val versions = opened.describe(review, 0, 1).options
        assertEquals(listOf(LibrarySource.LOCAL, LibrarySource.PEER), versions.map { it.source })
        assertEquals(listOf("two", "remote"), versions.map { it.fields[LibraryField.CONTENT] })
        val restart = LibraryJournal(codec, 0, owner)
        restart.resolve(restart.reviews().single(), codec.life(body))
        assertFalse(owner.blocked)
        assertEquals("remote", owner.body)
        assertTrue(runCatching { restart.resolve(review, codec.life(body)) }.isFailure)
        owner.body = ""
        restart.scan()
        assertTrue(restart.page().isEmpty())
        val clear = restart.reviews().single()
        assertTrue(restart.describe(clear, 0, 1).options.last().clear)
        restart.resolve(clear, restart.choices(clear).last())
        assertEquals("", owner.body)
        assertEquals(0, restart.page().single().phase)
    }

    @Test fun consentIsBilateralAndRetirementInvalidatesOldJournal() = runBlocking {
        val a = LibraryGrants(temp.newFolder(), Owner())
        val b = LibraryGrants(temp.newFolder(), Owner())
        val pair = nonce().hex()
        a.set(pair, 4, true)
        assertTrue(a.agree(pair, 0, a.controls(pair), b.controls(pair)).isEmpty())
        b.set(pair, 4, true)
        val local = a.controls(pair)
        val other = b.controls(pair)
        assertTrue(a.agree(pair, 0, local, other).isEmpty())
        assertTrue(b.agree(pair, 1, other, local).isEmpty())
        val j = a.agree(pair, 0, a.controls(pair), b.controls(pair)).single()
        a.guarded(j) { j.scan() }
        a.set(pair, 4, false)
        a.set(pair, 4, true)
        assertTrue(runCatching { a.guarded(j) { j.scan() } }.isFailure)
        assertTrue(b.agree(pair, 1, b.controls(pair), a.controls(pair)).isEmpty())
        assertEquals(1, b.status(pair, 4))
        assertNull(b.controls(pair)[3][1])
    }

    @Test fun peerWithdrawalDuringHandshakeKeepsOneStableProposalAcrossRestart() = runBlocking {
        val directory = temp.newFolder()
        var a = LibraryGrants(directory, Owner())
        val b = LibraryGrants(temp.newFolder(), Owner())
        val pair = nonce().hex()
        a.set(pair, 4, true)
        b.set(pair, 4, true)
        val original = a.controls(pair)
        assertTrue(a.agree(pair, 0, original, b.controls(pair)).isEmpty())
        b.set(pair, 4, false)
        assertTrue(a.agree(pair, 0, a.controls(pair), b.controls(pair)).isEmpty())
        val pending = a.controls(pair)
        assertFalse(bytes(original[3][0]).contentEquals(bytes(pending[3][0])))
        assertNull(pending[3][1])
        a = LibraryGrants(directory, Owner())
        repeat(5) {
            assertTrue(a.agree(pair, 0, a.controls(pair), b.controls(pair)).isEmpty())
            assertArrayEquals(pack(pending), pack(a.controls(pair)))
            assertEquals(1, a.status(pair, 4))
            assertEquals(0, b.status(pair, 4))
        }
        b.set(pair, 4, true)
        val right = b.controls(pair)
        assertTrue(a.agree(pair, 0, pending, right).isEmpty())
        assertTrue(b.agree(pair, 1, right, pending).isEmpty())
        a.agree(pair, 0, a.controls(pair), b.controls(pair)).single()
        assertEquals(2, a.status(pair, 4))
        a.set(pair, 4, false)
        assertEquals(0, a.status(pair, 4))
    }

    @Test fun nameCollisionAndRestartPreserveIndependentTemplates() = runBlocking {
        val codec = LibraryCodec(temp.newFolder(), listOf(1, nonce(), 1, nonce(), nonce()), 1)
        val role = listOf(listOf(1, "prompt"))
        val title = "shared".toByteArray()
        val template = pack(listOf(listOf(listOf(0, "line\r\n")), role, role))
        val items = mutableMapOf<String, NativeLibrary>("a" to mapOf(1 to title, 2 to template))
        val owner = object : LibraryOwner {
            override suspend fun items(kind: Int) = items.map { (key, value) -> LibraryItem(key, "") { value } }
            override suspend fun publish(kind: Int, key: String, before: NativeLibrary?, after: NativeLibrary?) {
                check(before == null && key !in items)
                items[key] = checkNotNull(after)
            }
        }
        val journal = LibraryJournal(codec, 0, owner)
        journal.scan()
        val rec = mapOf(1 to codec.put(1, title), 2 to codec.put(2, template))
        val state = LibraryReplica().write(1, rec, codec.life(rec))
        val id = nonce().hex()
        val pending = journal.receive(id, state)
        assertEquals(2, pending.phase)
        assertEquals(1, items.size)
        val fresh = LibraryJournal(codec, 0, owner)
        val options = fresh.describe(pending, 0, 1).options
        assertTrue(options.last().deleted)
        assertEquals("line\r\n", options.first().fields[LibraryField.SYSTEM])
        assertEquals("{{prompt}}", options.first().fields[LibraryField.USER])
        assertEquals("shared", options.first().name)
        fresh.resolve(fresh.reviews().single(), codec.life(rec), "shared 2")
        fresh.receive(id, state)
        assertEquals(setOf("shared", "shared 2"), items.values.map { it.getValue(1).decodeToString() }.toSet())
        assertTrue(runCatching { codec.decode(nonce().hex(), codec.state(id, state)) }.isFailure)
    }

    @Test fun invalidNamesAndWrappersRejected() {
        for (name in listOf("../x.md", "NUL.md", "a.md ", "CON.txt.md", "a?.md", "a\\b.md", "a.MD"))
            assertTrue(runCatching { libraryName(name) }.isFailure)
        assertTrue(runCatching { libTemplate(pack(listOf(emptyList<Int>(), emptyList<Int>(), emptyList<Int>()))) }.isFailure)
    }
}
