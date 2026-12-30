package com.newoether.agora.remote

import com.newoether.agora.model.RemoteFileReference
import com.newoether.agora.model.SelectedAttachment
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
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
        fun open(access: RemoteSessionAccess) = root.scoped(RemoteAccessPath(info.id, access.binding, access.nativeScopeId))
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
        // The opt-in extension needs a current gateway and Desktop. Older fixtures run the original path.
        val extended = System.getenv("FILO_TEST_NATIVE_QUEUE_COMPACT") == "1"
        val filler = if (extended) " sample".repeat(1200) else ""
        queue.send(queueId, "FILO_QUEUE_START$filler", uuid())
        val firstClient = uuid()
        val secondClient = uuid()
        val removedClient = uuid()
        try {
            withTimeout(15_000) { while (!File(home, "waiting").isFile) delay(100) }
            println("send attachment and text")
            val first = queue.sendReceipt(queueId, "first", firstClient, listOf(upload.id))
            val second = queue.sendReceipt(queueId, "second", secondClient)
            val live = withTimeout(15_000) { queue.events(queueId).first { it.queued.size == 2 } }
            assertEquals(listOf(first.messageId, second.messageId), live.queued.map { it.id })
            assertEquals(listOf(1, 0), live.queued.map { it.attachmentCount })
            assertTrue(live.nodes.all { it.actions == null })
            if (extended) verifyRecall(queue, queueId, live, removedClient)
        } finally {
            File(home, "release").writeText("")
        }
        val complete = queue.await(queueId) { it.runtime?.status == "idle" && it.queued.isEmpty() }
        println("first idle empty page has both client IDs: " +
            (complete.messages.any { it.clientId == firstClient } && complete.messages.any { it.clientId == secondClient }))
        val sent = complete.messages.filter { it.role == "user" }.takeLast(2)
        assertTrue(sent.first().text.contains("first"))
        assertTrue(sent.last().text.contains("second"))
        val message = sent.first()
        val artifact = message.artifacts.single { it.name == attachment.name }
        val revision = complete.nodes.single { it.id == message.id }.revision
        val ref = RemoteFileReference(message.id, revision, message.artifacts.indexOf(artifact), artifact.name, artifact.mime)
        val downloaded = queue.artifact(queueId, ref, File(home, "downloads"))
        assertArrayEquals(attachment.readBytes(), downloaded.readBytes())
        if (extended) {
            assertEquals(1, complete.messages.count { it.clientId == secondClient })
            assertFalse(complete.messages.any { it.clientId == removedClient })
            verifyCompact(queue, queueId, complete, address, info)
            val branch = child.conversation(id).grant()
            assertTrue(branch.regenerate && branch.fork && branch.allows("previous"))
            println("branch grant renewed")
        }
    }

    private suspend fun verifyRecall(
        queue: FiloClient, session: String, live: RemoteConversationPage, removedClient: String,
    ) {
        val duplicate = queue.sendReceipt(session, "second", removedClient)
        val three = withTimeout(15_000) { queue.events(session).first { it.queued.size == 3 } }
        val active = requireNotNull(three.runtime?.activeTurnId)
        assertTrue(three.queued.all { it.removable })
        assertEquals(live.queued.map { it.id } + duplicate.messageId, three.queued.map { it.id })
        assertNotEquals(live.queued.last().id, duplicate.messageId)
        queue.removeQueued(session, duplicate.messageId)
        val kept = withTimeout(15_000) { queue.events(session).first { it.queued.size == 2 } }
        assertEquals(active, kept.runtime?.activeTurnId)
        assertEquals(live.queued, kept.queued)
        try {
            queue.removeQueued(session, duplicate.messageId)
            fail("A second removal requires a remaining native input")
        } catch (error: FiloHttpException) {
            assertTrue(error.status >= 400)
        }
        assertEquals(live.queued, queue.conversation(session).queued)
        println("manual queue removed one matching ID")
    }

    private suspend fun verifyCompact(
        queue: FiloClient, queueId: String, complete: RemoteConversationPage, address: String, info: RemoteAdapter,
    ) {
        val beforeCompact = requireNotNull(complete.runtime)
        val baseline = requireNotNull(beforeCompact.breakdown())
        assertTrue(complete.grant().regenerate)
        queue.desktopControl(queueId, null)
        val compacted = queue.await(queueId) { page ->
            page.runtime?.status == "idle" && page.nodes.any { it.compaction == "completed" }
        }
        val marker = compacted.nodes.single { it.compaction == "completed" }
        assertEquals(0, marker.textLength)
        assertTrue(marker.hasCompactDetail)
        val summary = compacted.messages.single { it.id == marker.id }
        assertEquals("", summary.text)
        assertTrue(requireNotNull(summary.compactDetail).contains("FILO_"))
        val current = requireNotNull(compacted.runtime)
        val sample = requireNotNull(current.breakdown())
        assertTrue(sample.messageTokens < baseline.messageTokens)
        assertTrue(requireNotNull(current.contextTokens) < requireNotNull(beforeCompact.contextTokens))
        val fresh = queue.conversation(queueId)
        assertEquals(current.contextTokens, fresh.runtime?.contextTokens)
        println("compact context changed " + beforeCompact.contextTokens + " -> " + current.contextTokens +
            ", messages " + baseline.messageTokens + " -> " + sample.messageTokens)
        val groups = projectRemoteTopology(admitRemotePage(emptyList(), fresh), fresh.runtime)
        val compactGroup = groups.single { it.nodes.singleOrNull()?.id == marker.id }
        val observed = MutableStateFlow(RemoteState(
            devices = listOf(RemoteDevice("lab", "Computer", address, RemoteDeviceStatus.CONNECTED,
                adapters = listOf(info), multiAdapter = true)),
            deviceId = "lab", adapterSelections = mapOf("lab" to info.id), restoring = false,
            session = RemoteSession(queueId, "Fork", "", 1, access = fresh.access),
            runtime = fresh.runtime, messageGroups = groups, hydrationEnabled = true,
        ))
        val hydration = RemoteMessageHydration(observed, { _, _ -> error("Expected the admitted page") }, { throw it })
        val owner = requireNotNull(observed.value.payloadOwner)
        hydration.accept(owner, fresh, listOf(compactGroup))
        val hydrated = withTimeout(5_000) {
            hydration.observeMessage(owner, compactGroup.stub.id).filterNotNull().first()
        }
        assertEquals(summary.compactDetail, hydrated.text)
        assertTrue(hydrated.segments.isNullOrEmpty())
        println("Android hydration preserved the compact detail")
        assertTrue(groups.mapNotNull { it.actionGrant() }.any { it.regenerate && it.fork })
        val original = requireNotNull(compactGroup.actionGrant())
        assertTrue(original.regenerate && original.delete && !original.fork)
        val run = requireNotNull(queue.messageAction(queueId, original, "regenerate", null).turnId)
        assertNotEquals(marker.turnId, run)
        val replaced = queue.await(queueId) { page ->
            page.runtime?.status == "idle" && page.nodes.any {
                it.id == marker.id && it.turnId == run && it.compaction == "completed"
            }
        }
        assertEquals(fresh.nodes.map { it.id }, replaced.nodes.map { it.id })
        val renewed = replaced.grant()
        assertNotEquals(original.revision, renewed.revision)
        assertTrue(queue.messageAction(queueId, renewed, "delete", null).accepted)
        val removed = queue.await(queueId) { page -> page.nodes.none { it.id == marker.id } }
        assertEquals(complete.nodes.map { it.id }, removed.nodes.map { it.id })
        println("Compact menu replaced the same marker and deleted only that marker")
    }

    private fun RemoteConversationPage.grant() = requireNotNull(
        projectRemoteTopology(admitRemotePage(emptyList(), this), runtime).last().actionGrant()
    )

    private suspend fun FiloClient.await(id: String, ready: (RemoteConversationPage) -> Boolean) = withTimeout(20_000) {
        var result = conversation(id)
        while (!ready(result)) {
            delay(100)
            result = conversation(id)
        }
        result
    }
}
