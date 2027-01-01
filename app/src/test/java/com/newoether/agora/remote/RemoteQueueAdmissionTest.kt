package com.newoether.agora.remote

import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.viewmodel.ScrollRequestCoordinator
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteQueueAdmissionTest {
    private class Fixture(scope: CoroutineScope, source: RemoteSource = RemoteSource.AGORA) {
        val caps = RemoteCapabilities.legacy
        val adapter = RemoteAdapter(source.id, source.family, source.origin, "connected",
            nativeScopeId = "scope", capabilities = caps)
        private val base = RemoteState(
            devices = listOf(RemoteDevice("device", "Computer", "address", RemoteDeviceStatus.CONNECTED,
                adapters = listOf(adapter), multiAdapter = true)),
            deviceId = "device", adapterSelections = mapOf("device" to adapter.id), restoring = false,
            session = RemoteSession("session", "Example", "", 1,
                access = RemoteSessionAccess("scope", "canonical", "binding", caps)),
            runtime = RemoteRuntime("active", "working"),
        )
        val owner = requireNotNull(base.owner)
        val state = MutableStateFlow(base.copy(drafts = mapOf(owner to "same text")))
        val client = mockk<FiloClient>()
        val files = mockk<RemoteAttachmentStore>(relaxed = true)
        val scroll = ScrollRequestCoordinator()
        val notices = mutableListOf<RemoteNotice>()
        val submission = RemoteSubmission(scope, state, { client }, { _, _ -> true }, { 1 },
            { true }, {}, files, scroll, { _, _, _ -> RemoteFailure.NETWORK }, notices::add, { false })
        val attempt get() = state.value.attempts.getValue(owner)
        fun page(vararg rows: RemoteQueuedMessage) =
            submission.publishPage(state.value.copy(queued = rows.toList()), emptyList())
        fun queued() = RemoteQueuedMessage("queue-item", attempt.clientId, "same text")
        fun accepted() {
            coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers {
                RemoteSendReceipt(clientId = thirdArg(), kind = "submitted_observed", state = "submitted", messageId = "queue-item")
            }
        }
    }

    @Test fun onlyConfirmedOrdinarySendCancelsTheOriginalEditOnce() = runTest {
        with(Fixture(backgroundScope)) {
            val editor = com.newoether.agora.ui.chat.MessageEditor(backgroundScope)
            editor.start("old", "unused edit")
            accepted()
            submission.send(editor.captureCancel())
            runCurrent()
            assertEquals(RemoteDelivery.ACCEPTED, attempt.delivery)
            assertNull(editor.editingId)
            editor.start("old", "original")
            page(queued())
            assertEquals("original", editor.draft!!.text.toString())
            assertEquals("same text", attempt.text)
        }
        with(Fixture(backgroundScope)) {
            val editor = com.newoether.agora.ui.chat.MessageEditor(backgroundScope)
            editor.start("old", "keep")
            coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers {
                RemoteSendReceipt(clientId = thirdArg(), kind = "submitted_observed", state = "unconfirmed")
            }
            submission.send(editor.captureCancel())
            runCurrent()
            assertEquals(RemoteDelivery.UNKNOWN, attempt.delivery)
            assertEquals("keep", editor.draft!!.text.toString())
            page(queued())
            assertNull(editor.editingId)
        }
    }

    @Test fun onlyTheMatchingQueueEntryReleasesTheComposerAcrossAllSources() = runTest {
        for (source in RemoteSource.entries) with(Fixture(backgroundScope, source)) {
            accepted()
            submission.send()
            runCurrent()
            val original = attempt
            // A submitted receipt alone need not have an actual queue.
            assertEquals(source.id, RemoteDelivery.ACCEPTED, original.delivery)
            page(queued().copy(clientId = "other"))
            assertEquals(source.id, original.text, state.value.drafts[owner])
            page(queued())
            assertNull(source.id, state.value.drafts[owner])
            assertEquals(source.id, RemoteDelivery.QUEUED, attempt.delivery)
            assertEquals(source.id, listOf(queued()), state.value.queued)
            assertTrue(source.id, state.value.canStop)
            assertNull(source.id, scroll.request.value)
            val laterDraft = mapOf(owner to original.text)
            state.value = state.value.copy(drafts = laterDraft)
            page(queued())
            page()
            assertEquals(source.id, laterDraft, state.value.drafts)
            assertEquals(source.id, RemoteDelivery.QUEUED, attempt.delivery)
            val nodes = listOf(RemoteMessageNode("row", "next", original.clientId, "user", 2, "rev", 9))
            submission.publishPage(state.value.copy(nodes = nodes, messageGroups = projectRemoteTopology(nodes, null)), emptyList())
            assertEquals(source.id, RemoteDelivery.DELIVERED, attempt.delivery)
            assertEquals(source.id, laterDraft, state.value.drafts)
            assertEquals(source.id, "row", scroll.request.value?.targetMessageId)
            coVerify(exactly = 1) { client.sendReceipt(any(), any(), any(), any()) }
        }
    }

    @Test fun queueBeforeHttpAllowsAnotherSendAndAnOldFailureCannotClearIt() = runTest {
        with(Fixture(backgroundScope)) {
            val gate = CompletableDeferred<Unit>()
            coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers {
                if (secondArg<String>() == "same text") {
                    gate.await()
                    throw IOException("late transport result")
                }
                RemoteSendReceipt(clientId = thirdArg(), turnId = "next")
            }
            submission.send()
            runCurrent()
            val old = queued()
            page(old)
            assertNull(state.value.drafts[owner])
            state.value = state.value.copy(drafts = mapOf(owner to "next draft"))
            submission.send()
            runCurrent()
            val current = attempt
            assertNotEquals(old.clientId, current.clientId)
            gate.complete(Unit)
            runCurrent()
            page(old)
            assertEquals(current, attempt)
            assertEquals("next draft", state.value.drafts[owner])
            assertTrue(notices.isEmpty())
            coVerify(exactly = 2) { client.sendReceipt(any(), any(), any(), any()) }
        }
    }

    @Test fun missingHttpReceiptCanRecoverTheActualQueueButNeverAnotherNativeSession() = runTest {
        for (sameOwner in listOf(true, false)) with(Fixture(backgroundScope)) {
            coEvery { client.sendReceipt(any(), any(), any(), any()) } throws IOException("lost response")
            coEvery { client.conversation("session") } coAnswers {
                val access = requireNotNull(state.value.session?.access)
                RemoteConversationPage(emptyList(), null, listOf(queued()), runtime = state.value.runtime,
                    access = if (sameOwner) access else access.copy(canonicalSessionRef = "different"))
            }
            submission.send()
            runCurrent()
            if (sameOwner) {
                assertEquals(RemoteDelivery.QUEUED, attempt.delivery)
                assertNull(state.value.drafts[owner])
                assertEquals(listOf(queued()), state.value.queued)
                assertTrue(notices.isEmpty())
                assertNull(scroll.request.value)
            } else {
                assertEquals(RemoteDelivery.UNKNOWN, attempt.delivery)
                assertEquals("same text", state.value.drafts[owner])
                assertTrue(state.value.queued.isEmpty())
            }
            coVerify(exactly = 1) { client.sendReceipt(any(), any(), any(), any()) }
        }
    }

    @Test fun anotherRouteToTheSameSessionCannotAdmitTheOutstandingInput() = runTest {
        with(Fixture(backgroundScope)) {
            accepted()
            submission.send()
            runCurrent()
            val row = queued()
            val initial = state.value
            val source = RemoteSource.CODEX_DESKTOP
            val other = adapter.copy(id = source.id, origin = source.origin, family = source.family)
            state.value = initial.copy(devices = listOf(initial.devices.single().copy(adapters = listOf(other))),
                adapterSelections = mapOf("device" to other.id))
            assertEquals(owner, state.value.owner)
            assertNotEquals(initial.confirmationPath, state.value.confirmationPath)
            page(row)
            assertEquals(RemoteDelivery.ACCEPTED, attempt.delivery)
            assertEquals("same text", state.value.drafts[owner])
            state.value = initial
            page(row)
            assertEquals(RemoteDelivery.QUEUED, attempt.delivery)
            assertNull(state.value.drafts[owner])
        }
    }

    @Test fun admissionConsumesOnlyTheSubmittedAttachmentAndKeepsAnEditedDraft() = runTest {
        with(Fixture(backgroundScope)) {
            accepted()
            val item = SelectedAttachment(localId = "old", uri = "file:///fixture", type = "file")
            val next = item.copy(localId = "new")
            coEvery { client.upload(item) } returns RemoteUpload("upload", "fixture", "text/plain", 5, "hash")
            state.value = state.value.copy(attachments = mapOf(owner to listOf(item)))
            submission.send()
            runCurrent()
            state.value = state.value.copy(drafts = mapOf(owner to "changed"),
                attachments = mapOf(owner to listOf(item, next)))
            page(queued())
            page(queued())
            assertEquals("changed", state.value.drafts[owner])
            assertEquals(listOf(next), state.value.attachments[owner])
            verify(exactly = 1) { files.remove(item) }
            verify(exactly = 0) { files.remove(next) }
        }
    }
}
