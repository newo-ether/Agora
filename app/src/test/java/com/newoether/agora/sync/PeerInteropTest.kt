package com.newoether.agora.sync

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.data.*
import java.io.File
import java.net.Socket
import java.util.Base64
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
// Robolectric's desktop Conscrypt 2.5.2 ignores SSLParameters.applicationProtocols.
// Use the JDK's JSSE provider to exercise the Android API 29+ ALPN path on the host.
@ConscryptMode(ConscryptMode.Mode.OFF)
class PeerInteropTest {
    @Test
    fun acknowledgedAppend() = runBlocking {
        RoomRunner("offers", "1".repeat(64)).use { room ->
            val root = room.append("hello", "中🙂".repeat(32768))
            val checkpoint = RunCheckpoint(room.incoming, root, sent = true)
            val first = checkNotNull(room.store.exportOffer(room.pair, root, emptySet()))
            val journal = RunJournal.capture(first.chat, offer = first)
            journal.confirm(checkpoint, nonce())
            room.reopen()
            room.append("next", "reply", root)
            val known = checkpoint.load()
            val offer = checkNotNull(room.store.exportOffer(room.pair, root, known.keys))
            check(offer.omitted.size == 1 && offer.chat.messages.size == 2)
            val delta = RunJournal.capture(offer.chat, known = known, offer = offer)
            check(delta.encodedCount == 1)
            val complete = RunJournal.capture(room.snapshot(root))
            check(complete.manifest().contentEquals(delta.manifest()))
            val missing = delta.missing().single()
            check(hash(complete.take(missing.hash)).hex() == missing.hash)
        }
    }

