package com.newoether.agora.sync

import android.app.Application
import java.io.File
import java.net.Socket
import java.util.Base64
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
class ReopenBenchTest {
    private class Meter(val stream: java.io.OutputStream) : java.io.OutputStream() {
        var bytes = 0L
        var frames = 0
        override fun write(value: Int) { stream.write(value); bytes++ }
        override fun write(b: ByteArray, off: Int, len: Int) { stream.write(b, off, len); bytes += len }
        override fun flush() { stream.flush(); frames++ }
    }

    @Test
    fun exchange() {
        val dir = System.getenv("AGORA_REOPEN_LAB")
        assumeTrue(!dir.isNullOrBlank())
        val lab = File(requireNotNull(dir))
        val step = File(lab, "step").readText().trim()
        val seed = step == "seed"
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

            val saved = File(lab, "phone.profile")
            if (seed) {
                val fields = unpack(Base64.getUrlDecoder().decode(receive("invitation").removePrefix("agora-pair-v1.")))
                val invite = Invitation(fields, "127.0.0.1", fields[4] as Long)
                val enrolled = Socket().use { raw -> PeerTransport.enroll(raw, invite) { send("comparison", it) } }
                saved.writeBytes(enrolled.serialize())
                send("pair", enrolled.pair)
            }
            val count = receive("ready-$step").toInt()
            val start = System.nanoTime()
            val profile = PhoneProfile.load(saved.readBytes())
            val pair = profile.pair
            RoomRunner("bench", pair, lab).use { room ->
                val roots = room.store.shared(pair).values
                check(roots.size == if (seed) 0 else count)
                val opened = System.nanoTime()
                var exports = 0
                val projected = mutableSetOf<String>()
                fun track(key: String) { exports++; projected.add(key) }
                var applies = 0
                var received = 0
                var sent = 0
                Socket().use { raw ->
                    PeerTransport.connect(raw, profile.host, bytes(profile.desktop[2]), profile.keys).use { tls ->
                        val output = Meter(tls.outputStream)
                        val input = object : java.io.FilterInputStream(tls.inputStream) {
                            var size = 0L
                            override fun read() = super.read().also { if (it >= 0) size++ }
                            override fun read(b: ByteArray, off: Int, len: Int) =
                                super.read(b, off, len).also { if (it > 0) size += it }
                        }
                        val access: suspend (String) -> Boolean = { room.store.isShared(pair, it) }
                        val inventory = PeerInventory()
                        val protocol = PeerProtocol(profile, input, output, room.incoming,
                            cached = { track(it); room.store.exportRoot(pair, it, true) },
                            canReceiveFull = { room.store.canReceiveFull(pair, it) },
                            generationActive = { room.store.generationActive(pair, it) },
                            inventory = inventory,
                            proofs = ReopenProof(room.proofs, pair),
                            offer = { key, known -> track(key); room.store.exportOffer(pair, key, known) },
                            progress = { _, status ->
                                if (status == "Received") received++
                                if (status == "Synced") sent++
                            })
                        protocol.authenticateSession()
                        val connected = System.nanoTime()
                        val life = room.lifecycle
                        val controls = PeerLifeProtocol(profile, input, output)
                        check(controls.send(PeerLifeDelivery(), life.export(pair), life.reopening(pair)))
                        controls.receive({ key, state -> life.apply(pair, key, state) }, {})
                        val metadata = System.nanoTime()
                        check(protocol.sendRoots(roots, { track(it); room.store.exportRoot(pair, it, true) }, access))
                        check(protocol.receiveChats({
                            applies++
                            room.store.apply(pair, it, allowPendingMedia = true)
                        }, inventory.receipts, access))
                        val end = System.nanoTime()
                        check(sent == roots.size && received == count) { "sent=$sent received=$received" }
                        check(room.store.shared(pair).size == count)
                        if (step == "changed") {
                            val target = roots.min()
                            check(projected == setOf(target) && applies == 1)
                            check(room.snapshot(target).messages.any { it.text == "offline change" })
                        } else if (step.toIntOrNull() != null) {
                            check(projected.isEmpty() && applies == 0)
                        }
                        fun ms(delta: Long) = delta / 1_000_000
                        send("result-$step", "roots=$count openMs=" + ms(opened-start) +
                            " tlsMs=" + ms(connected-opened) + " lifecycleMs=" + ms(metadata-connected) +
                            " chatsMs=" + ms(end-metadata) + " totalMs=" + ms(end-start) +
                            " txFrames=" + output.frames + " bytes=" + (input.size + output.bytes) +
                            " phoneProjections=$exports applies=$applies projectedRoots=${projected.size} sent=$sent received=$received")
                    }
                }
            }
        }
    }
}
