package com.newoether.agora.remote

import com.newoether.agora.model.RemoteFileReference
import com.newoether.agora.model.SelectedAttachment
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/** Empty isolated DesktopRuntime + native pipe + private worker + encrypted gateway, never personal sessions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class FiloBranchLiveTest {
    @Test fun subagentBranchesAndQueuedFilesRoundTripThroughTheNativeOwner() = runBlocking {
        val file = System.getenv("FILO_TEST_INTEROP_FILE")
        assumeTrue(!file.isNullOrBlank() && System.getenv("FILO_TEST_NATIVE_SOURCE") == "agora-desktop" &&
            System.getenv("FILO_TEST_NATIVE_DISPOSABLE") == "1" && System.getenv("FILO_TEST_NATIVE_BRANCHES") == "1")
        val (address, secret) = File(file!!).readLines()
        require(address.startsWith("http://127.0.0.1:"))
        val root = FiloClient(address, secret)
        root.connect()
        val info = root.adapters.orEmpty().single { it.id == "agora-desktop" }
        assertEquals(RemoteDeviceStatus.CONNECTED, info.status)
        assertEquals(true, info.capabilities.controls?.messageActions)
        val draft = root.scoped(RemoteAccessPath(info.id, nativeScopeId = info.nativeScopeId))
        require(draft.sessions().sessions.isEmpty())
        val home = File(file).parentFile
        fun uuid() = UUID.randomUUID().toString()
        suspend fun FiloClient.await(id: String, ready: (RemoteConversationPage) -> Boolean) = withTimeout(20_000) {
            var result = conversation(id)
            while (!ready(result)) {
                delay(100)
                result = conversation(id)
            }
            result
        }
        fun open(access: RemoteSessionAccess) = root.scoped(RemoteAccessPath(info.id, access.binding, access.nativeScopeId))
        fun RemoteConversationPage.grant() = requireNotNull(
            projectRemoteTopology(admitRemotePage(emptyList(), this), runtime).last().actionGrant()
        )
        val parent = draft.create("FILO_BRANCH_TEST", uuid(), settings = RemoteSettings(model = "Relay:root"))
        val main = open(requireNotNull(parent.access))
        val family = main.await(parent.id) { it.agents?.size == 1 && it.runtime?.status == "idle" }
        val id = family.agents!!.single().id
        val access = requireNotNull(draft.conversation(id).access)
        assertTrue(access.capabilities.controls?.messageActions == true)
        val child = open(access)
        val original = child.await(id) { it.runtime?.status == "idle" && it.messages.lastOrNull()?.actions != null }
        assertTrue(original.messages.last().text.startsWith("FILO_CHILD_"))
        val before = original.grant()
        assertTrue(before.regenerate && before.fork && before.delete)
        assertTrue(original.nodes.first().actions?.edit == true)
        println("child regenerate")
        val turn = child.messageAction(id, before, "regenerate", null).turnId
        val regenerated = child.await(id) { it.runtime?.status == "idle" && it.nodes.last().turnId == turn }
        val after = regenerated.grant()
        assertEquals(2, after.branchCount)
        println("select previous")
        val old = child.messageAction(id, after, "previous", null)
        assertEquals(before.messageId, old.targetMessageId)
        val back = withTimeout(15_000) { child.events(id).first { it.nodes.last().nativeId == before.messageId } }
        println("select next")
        val forward = child.messageAction(id, back.grant(), "next", null)
        assertEquals(after.messageId, forward.targetMessageId)
        val selected = child.await(id) { it.nodes.last().nativeId == after.messageId }
        println("fork selected")
        val fork = child.messageAction(id, selected.grant(), "fork", null)
        assertNotNull(fork.sessionId)
        assertTrue(draft.sessions().sessions.any { it.id == fork.sessionId && it.parentId == null })

        // The disposable provider holds only this request until both queued inputs are read.
        val queueId = requireNotNull(fork.sessionId)
        val queue = open(requireNotNull(draft.conversation(queueId).access))
        val attachment = File(home, "queued-note.txt").apply { writeText("synthetic queue fixture") }
        println("upload")
        val upload = queue.upload(SelectedAttachment(uri = attachment.toURI().toString(), type = "file",
            fileName = attachment.name, mimeType = "text/plain", fileSize = attachment.length(), localPath = attachment.path))
        println("queue start")
        queue.send(queueId, "FILO_QUEUE_START", uuid())
        try {
            withTimeout(15_000) { while (!File(home, "waiting").isFile) delay(100) }
            println("send attachment and text")
            val first = queue.sendReceipt(queueId, "first", uuid(), listOf(upload.id))
            val second = queue.sendReceipt(queueId, "second", uuid())
            val live = withTimeout(15_000) { queue.events(queueId).first { it.queued.size == 2 } }
            assertEquals(listOf(first.messageId, second.messageId), live.queued.map { it.id })
            assertEquals(listOf(1, 0), live.queued.map { it.attachmentCount })
            assertTrue(live.nodes.all { it.actions == null })
        } finally {
            File(home, "release").writeText("")
        }
        val complete = queue.await(queueId) { it.runtime?.status == "idle" && it.queued.isEmpty() }
        val sent = complete.messages.filter { it.role == "user" }.takeLast(2)
        assertTrue(sent.first().text.contains("first"))
        assertTrue(sent.last().text.contains("second"))
        val message = sent.first()
        val artifact = message.artifacts.single { it.name == attachment.name }
        val revision = complete.nodes.single { it.id == message.id }.revision
        val ref = RemoteFileReference(message.id, revision, message.artifacts.indexOf(artifact), artifact.name, artifact.mime)
        val downloaded = queue.artifact(queueId, ref, File(home, "downloads"))
        assertArrayEquals(attachment.readBytes(), downloaded.readBytes())
    }
}
