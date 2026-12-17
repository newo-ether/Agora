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
class PeerInteropTest {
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
            while (!file.isFile) delay(50)
            file.readText()
        }
        runBlocking {
            // The product scanner rejects loopback addresses. This lab never leaves the host.
            val encoded = receive("invitation").removePrefix("agora-pair-v1.")
            val fields = unpack(Base64.getUrlDecoder().decode(encoded))
            val invite = Invitation(fields, "127.0.0.1", fields[4] as Long)
            val enrolled = Socket().use { raw ->
                PeerTransport.enroll(raw, invite) { send("comparison", it) }
            }
            val profile = PhoneProfile.load(enrolled.serialize())
            val pair = profile.pair
            send("pair", pair)
            val root = receive("root")
            RoomRunner("peer", pair).use { room ->
                val applied = mutableMapOf<String, String>()
                suspend fun round(expectAccepted: Boolean = true) {
                    Socket().use { raw ->
                        PeerTransport.connect(raw, profile.host, bytes(profile.desktop[2]), profile.keys).use { tls ->
                            val protocol = PeerProtocol(profile, tls.inputStream, tls.outputStream, room.incoming,
                                cached = { room.store.exportRoot(pair, it) },
                                canReceiveFull = { room.store.canReceiveFull(pair, it) })
                            protocol.authenticateSession()
                            val allowed: suspend (String) -> Boolean = { room.store.shared(pair).containsValue(it) }
                            check(protocol.sendRoots(room.store.shared(pair).values, { room.store.exportRoot(pair, it) }, allowed) == expectAccepted)
                            check(protocol.receiveChats({ room.store.apply(pair, it) }, applied, allowed))
                        }
                    }
                }
                round()
                check(room.snapshot(root).messages.size == 2)
                room.append("same input", "phone branch", root)
                room.reopen()
                send("offline", "ok")
                receive("reconnect")
                round()
                val merged = room.snapshot(root)
                check(merged.runs.size == 3 && merged.messages.size == 6)
                check(merged.messages.count { it.text == "same input" } == 2)
                check(merged.messages.any { it.text == "desktop branch" })
                send("digest", hash(merged.payload()).hex())
                applied.clear()
                room.reopen()
                round()
                room.verify(root, merged)
                send("replayed", "ok")
                receive("reverse")
                val another = room.append("手机发起的会话", "second answer")
                round()
                send("phone-root", another)
                val tree = receive("tree")
                val expected = ByteArray(833311) { (it % 251).toByte() }
                room.incoming.mkdirs()
                val partial = File(room.incoming, hash(expected).hex() + ".part")
                partial.writeBytes(expected.copyOf(530000).also { it[270000] = 42 })
                round()
                val rich = room.snapshot(tree)
                check(rich.full && rich.messages.size == 4)
                check(rich.messages.any { it.detail?.contains("toolResult") == true })
                check(File(rich.blobs.single().path).readBytes().contentEquals(expected))
                check(!partial.exists())
                room.reopen()
                room.append("new input", "after first delivery", tree)
                val media = room.mediaFixture()
                round()
                send("files", media)
                receive("verified")
                applied.clear()
                round()
                check(room.snapshot(tree).messages.size == 6)
                send("repeat-tree", "ok")
                receive("upgrade")
                val original = room.store.shared(pair).entries.single { it.value == root }.key
                check(room.store.share(pair, original, full = true) == root)
                round(expectAccepted = false)
                send("blocked", "ok")
                receive("approved")
                round()
                send("upgraded", "ok")
                receive("added")
                round()
                check(room.snapshot(root).messages.any { it.text == "continuous test" })
                send("continuous", "ok")
                check(receive("done") == "ok")
            }
        }
    }
}
