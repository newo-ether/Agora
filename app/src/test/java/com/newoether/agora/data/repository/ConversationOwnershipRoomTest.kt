package com.newoether.agora.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.ConversationSettingsImportTransferEntity
import com.newoether.agora.data.local.ConversationSettingsTransferDao
import com.newoether.agora.data.local.ConversationSettingsTransferEntity
import com.newoether.agora.data.local.MaintenanceDebtDao
import com.newoether.agora.data.local.MaintenanceDebtEntity
import com.newoether.agora.data.local.NewChatPersistEntity
import com.newoether.agora.model.SelectedAttachment
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ConversationOwnershipRoomTest {
    private lateinit var database: ChatDatabase
    private val dao get() = database.chatDao()

    @Before fun open() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), ChatDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After fun close() = database.close()

    @Test fun cancellationAfterDebtInsertionRollsBackBothDraftKindsAndNeverSchedules() = runTest {
        val path = java.io.File("staged-image.jpg").canonicalPath
        val raw = Json.encodeToString(listOf(SelectedAttachment(uri = path, type = "image", localPath = path)))
        dao.upsertConversation(ChatEntity("owner", "Title", draftText = "before", draftAttachments = raw))
        val before = checkNotNull(dao.getComposerDraft("owner"))
        val workspace = NewChatPersistEntity(draftText = "new", draftAttachments = raw)
        dao.upsertNewChatPersist(workspace)
        val debt = database.maintenanceDebtDao()
        var attempts = 0
        val interrupted = object : MaintenanceDebtDao by debt {
            override suspend fun enqueue(kind: String, identity: String, updatedAt: Long): MaintenanceDebtEntity {
                debt.enqueue(kind, identity, updatedAt)
                assertEquals(path, identity)
                when (++attempts) {
                    1 -> assertNull(dao.getComposerDraft("owner")?.attachmentsJson)
                    2 -> assertNull(dao.getNewChatPersist())
                }
                throw CancellationException("after enqueue")
            }
        }
        var schedules = 0
        val drafts = ConversationRepository(
            dao, database, scheduleMaintenance = { schedules++ }, maintenanceDebtDao = interrupted,
        ).drafts
        assertTrue(runCatching {
            drafts.updateDraft("owner", "after", null, expected = before)
        }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching {
            drafts.deleteNewChatPersist(true, workspace)
        }.exceptionOrNull() is CancellationException)
        assertEquals(2, attempts)
        assertEquals(before, dao.getComposerDraft("owner"))
        assertEquals(workspace, dao.getNewChatPersist())
        assertTrue(debt.getClaimCandidates(Long.MAX_VALUE, 20).isEmpty())
        assertEquals(0, schedules)
    }

    @Test fun replayUsesTheOriginalOutboxAndOnlyAcknowledgesDurableWrites() = runTest {
        val transfers: ConversationSettingsTransferDao = dao
        for (id in listOf("b", "a")) {
            dao.upsertConversation(ChatEntity(id, id))
            dao.upsertConversationSettingsTransfer(ConversationSettingsTransferEntity(id))
        }
        val current = ConversationSettingsImportTransferEntity(
            transferId = "new", settingsJson = "{}", mode = ConversationSettingsImportTransferEntity.MODE_MERGE,
        )
        dao.upsertConversationSettingsImportTransfer(current)
        assertEquals(0, transfers.deleteConversationSettingsImportTransfer("old"))
        assertEquals(current, transfers.getConversationSettingsImportTransfer())
        val events = mutableListOf<String>()
        val settings = mockk<SettingsRepository>()
        coEvery { settings.awaitInitialLoad() } returns Unit
        coEvery { settings.applyConversationSettingsImportAndAwait(any(), any()) } coAnswers {
            events += "import"
        }
        coEvery { settings.setConversationSettingsAndAwait(any(), any()) } coAnswers {
            val id = firstArg<String>()
            assertEquals(id, transfers.getConversationSettingsTransfer(id)?.conversationId)
            events += id
            if (id == "b") throw CancellationException("before acknowledgment")
        }
        val coordinator = ConversationSettingsTransferCoordinator(transfers, settings)
        assertTrue(runCatching { coordinator.replayPending() }.exceptionOrNull() is CancellationException)
        assertEquals(listOf("import", "a", "b"), events)
        assertNull(transfers.getConversationSettingsImportTransfer())
        assertEquals(listOf("b"), transfers.getPendingConversationSettingsTransfers().map { it.conversationId })
        coEvery { settings.setConversationSettingsAndAwait("b", any()) } returns Unit
        assertEquals(1, coordinator.replayPending())
        assertEquals(0, coordinator.replayPending())
    }

    @Test fun branchCommitPreservesOtherRunChoicesAndDoesNotTouchTheDraftOrRecency() = runTest {
        dao.upsertConversation(ChatEntity(
            "owner", "Title", lastUpdated = 13L, dataChangedAt = 15L, draftText = "pending",
            selectedRunBranchesJson = """{"elsewhere":"existing"}""",
        ))
        val branches = ConversationRepository(dao, database).branchSelections
        branches.selectRunBranch("owner", null, "new", mapOf(null to "message"))
        assertEquals(mapOf(null to "message"), branches.restoreBranchSelections("owner"))
        assertEquals(mapOf(null to "new", "elsewhere" to "existing"), branches.restoreRunBranchSelections("owner"))
        val stored = checkNotNull(dao.getConversation("owner"))
        assertEquals(13L, stored.lastUpdated)
        assertEquals("pending", stored.draftText)
        assertTrue(stored.dataChangedAt > 15L)
    }

    @Test fun replacementDuringSettingsWriteSurvivesTheOldAcknowledgmentAndReplaysExactlyOnce() = runTest {
        dao.upsertConversation(ChatEntity("owner", "Title"))
        val configured = """{"temperature":0.2}"""
        val other = """{"temperature":0.8}"""
        for ((original, replacement) in listOf(null to configured, configured to null, configured to other)) {
            for (replayFirst in listOf(false, true)) {
                val old = ConversationSettingsTransferEntity("owner", original)
                val next = ConversationSettingsTransferEntity("owner", replacement)
                dao.upsertConversationSettingsTransfer(old)
                val settings = mockk<SettingsRepository>()
                val writes = mutableListOf<Float?>()
                coEvery { settings.awaitInitialLoad() } returns Unit
                coEvery { settings.setConversationSettingsAndAwait("owner", any()) } coAnswers {
                    writes += secondArg<com.newoether.agora.data.ConversationSettings?>()?.temperature
                    if (writes.size == 1) {
                        // The graph writer owns a separate Room transaction during the DataStore suspension.
                        dao.upsertConversationSettingsTransfer(next)
                    }
                }
                val coordinator = ConversationSettingsTransferCoordinator(dao, settings)
                if (replayFirst) assertEquals(0, coordinator.replayPending())
                else assertTrue(!coordinator.complete("owner"))
                assertEquals(next, dao.getConversationSettingsTransfer("owner"))
                assertEquals(1, coordinator.replayPending())
                assertNull(dao.getConversationSettingsTransfer("owner"))
                assertEquals(0, coordinator.replayPending())
                assertEquals(listOf(
                    if (original == null) null else 0.2f,
                    when (replacement) { null -> null; configured -> 0.2f; else -> 0.8f },
                ), writes)
            }
        }
    }

    @Test fun nativeImportCanStillSupersedeAnyPerConversationPayload() = runTest {
        dao.upsertConversation(ChatEntity("owner", "Title"))
        for (settings in listOf(null, """{"temperature":0.8}""")) {
            dao.upsertConversationSettingsTransfer(ConversationSettingsTransferEntity("owner", settings))
            assertEquals(1, dao.deleteConversationSettingsTransfer("owner"))
            assertNull(dao.getConversationSettingsTransfer("owner"))
        }
    }
}