    @Test
    fun pairForkRestartAndReplay() {
        val folder = System.getenv("AGORA_SYNC_LAB_DIR")
        assumeTrue(!folder.isNullOrBlank())
        val lab = File(checkNotNull(folder))
        fun send(key: String, data: String) {
            val temp = File(lab, "$key.tmp")
            temp.writeText(data)
            check(temp.renameTo(File(lab, key)))
        }
        suspend fun receive(key: String): String = withTimeout(90000L) {
            val file = File(lab, key)
            var data: String? = null
            while (data == null) {
                // NTFS may expose a just-renamed lab marker before the writer releases its handle.
                data = try { file.readText() } catch (_: java.io.FileNotFoundException) { null }
                if (data == null) delay(50)
            }
            data
        }
        runBlocking {
            // The product scanner rejects loopback addresses. This lab never leaves the host.
            val offer = receive("invitation")
            val invite = if (System.getenv("AGORA_TEST_TAILCAT") == "1") Invitation.parse(offer) else {
                val fields = unpack(Base64.getUrlDecoder().decode(offer.removePrefix("agora-pair-v1.")))
                Invitation(fields, "127.0.0.1", fields[4] as Long)
            }
            val enrolled = Socket().use { raw ->
                PeerTransport.enroll(raw, invite) { send("comparison", it) }
            }
            val profile = PhoneProfile.load(enrolled.serialize())
            if (profile.host.startsWith("tc")) send("transport", com.newoether.agora.util.TailcatNative.path(profile.host, 39453).toString())
            val pair = profile.pair
            send("pair", pair)
            val root = receive("root")
            val app = ApplicationProvider.getApplicationContext<Application>()
            val libraryRoot = File(lab, "synthetic-phone")
            val settings = SettingsManager(app)
            val memory = MemoryManager(app)
            val skills = SkillManager(app)
            val library = LibraryGrants(libraryRoot, LibraryNative(app.filesDir, libraryRoot, settings, memory, skills))
            for (category in 1..4) library.set(pair, category, true)
            settings.systemPromptStore.publish { listOf(SystemPromptEntry(title = "paired",
                systemItems = listOf(PromptTemplateItem(type = PromptItemType.CUSTOM, value = "a\r\n中🙂\n")) +
                    listOf("memory_catalog", "skill_catalog", "active_memory", "current_model_id").map {
                        PromptTemplateItem(type = PromptItemType.PREDEFINED, value = it)
                    })) }
            memory.createFile("paired.md", "x".repeat(1048576), "one")
            memory.createFile("Z.md", "private text", "中\r\n<entry> 🙂")
            memory.updateActiveMemory("", "replace")
            RoomRunner("peer", pair).use { room ->
                val inventory = PeerInventory()
                val delivery = PeerLifeDelivery()
                val applied = inventory.receipts
                suspend fun round(outgoing: MutableSet<String>? = null, defer: String? = null, missing: String? = null, answers: AnswerTransfers? = null) {
                    Socket().use { raw ->
                        PeerTransport.connect(raw, profile.host, bytes(profile.desktop[2]), profile.keys, answers = answers != null).use { tls ->
                            val protocol = PeerProtocol(profile, tls.inputStream, tls.outputStream, room.incoming,
                                cached = { room.store.exportRoot(pair, it, allowPendingMedia = true) },
                                canReceiveFull = { defer != "sharing" && room.store.canReceiveFull(pair, it) },
                                generationActive = { defer == "busy" || room.store.generationActive(pair, it) },
                                inventory = inventory,
                                proofs = if (missing == null) ReopenProof(room.proofs, pair) else null,
                                offer = if (missing != null) null else { key, known ->
                                    room.store.exportOffer(pair, key, known)
                                },
                                progress = { key, status -> if (status == "Synced") outgoing?.remove(key) },
                            )
                            val transcript = protocol.authenticateSession(6)
                            val life = room.lifecycle
                            val controls = PeerLifeProtocol(profile, tls.inputStream, tls.outputStream)
                            val reopen = life.reopening(pair)
                            applied.keys.removeAll(reopen.toSet())
                            controls.send(delivery, life.export(pair), reopen)
                            controls.receive({ key, state ->
                                if (life.apply(pair, key, state)) applied.remove(key)
                            }, { delivery.invalidate(it) })
                            val allowed: suspend (String) -> Boolean = { room.store.isShared(pair, it) }
                            val roots = outgoing?.toList() ?: room.store.shared(pair).values
                            if (missing != null) applied[missing] = nonce().hex()
                            val sent = protocol.sendRoots(roots, { key ->
                                val tree = room.store.exportRoot(pair, key, allowPendingMedia = true)
                                if (key != missing || tree == null) tree
                                else tree.copy(blobs = tree.blobs.map { it.copy(path = "") })
                            }, allowed)
                            check(sent == (missing == null && roots.size <= PeerInventory.PAGE_SIZE))
                            if (missing != null) check(missing !in applied)
                            val received = protocol.receiveChats({
                                check(defer == null)
                                room.store.apply(pair, it, allowPendingMedia = true)
                            }, applied, allowed)
                            if (missing == null) check(received == (defer == null))
                            LibraryExchange(profile, tls.inputStream, tls.outputStream, library, transcript).exchange()
                            if (answers != null) {
                                check(tls.applicationProtocol == "agora-peer/1+media")
                                AnswerExchange(profile, tls.inputStream, tls.outputStream, room.incoming, answers).exchange()
                            }
                        }
                    }
                }
                suspend fun regrant() {
                    // Rotate grants while native copies survive. A rename belongs to the same
                    // object and is reviewed once, even though the new clocks start empty.
                    for (category in 1..4) library.set(pair, category, false)
                    skills.editFile("desktop.md", newName = "offline.md")
                    repeat(2) { round() }
                    for (category in 1..4) check(library.status(pair, category) == 0)
                    send("replayed", "ok")
                    receive("regrant")
                    for (category in 1..4) library.set(pair, category, true)
                    repeat(4) { round() }
                    check(settings.systemPromptStore.snapshot().count { it.title == "paired" } == 1)
                    check(library.review(pair, 1) == null && library.review(pair, 3) == null)
                    check(library.review(pair, 4) == null)
                    val review = checkNotNull(library.review(pair, 2))
                    check(review.count == 1)
                    val renamed = review.options.single { it.name == "offline.md" }
                    check(review.options.any { it.name == "desktop.md" })
                    check(library.resolve(pair, 2, review, renamed.ref))
                    repeat(2) { round() }
                    check(skills.listFiles().map { it.name }.toSet() == setOf("offline.md", "A.md"))
                    check(library.review(pair, 2) == null)
                    send("regranted", "ok")
                    receive("desktop-stopped")
                    repeat(2) { round() }
                    for (category in 1..4) check(library.status(pair, category) == 1)
                    send("phone-waiting", "ok")
                    receive("desktop-enabled")
                    repeat(3) { round() }
                    for (category in 1..4) check(library.status(pair, category) == 2)
                    send("both-active", "ok")
                }
                for (reason in listOf("sharing", "busy")) {
                    round(defer = reason)
                    check(root !in applied)
                    send(reason, "deferred")
                    receive("$reason-checked")
                }
                round()
                check(room.snapshot(root).messages.size == 2)
                // Metadata precedes history on the wire. A new root can acknowledge it on the next round.
                round()
                check(room.snapshot(root).messages.size == 2)
                room.append("same input", "phone branch", root)
                room.reopen()
                check(skills.readFile("desktop.md") == "tool\r\n中")
                // Damage only a synthetic acknowledged blob. The native skill and its revision stay intact.
                val skillHash = hash("tool\r\n中".toByteArray()).hex()
                val lost = libraryRoot.walkTopDown().single { it.name == skillHash && it.parentFile?.name == "blobs" }
                check(lost.delete())
                memory.editFile("paired.md", newName = "renamed.md")
                send("offline", "ok")
                receive("reconnect")
                round()
                check(memory.readFile("renamed.md") == "changed")
                check(hash(lost.readBytes()).hex() == skillHash)
                val merged = room.snapshot(root)
                check(merged.runs.size == 3 && merged.messages.size == 6)
                check(merged.messages.count { it.text == "same input" } == 2)
                check(merged.messages.any { it.text == "desktop branch" })
                val prompt = settings.systemPromptStore.snapshot().single { it.title == "paired" }
                val projection = PredefinedVariables.compile(prompt.resolvedSystemItems, mapOf(
                    "memory_catalog" to memory.catalog(), "skill_catalog" to skills.catalog(),
                    "active_memory" to memory.getActiveMemory(), "current_model_id" to "model"))
                send("cache-check", projection)
                send("digest", hash(merged.payload()).hex())
                applied.clear()
                room.reopen()
                round()
                room.verify(root, merged)
                regrant()
                receive("reverse")
                suspend fun verifyResponseMedia(): Pair<String, String> {
                    val clip = "/home/agora/clip.mp4"
                    val attached = File(app.filesDir, "sandbox-home/attachments/demo/user.mp4")
                    attached.parentFile!!.mkdirs()
                    attached.writeBytes(ByteArray(310001) { (it % 197).toByte() })
                    val uri = kotlinx.serialization.json.Json.encodeToString("file://${attached.path}")
                    val meta = """{"items":[{"type":"video","file_name":"user.mp4","file_size":310001,
                        "originalUri":$uri,"storage":"local_sandbox_runtime",
                        "sandbox_path":"/home/agora/attachments/demo/user.mp4"}]}"""
                    val another = room.append("手机发起的会话", "second answer ![clip]($clip)", attachment = meta)
                    room.addFamily(another)
                    round()
                    val answers = room.answerFiles()
                    val phoneMessage = room.snapshot(another).messages.single { it.text.startsWith("second answer") }
                    val bytes = ByteArray(833311) { (it % 239).toByte() }
                    val video = File(app.cacheDir, "markdown-video/clip.mp4")
                    video.parentFile!!.mkdirs()
                    video.writeBytes(bytes)
                    answers.publish(room.answerId(another, phoneMessage.id), clip, 3, 0, video)
                    val slot = AnswerTransfers.slot(3, 0, clip)
                    checkNotNull(com.newoether.agora.ui.chat.message.answerOccurrence(phoneMessage.text, slot, 3))
                    checkNotNull(answers.offer(pair, another, phoneMessage.id, slot, 3))
                    check(answers.offer(pair, another, phoneMessage.id, AnswerTransfers.slot(3, 0, "/wrong.mp4"), 3) == null)
                    val user = room.snapshot(another).messages.single { it.text == "手机发起的会话" }
                    val userSlot = AnswerTransfers.slot(3, 0, "user-video")
                    checkNotNull(answers.offer(pair, another, user.id, userSlot, 3))
                    check(answers.offer(pair, another, user.id, userSlot, 2) == null)
                    check(answers.offer(pair, another, user.id, AnswerTransfers.slot(3, 1, "user-video"), 3) == null)
                    send("phone-root", another)
                    val tree = receive("tree")
                    val expected = ByteArray(833311) { (it % 251).toByte() }
                    room.incoming.mkdirs()
                    val partial = File(room.incoming, hash(expected).hex() + ".part")
                    partial.writeBytes(expected.copyOf(530000).also { it[270000] = 42 })
                    val remote = room.snapshot(root).messages.single { it.text.startsWith("First answer") }
                    val picture = async(kotlinx.coroutines.Dispatchers.IO) {
                        answers.pull(room.answerId(root, remote.id), "shell://Local%20Windows/D:/pixel.png", 1, 0)
                    }
                    withTimeout(5000) { while (answers.page().isEmpty()) delay(10) }
                    round(answers = answers)
                    check(checkNotNull(picture.await()).readBytes().contentEquals(Base64.getDecoder().decode(receive("pixel"))))
                    val rich = room.snapshot(tree)
                    check(rich.full && rich.messages.size == 4)
                    check(rich.messages.any { it.detail?.contains("toolResult") == true })
                    check(rich.messages.any { it.detail?.contains("/private/trace/demo") == true })
                    check(rich.messages.any { it.detail?.contains("Desktop fixture") == true })
                    check(File(rich.blobs.single().path).readBytes().contentEquals(expected))
                    check(!partial.exists())
                    return another to tree
                }
                val (another, tree) = verifyResponseMedia()
                room.reopen()
                room.append("new input", "after first delivery", tree)
                val media = room.mediaFixture()
                round(missing = media)
                send("pending-file", media)
                receive("pending-checked")
                room.reopen()
                room.append("while file pending", "second turn", media)
                round(missing = media)
                send("pending-growth", "ok")
                receive("pending-growth-checked")
                room.reopen()
                round()
                send("files", media)
                receive("verified")
                applied.clear()
                round()
                check(room.snapshot(tree).messages.size == 6)
                send("repeat-tree", "ok")
                check(room.store.full(pair).containsValue(root))
                receive("added")
                round()
                check(room.snapshot(root).messages.any { it.text == "continuous test" })
                send("continuous", "ok")

                val before = room.store.shared(pair).values.toSet()
                val desktop = receive("desktop-pages").lines()
                check(desktop.size == 129)
                val phone = (0..128).map { room.append("phone page $it", "answer") }
                val pending = phone.toMutableSet()
                round(pending)
                check(pending.size == 1)
                round(pending)
                check(pending.isEmpty())
                // The desktop also offers newly received roots, so it may need three pages.
                round(pending)
                round(pending)
                val grants = room.store.shared(pair)
                check(grants.size == before.size + 258)
                check(grants.values.toSet() == before + desktop + phone)
                val last = checkNotNull(room.store.exportRoot(pair, desktop.last()))
                check(last.messages.any { it.text == "desktop page 128" })
                send("phone-pages", phone.joinToString("\n"))
                receive("metadata")
                repeat(3) { round(mutableSetOf()) }
                check(room.lifecycle.list(pair).single { it.root == root }.title == "Managed title")
                room.evictDelivered(another)
                room.reopen()
                check(another !in room.store.shared(pair).values)
                room.lifecycle.act(pair, another, "reopen")
                round(mutableSetOf())
                val family = room.snapshot(another)
                check(family.messages.any { it.text.startsWith("second answer") })
                check(family.messages.count { it.text == "private worker history" } == 1)
                check(family.members.single { it.parent == another }.plan.contains("child goal"))
                check(family.members.single { it.id == another }.plan.contains("phone task"))
                check(family.snapshots.values.single().contains("clearGoal"))
                // The root accepts metadata only after the requested history has been committed.
                round(mutableSetOf())
                room.append("offline after delete", "recoverable reply", root)
                send("offline-edit", "ok")
                receive("deleted")
                round(mutableSetOf())
                room.reopen()
                val records = room.lifecycle.list(pair)
                check(records.any { it.root == root && it.deleted > 0 })
                check(records.any { it.recovery })
                check(root !in room.store.shared(pair).values)
                send("trashed", "ok")
                val restored = receive("restored")
                check(restored != root)
                repeat(2) { round(mutableSetOf()) }
                check(restored in room.store.shared(pair).values)
                check(root !in room.store.shared(pair).values)
                send("restored-ok", "ok")
                receive("purge")
                round(mutableSetOf())
                val afterPurge = room.lifecycle.list(pair)
                check(afterPurge.any { it.root == root && it.purged })
                check(afterPurge.any { it.recovery })
                check(restored in room.store.shared(pair).values)
                send("purge-ok", "ok")
                val retained = room.store.shared(pair).entries.single { it.value == restored }.key
                val count = room.store.shared(pair).size
                val next = receive("desktop-renewal")
                check(next != restored)
                round(mutableSetOf())
                room.reopen()
                check(room.store.shared(pair).getValue(retained) == next)
                check(room.store.shared(pair).size == count)
                room.lifecycle.setChatSync(pair, retained, false)
                check(room.store.exportRoot(pair, next) == null)
                check(room.lifecycle.setChatSync(pair, retained, true) == next)
                room.store.unshare(pair, retained)
                val reverse = room.lifecycle.setChatSync(pair, retained, true)
                round(mutableSetOf(reverse))
                send("phone-renewal", reverse)
                val large = receive("large-root")
                round(mutableSetOf())
                room.reopen()
                val history = room.snapshot(large)
                check(history.runs.size == 128 && history.messages.size == 256)
                check(history.messages.count { it.text.length == 1024 * 1024 &&
                    it.detail == """{"thoughts":"exact"}""" } == 128)
                room.append("after restart", "small delta", large)
                round(mutableSetOf(large))
                send("large-reply", "ok")
                check(receive("done") == "ok")
                check(room.store.shared(pair).getValue(retained) == reverse)
                room.store.forget(pair, clearLocalTrash = true)
                room.reopen()
                check(room.store.share("b".repeat(64), retained) == receive("relink"))
            }
        }
    }
}
