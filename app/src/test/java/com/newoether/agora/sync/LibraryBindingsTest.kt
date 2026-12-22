package com.newoether.agora.sync

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibraryBindingsTest {
    @get:Rule val temp = TemporaryFolder()
    private val pair = nonce().hex()

    private class Owner : LibraryOwner {
        val files = mutableMapOf("handle" to "original.md")
        override suspend fun items(kind: Int) = files.map { (handle, name) ->
            LibraryItem(handle, "") {
                mapOf(3 to name.toByteArray(), 4 to byteArrayOf(), 5 to "same body".toByteArray())
            }
        }
        override suspend fun publish(kind: Int, key: String, before: NativeLibrary?, after: NativeLibrary?) {
            check(files[key] == before?.getValue(3)?.decodeToString())
            if (after == null) files.remove(key) else files[key] = after.getValue(3).decodeToString()
        }
    }

    private suspend fun activate(a: LibraryGrants, b: LibraryGrants): Pair<LibraryJournal, LibraryJournal> {
        a.set(pair, 2, true)
        b.set(pair, 2, true)
        val left = a.controls(pair)
        val right = b.controls(pair)
        a.agree(pair, 0, left, right)
        b.agree(pair, 1, right, left)
        return a.agree(pair, 0, a.controls(pair), b.controls(pair)).single() to
            b.agree(pair, 1, b.controls(pair), a.controls(pair)).single()
    }

    private suspend fun send(from: LibraryJournal, to: LibraryJournal, row: LibraryRow) {
        for (ref in from.codec.refs(row.state)) to.codec.put(ref[0].digitToInt(), from.codec.read(ref))
        to.receive(row.id, row.state)
        from.ack(row.id, from.revision(row))
    }

    @Test fun quickToggleRestartAndRenameKeepOneIdentityAndRequireFreshConsent() = runBlocking {
        val dir = temp.newFolder()
        val source = Owner()
        val target = Owner().apply { files.clear() }
        val a = LibraryGrants(dir, source)
        val b = LibraryGrants(temp.newFolder(), target)
        val (x, y) = activate(a, b)
        x.scan()
        val first = x.page().single()
        send(x, y, first)
        a.set(pair, 2, false)
        a.set(pair, 2, true)
        val left = a.controls(pair)
        val right = b.controls(pair)
        assertTrue(a.agree(pair, 0, left, right).isEmpty())
        assertTrue(b.agree(pair, 1, right, left).isEmpty())
        assertNull(a.controls(pair)[1][1])
        assertEquals(1, b.status(pair, 2))
        assertNull(b.controls(pair)[1][1])
        assertFalse(bytes(right[1][0]).contentEquals(bytes(b.controls(pair)[1][0])))
        assertTrue(runCatching { b.guarded(y) { y.scan() } }.isFailure)
        assertTrue(runCatching { a.guarded(x) { x.scan() } }.isFailure)
        source.files["handle"] = "renamed.md"
        val restarted = LibraryGrants(dir, source)
        val (u, v) = activate(restarted, b)
        assertNotEquals(x.codec.folder, u.codec.folder)
        u.scan()
        v.scan()
        val changed = u.page().single()
        val retained = v.page().single()
        assertEquals(first.id, changed.id)
        assertEquals(first.id, retained.id)
        send(u, v, changed)
        send(v, u, retained)
        val review = checkNotNull(restarted.review(pair, 2))
        assertEquals(1, review.count)
        assertFalse(restarted.resolve(pair, 2, review.copy(epoch = x.codec.folder.name), changed.base))
        assertTrue(restarted.resolve(pair, 2, review, changed.base))
        send(u, v, u.page().single())
        assertEquals(listOf("renamed.md"), target.files.values.toList())
        assertTrue(v.reviews().isEmpty())
    }

    @Test fun legacyJournalMigratesWithoutNamesAndResetDoesNotRelinkAnImportedHandle() = runBlocking {
        val dir = temp.newFolder()
        val owner = Owner()
        val folder = File(dir, pair)
        val epoch = listOf(1, pair.binary(), 2, nonce(), nonce())
        val old = LibraryJournal(LibraryCodec(File(folder, hash(pack(epoch)).hex()), epoch, 2), 0, owner)
        old.scan()
        val legacy = old.page().single()
        owner.files["handle"] = "new.md"
        owner.files["independent"] = "original.md"
        val a = LibraryGrants(dir, owner)
        val b = LibraryGrants(temp.newFolder(), Owner())
        val (current, _) = activate(a, b)
        current.scan()
        val rows = current.page().associateBy { it.key }
        assertEquals(legacy.id, rows.getValue("handle").id)
        assertNotEquals(legacy.id, rows.getValue("independent").id)
        a.invalidate(pair, 2)
        b.set(pair, 2, false)
        val (fresh, _) = activate(a, b)
        fresh.scan()
        assertEquals(2, fresh.page().size)
        assertTrue(fresh.page().none { it.id in rows.values.map { row -> row.id } })
    }
}
