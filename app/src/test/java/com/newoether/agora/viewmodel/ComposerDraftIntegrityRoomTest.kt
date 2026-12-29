package com.newoether.agora.viewmodel

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.NewChatPersistEntity
import com.newoether.agora.data.repository.DraftChangedException
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.webui.SessionDraftPersistence
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ComposerDraftIntegrityRoomTest {
    @get:Rule val files = TemporaryFolder()
    private lateinit var database: ChatDatabase
    private lateinit var repository: ConversationRepository
    private val dao get() = database.chatDao()

    @Before fun open() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), ChatDatabase::class.java,
        ).allowMainThreadQueries().build()
        repository = ConversationRepository(dao, database, scheduleMaintenance = {})
    }

    @After fun close() = database.close()

    private fun TestScope.composer(): ConversationComposerController {
        val workspace = ConversationWorkspaceStore(repository, mockk(), mockk(), backgroundScope)
        return ConversationComposerController(
            backgroundScope, ComposerDraftController(workspace, repository.drafts::deleteUnreferencedDraftAttachmentFiles), mockk(),
        )
    }

    @Test fun textEditPreservesPartiallyUnreadableDraftAndItsFileAcrossReopen() = runTest {
        val file = files.newFile("keep.txt").apply { writeText("keep") }
        val valid = SelectedAttachment(
            localId = "valid", uri = file.toURI().toString(), type = "file",
            localPath = file.path, preparedText = "keep",
        )
        val raw = """[ ${Json.encodeToString(valid)}, {"type":42} ]"""
        dao.upsertConversation(ChatEntity("owner", "title", draftText = "old", draftAttachments = raw))
        val composer = composer()
        composer.load("owner")
        composer.updateText("owner", "edited")
        assertTrue(composer.persistText("owner", "edited"))
        composer.release("owner")

        val saved = checkNotNull(dao.getConversation("owner"))
        assertEquals("edited", saved.draftText)
        assertEquals(raw, saved.draftAttachments)
        assertTrue(database.maintenanceDebtDao().getClaimCandidates(Long.MAX_VALUE, 10).isEmpty())
        assertEquals("keep", file.readText())
        val restored = composer()
        val reopened = restored.load("owner")
        assertEquals("edited", reopened.text)
        assertTrue(reopened.attachmentsUnreadable)
        assertFalse(restored.importAttachment("owner", valid.copy(localId = "other")))
        assertEquals(null, restored.freezeSubmission("owner", 1, "edited", emptyList()))
        assertFalse(restored.clearAccepted("owner").succeeded)
        assertEquals(raw, dao.getConversation("owner")?.draftAttachments)
        restored.release("owner")
    }

    @Test fun textOnlyEditsKeepUnknownMalformedAndNoncanonicalPayloadsExactly() = runTest {
        val composer = composer()
        val ready = ready("known")
        val known = Json.encodeToString(ready)
        for ((index, raw) in listOf(
            "not-json", "[", "null", "{}", """[{"futureField":42,${known.drop(1)}]""",
            "[$known, $known]", "[   $known  ]", " [ ] ", null,
        ).withIndex()) {
            val owner = "case-$index"
            dao.upsertConversation(ChatEntity(owner, "title", draftAttachments = raw))
            val original = composer.load(owner)
            assertEquals(index < 6, original.attachmentsUnreadable)
            composer.updateText(owner, "next")
            assertTrue(composer.persistText(owner, "next"))
            assertEquals(ConversationWorkspaceDraft("next", raw), dao.getComposerDraft(owner))
            composer.release(owner)
        }
        assertTrue(database.maintenanceDebtDao().getClaimCandidates(Long.MAX_VALUE, 10).isEmpty())
    }

    @Test fun newChatRetainsUnreadableAttachmentsThroughEditsAndMetadataChanges() = runTest {
        val raw = "[broken"
        val original = NewChatPersistEntity(modelId = "first", draftText = "old", draftAttachments = raw)
        dao.upsertNewChatPersist(original)
        val workspace = ConversationWorkspaceStore(repository, mockk(), mockk(), backgroundScope)
        val composer = ConversationComposerController(
            backgroundScope, ComposerDraftController(workspace, repository.drafts::deleteUnreferencedDraftAttachmentFiles), mockk(),
        )
        val owner = NEW_CHAT_WORKSPACE_ID
        assertTrue(composer.load(owner).attachmentsUnreadable)
        workspace.setModel(owner, "second")
        composer.updateText(owner, "edited")
        assertTrue(composer.persistText(owner, "edited"))
        assertEquals(original.copy(modelId = "second", draftText = "edited"), dao.getNewChatPersist())
        assertEquals(null, composer.freezeSubmission(owner, 1, "edited", emptyList()))
        assertFalse(composer.clearAccepted(owner).succeeded)
        assertTrue(database.maintenanceDebtDao().getClaimCandidates(Long.MAX_VALUE, 10).isEmpty())
        composer.release(owner)
    }

    @Test fun browserEditsStaySessionLocalAndKeepOtherOwnersFiles() = runTest {
        dao.upsertConversation(ChatEntity("a", "phone", draftText = "phone draft"))
        val browser = SessionDraftPersistence(repository.drafts::deleteUnreferencedDraftAttachmentFiles)
        val first = ready("a")
        val second = ready("b")
        try {
            val drafts = ComposerDraftController(browser, repository.drafts::deleteUnreferencedDraftAttachmentFiles)
            for (item in listOf(first, second)) {
                val loaded = drafts.load(item.localId)
                assertTrue(drafts.persist(item.localId, loaded.revision, "browser", listOf(item)).matchesRequested)
                drafts.evictCached(item.localId)
                val restored = drafts.load(item.localId)
                assertEquals(listOf(item), restored.attachments)
                assertTrue(drafts.persist(item.localId, restored.revision, "edit", listOf(item)).matchesRequested)
            }
            assertTrue(drafts.clearAccepted("a").succeeded)
            assertEquals(listOf("b"), browser.ownerIds())
            assertEquals("phone draft", dao.getComposerDraft("a")?.text)
            assertEquals(null, dao.getComposerDraft("b"))
            assertEquals(listOf(first.localPath), pendingPaths())
            val other = java.io.File(checkNotNull(second.localPath))
            assertFalse(com.newoether.agora.util.AttachmentFiles.deleteIfUnowned(other))
            assertTrue(other.exists())
        } finally {
            browser.clear()
        }
    }

    @Test fun explicitRemoveKeepsOrderAndOnlyReclaimsTheRemovedFile() = runTest {
        val items = listOf(ready("first"), ready("middle"), ready("last"))
        val raw = Json.encodeToString(items)
        dao.upsertConversation(ChatEntity("owner", "title", draftAttachments = raw))
        val composer = composer()
        assertEquals(items, composer.load("owner").attachments)
        assertTrue(composer.remove("owner", "middle"))
        assertEquals(listOf(items[1].localPath), pendingPaths())
        assertEquals(Json.encodeToString(listOf(items.first(), items.last())), dao.getComposerDraft("owner")?.attachmentsJson)
        composer.release("owner")
    }

    @Test fun blockedHydrationCannotDelayAnotherOwnerOrOverwriteNewerRoomDraft() = runTest {
        val source = ready("slow")
        dao.upsertConversation(ChatEntity("slow", "slow", draftAttachments = Json.encodeToString(listOf(source))))
        dao.upsertConversation(ChatEntity("fast", "fast"))
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val workspace = ConversationWorkspaceStore(repository, mockk(), mockk(), backgroundScope)
        val drafts = ComposerDraftController(workspace, repository.drafts::deleteUnreferencedDraftAttachmentFiles) {
            started.complete(Unit)
            resume.await()
            it.copy(fileSize = 10L)
        }
        val composer = ConversationComposerController(backgroundScope, drafts, mockk())
        val slow = async { runCatching { composer.load("slow") }.exceptionOrNull() }
        started.await()
        try {
            withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    composer.loadSelected("fast")
                    composer.updateText("fast", "saved independently")
                    assertTrue(composer.persistText("fast", "saved independently"))
                    composer.releaseSelected("fast")
                }
            }
            assertEquals("saved independently", dao.getComposerDraft("fast")?.text)
            dao.updateDraft("slow", "newer", null, 10)
        } finally {
            resume.complete(Unit)
        }
        assertTrue(slow.await() is DraftChangedException)
        assertTrue(runCatching { composer.state("slow") }.isFailure)
        assertEquals(ConversationWorkspaceDraft("newer", null), dao.getComposerDraft("slow"))
        assertEquals("newer", composer.load("slow").text)
        composer.release("slow")
        assertTrue(pendingPaths().isEmpty())
    }

    @Test fun identicalCachedTextIsNotSavedWhenRoomReplacedTheDraft() = runTest {
        dao.upsertConversation(ChatEntity("owner", "title", draftText = "old"))
        val composer = composer()
        val first = composer.loadSelected("owner")
        val raw = "[broken"
        dao.updateDraft("owner", "replaced", raw, 11)
        assertFalse(composer.persistText("owner", "old"))
        val refreshed = composer.state("owner").value
        assertTrue(refreshed.revision > first.revision)
        assertTrue(refreshed.textProjectionVersion > first.textProjectionVersion)
        assertEquals("replaced", refreshed.text)
        assertTrue(refreshed.attachmentsUnreadable)
        repeat(2) { assertFalse(composer.persistText("owner", "old")) }
        assertEquals(ConversationWorkspaceDraft("replaced", raw), dao.getComposerDraft("owner"))
        composer.updateText("owner", "intentional")
        assertTrue(composer.persistText("owner", "intentional"))
        assertEquals(ConversationWorkspaceDraft("intentional", raw), dao.getComposerDraft("owner"))
        assertTrue(pendingPaths().isEmpty())
        composer.releaseSelected("owner")
    }

    @Test fun compareAndSetConflictRebasesOnlyTheNextExplicitEditAndPreservesReusedAttachmentIds() = runTest {
        val old = ready("old")
        val external = ready("external").copy(localId = old.localId)
        val raw = "[  " + Json.encodeToString(external) + "  ]"
        dao.upsertConversation(ChatEntity("owner", "title", draftText = "before",
            draftAttachments = Json.encodeToString(listOf(old))))
        val composer = composer()
        val first = composer.loadSelected("owner")
        composer.updateText("owner", "stale")
        dao.updateDraft("owner", "external", raw, 10)
        assertFalse(composer.persistText("owner", "stale"))
        assertEquals("external", composer.state("owner").value.text)
        assertEquals(listOf(external), composer.state("owner").value.attachments)
        repeat(2) { assertFalse(composer.persistText("owner", "stale")) }
        assertEquals(ConversationWorkspaceDraft("external", raw), dao.getComposerDraft("owner"))
        assertFalse(composer.clearAccepted("owner").succeeded)
        composer.updateText("owner", "intentional")
        assertTrue(composer.persistText("owner", "intentional"))
        assertFalse(composer.persistText("owner", "stale"))
        assertEquals(ConversationWorkspaceDraft("intentional", raw), dao.getComposerDraft("owner"))
        assertTrue(composer.state("owner").value.revision > first.revision)
        assertTrue(pendingPaths().isEmpty())
        assertEquals("external", java.io.File(requireNotNull(external.localPath)).readText())
        composer.releaseSelected("owner")
    }

    @Test fun externalReplacementCannotBeRemovedByAnEarlierAttachmentCommand() = runTest {
        val old = ready("old")
        val external = ready("external").copy(localId = old.localId)
        dao.upsertConversation(ChatEntity("owner", "title", draftAttachments = Json.encodeToString(listOf(old))))
        val composer = composer()
        composer.load("owner")
        val raw = Json.encodeToString(listOf(external))
        dao.updateDraft("owner", "current", raw, 10)
        assertFalse(composer.remove("owner", old.localId))
        assertEquals(listOf(external), composer.state("owner").value.attachments)
        assertEquals(ConversationWorkspaceDraft("current", raw), dao.getComposerDraft("owner"))
        assertTrue(pendingPaths().isEmpty())
        assertTrue(composer.remove("owner", external.localId))
        assertEquals(listOf(external.localPath), pendingPaths())
        composer.release("owner")
    }

    @Test fun emptyAcceptedClearRechecksRawDraftBeforePublishingSuccess() = runTest {
        dao.upsertConversation(ChatEntity("owner", "title"))
        val composer = composer()
        val first = composer.load("owner")
        val external = ready("replacement")
        val raw = "[ " + Json.encodeToString(external) + " ]"
        dao.updateDraft("owner", "external", raw, 10)

        val result = composer.clearAccepted("owner")
        assertFalse(result.succeeded)
        val current = composer.state("owner").value
        assertTrue(current.revision > first.revision)
        assertEquals("external", current.text)
        assertEquals(listOf(external), current.attachments)
        assertEquals(ConversationWorkspaceDraft("external", raw), dao.getComposerDraft("owner"))
        assertTrue(pendingPaths().isEmpty())
        composer.release("owner")
    }

    @Test fun delayedAcceptedClearOnlyRetiresItsOwnSnapshotAfterExternalReplacement() = runTest {
        val old = ready("old")
        val external = ready("external").copy(localId = old.localId)
        dao.upsertConversation(ChatEntity("owner", "title", draftText = "send",
            draftAttachments = Json.encodeToString(listOf(old))))
        val composer = composer()
        composer.load("owner")
        val frozen = checkNotNull(composer.freezeSubmission("owner", 1, "send", listOf(old.localId)))
        val raw = Json.encodeToString(listOf(external))
        dao.updateDraft("owner", "new draft", raw, 10)
        val result = composer.clearAccepted("owner", submissionId = 1, acceptedRevision = frozen.revision,
            acceptedText = "send", acceptedAttachmentIds = setOf(old.localId))
        assertTrue(result.succeeded)
        assertTrue(result.attachments.isEmpty())
        assertEquals(listOf(external), result.remainingAttachments)
        assertEquals("new draft", composer.state("owner").value.text)
        assertEquals(ConversationWorkspaceDraft("new draft", raw), dao.getComposerDraft("owner"))
        assertTrue(pendingPaths().isEmpty())
        composer.releaseSubmission("owner", 1)
        val next = checkNotNull(composer.freezeSubmission("owner", 2, "new draft", listOf(external.localId)))
        val cleared = composer.clearAccepted("owner", submissionId = 2, acceptedRevision = next.revision,
            acceptedText = "new draft", acceptedAttachmentIds = setOf(external.localId))
        assertTrue(cleared.succeeded)
        assertEquals(listOf(external), cleared.attachments)
        assertEquals(ConversationWorkspaceDraft("", null), dao.getComposerDraft("owner"))
        composer.releaseSubmission("owner", 2)
        composer.release("owner")
    }

    @Test fun newChatNoOpRebasesEvenBeforeAnInvalidationArrives() = runTest {
        val owner = NEW_CHAT_WORKSPACE_ID
        val initial = NewChatPersistEntity(modelId = "first", draftText = "old")
        val replacement = initial.copy(modelId = "replacement", draftText = "external", draftAttachments = "[broken")
        dao.upsertNewChatPersist(initial)
        val composer = composer()
        composer.load(owner)
        dao.upsertNewChatPersist(replacement)
        assertFalse(composer.persistText(owner, "old"))
        assertEquals("external", composer.state(owner).value.text)
        assertTrue(composer.state(owner).value.attachmentsUnreadable)
        assertFalse(composer.persistText(owner, "old"))
        composer.updateText(owner, "fresh")
        assertTrue(composer.persistText(owner, "fresh"))
        assertEquals(replacement.copy(draftText = "fresh"), dao.getNewChatPersist())
        assertTrue(pendingPaths().isEmpty())
        composer.release(owner)
    }

    @Test fun frozenNoOpCannotSendAfterExternalReplacement() = runTest {
        dao.upsertConversation(ChatEntity("owner", "title", draftText = "old"))
        val composer = composer()
        composer.load("owner")
        dao.updateDraft("owner", "new", "[broken", 1L)
        assertEquals(null, composer.freezeSubmission("owner", 1L, "old", emptyList()))
        assertEquals(ConversationWorkspaceDraft("new", "[broken"), dao.getComposerDraft("owner"))
        assertTrue(pendingPaths().isEmpty())
        composer.release("owner")
    }

    @Test fun cancellationDropsSessionAndLateTextCannotOverwriteAReopenedOwner() = runTest {
        val source = ready("untouched")
        val raw = Json.encodeToString(listOf(source))
        dao.upsertConversation(ChatEntity("owner", "title", draftText = "first", draftAttachments = raw))
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val drafts = roomDraftController(repository.drafts) {
            started.complete(Unit)
            resume.await()
            it
        }
        val composer = ConversationComposerController(backgroundScope, drafts, mockk())
        val loading = async { composer.loadSelected("owner") }
        started.await()
        loading.cancelAndJoin()
        assertTrue(runCatching { composer.state("owner") }.isFailure)
        assertEquals(ConversationWorkspaceDraft("first", raw), dao.getComposerDraft("owner"))
        resume.complete(Unit)
        val before = composer.load("owner")
        composer.release("owner")
        dao.updateDraft("owner", "external", raw, 10)
        val reopened = composer.load("owner")
        assertTrue(reopened.revision > before.revision)
        val stale = drafts.persist("owner", before.revision, "late", emptyList())
        assertFalse(stale.matchesRequested)
        dao.updateDraft("owner", "even newer", null, 11)
        composer.updateText("owner", "stale editor")
        assertFalse(composer.persistText("owner", "stale editor"))
        assertFalse(composer.clearAccepted("owner").succeeded)
        assertEquals(ConversationWorkspaceDraft("even newer", null), dao.getComposerDraft("owner"))
        assertTrue(pendingPaths().isEmpty())
        composer.release("owner")
    }

    private fun ready(id: String): SelectedAttachment {
        val path = files.newFile("$id.txt").apply { writeText(id) }.canonicalPath
        return SelectedAttachment(localId = id, uri = path, type = "file", localPath = path, preparedText = id)
    }

    private suspend fun pendingPaths() =
        database.maintenanceDebtDao().getClaimCandidates(Long.MAX_VALUE, 20).map { it.identity }
}
