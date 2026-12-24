package com.newoether.agora.sync

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.local.RunEntity
import com.newoether.agora.model.Participant
import com.newoether.agora.model.RunEndReason
import com.newoether.agora.model.RunStatus
import com.newoether.agora.model.sync.SyncChat
import com.newoether.agora.model.sync.SyncMessage
import com.newoether.agora.model.sync.SyncRun
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class PeerLifecycleTest {
    private val pair = "1".repeat(64)
    private val root = "3".repeat(64)
    private val run = "4".repeat(64)
    private val user = "5".repeat(64)
    private val answer = "6".repeat(64)
    private val history = SyncChat(
        root, "Title", listOf(SyncRun(run, null, 2, 1, 4)),
        listOf(
            SyncMessage(user, null, run, 0, 0, 4, 1, "Hello", null),
            SyncMessage(answer, user, run, 1, 1, 4, 3, "Answer", "GPT 6.3 Astra"),
        ),
        full = true,
    )
    private var now = 40 * DAY_MS
    private var ticks = 5 * DAY_MS

    private fun lifecycle(db: ChatDatabase) = PeerLifecycle(db, ticks = { ticks }, now = { now })

    private fun checkStore(block: suspend (ChatDatabase, RoomSyncStore, PeerLifecycle, String) -> Unit) = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(context, ChatDatabase::class.java).build()
        try {
            val store = RoomSyncStore(db)
            assertTrue(store.apply(pair, history))
            block(db, store, lifecycle(db), store.shared(pair).keys.single())
        } finally {
            db.close()
        }
    }

    @Test fun emptyTrashIsAtomicAndExcludesLaterDeletions() = checkStore { db, store, life, id ->
        life.act(pair, root, "trash")
        val snapshot = life.list(pair)
        val restored = checkNotNull(life.act(pair, root, "restore"))
        life.act(pair, store.shared(pair).getValue(restored), "trash")
        assertTrue(runCatching { life.emptyTrash(pair, snapshot + snapshot) }.isFailure)
        assertNotNull(db.syncHistoryDao().retained(id))
        life.emptyTrash(pair, snapshot)
        assertNull(db.syncHistoryDao().retained(id))
        assertNotNull(db.syncHistoryDao().retained(restored))
        assertTrue(PeerMetadata.decode(life.export(pair).getValue(root)).purged)
        val local = checkNotNull(life.act(pair, life.list(pair).single { !it.purged }.root, "restore"))
        store.forget(pair, clearLocalTrash = true)
        assertNotNull(db.chatDao().getConversation(local))
        assertNull(db.syncHistoryDao().retained(restored))
        assertTrue(life.export(pair).isEmpty())
    }

    @Test fun pauseCopyTrashAndRestoreUseSeparateIdentities() = checkStore { db, store, life, id ->
        life.act(pair, root, "pause")
        assertTrue(life.export(pair).isEmpty())
        assertNull(store.exportRoot(pair, root))
        assertFalse(life.canSyncRoot(pair, root))
        assertTrue(runCatching { store.apply(pair, history) }.isFailure)
        life.act(pair, root, "resume")
        val copy = checkNotNull(life.act(pair, root, "copy"))
        assertNull(store.shared(pair)[copy])
        life.act(pair, root, "trash")
        assertNull(db.chatDao().getConversation(id))
        assertEquals(listOf(copy), db.chatDao().getAllConversations().first().map { it.id })
        assertEquals(1, db.chatDao().getSearchableConversationCount())
        assertFalse(store.isShared(pair, root))
        val restored = checkNotNull(life.act(pair, root, "restore"))
        assertNotEquals(id, restored)
        val newRoot = store.shared(pair).getValue(restored)
        assertNotEquals(root, newRoot)
        assertEquals(2, store.exportRoot(pair, newRoot)!!.messages.size)
        assertNotNull(db.syncHistoryDao().retained(id))
        assertTrue(runCatching { life.act(pair, root, "resume") }.isFailure)
        assertTrue(runCatching { store.forget(pair) }.isFailure)
        assertEquals(newRoot, store.shared(pair)[restored])
        life.act(pair, root, "purge")
        assertNull(db.syncHistoryDao().retained(id))
        assertTrue(runCatching { store.apply(pair, history) }.isFailure)
        assertTrue(PeerMetadata.decode(life.export(pair).getValue(root)).purged)
        assertEquals(2, db.syncHistoryDao().graphMessages(copy).size)
        store.forget(pair)
        assertTrue(store.shared(pair).isEmpty())
    }

    @Test fun metadataConflictManualWinsAndUnpinWins() = checkStore { db, _, life, id ->
        val dao = db.chatDao()
        dao.updateConversationTitle(id, "A", 5)
        dao.setConversationPinned(id, true, 5)
        val remote = PeerMetadata.initial(root, "Title", false, false).copy(
            title = PeerTitle(1, 0, true, "B"),
            pin = PeerPin(1, 0, false),
        )
        assertTrue(life.apply(pair, root, remote.encode()))
        assertEquals("B", life.list(pair).single().other)
        assertFalse(dao.getConversation(id)!!.isPinned)
        assertFalse(life.apply(pair, root, remote.encode()))
        life.act(pair, root, "alternate")
        assertNull(life.list(pair).single().other)
        val automatic = remote.copy(title = PeerTitle(3, 3, false, "Generated"))
        life.apply(pair, root, automatic.encode())
        assertEquals("B", dao.getConversation(id)!!.title)
    }

    @Test fun evictRequiresExactAckAndReopenAwaitsPeer() = checkStore { db, store, life, id ->
        val old = db.syncHistoryDao().stamp(root)
        db.chatDao().touchConversationData(id, now)
        assertTrue(runCatching { life.act(pair, root, "remove", old) }.isFailure)
        life.act(pair, root, "remove", db.syncHistoryDao().stamp(root))
        assertNull(db.syncHistoryDao().retained(id))
        assertTrue(life.list(pair).single().removed)
        assertFalse(life.canSyncRoot(pair, root))
        life.act(pair, root, "reopen")
        assertEquals(listOf(root), life.reopening(pair))
        assertTrue(store.canReceiveFull(pair, root))
        assertTrue(store.apply(pair, history))
        assertTrue(life.reopening(pair).isEmpty())
        assertEquals(root, store.shared(pair).values.single())
    }

    @Test fun offlineWorkSurvivesExpiryOnlyAsRecovery() = checkStore { db, store, life, id ->
        append(db, id)
        val deletion = PeerMetadata(root, null, null, now - 29 * DAY_MS, false, listOf(user, answer), emptyList())
        assertTrue(life.apply(pair, root, deletion.encode()))
        assertFalse(life.apply(pair, root, deletion.encode()))
        assertTrue(db.chatDao().getAllConversations().first().isEmpty())
        now += DAY_MS
        ticks += DAY_MS
        assertFalse(PeerMetadata.decode(life.export(pair).getValue(root)).purged)
        assertTrue(life.list(pair).single { it.root == root }.clockHold)
        now += 29 * DAY_MS
        ticks += 29 * DAY_MS
        assertTrue(PeerMetadata.decode(life.export(pair).getValue(root)).purged)
        assertNull(db.syncHistoryDao().retained(id))
        assertFalse(life.apply(pair, root, deletion.encode()))
        val saved = life.list(pair).single { it.recovery }
        assertEquals("offline", saved.preview)
        val restored = checkNotNull(life.act(pair, saved.root, "recover"))
        assertEquals("offline", db.syncHistoryDao().graphMessages(restored).single().text)
        assertTrue(store.shared(pair).isEmpty())
        assertTrue(runCatching { store.apply(pair, history) }.isFailure)
    }

    @Test fun backdatedDeletionHoldsExpiryButHonorsConfirmedPurge() = checkStore { db, store, life, id ->
        val deletion = PeerMetadata(root, null, null, now - 31 * DAY_MS, false, listOf(user, answer), emptyList())
        assertTrue(life.apply(pair, root, deletion.encode()))
        assertTrue(life.list(pair).single().clockHold)
        assertNotNull(db.syncHistoryDao().retained(id))
        val restored = checkNotNull(life.act(pair, root, "restore"))
        assertNotEquals(root, store.shared(pair)[restored])
        assertTrue(life.apply(pair, root, deletion.copy(purged = true).encode()))
        assertNull(db.syncHistoryDao().retained(id))
        assertNotNull(db.syncHistoryDao().retained(restored))
        assertFalse(life.apply(pair, root, deletion.encode()))
        assertTrue(runCatching { store.apply(pair, history) }.isFailure)
    }

    @Test fun rollbackDoesNotPreventRestoreOrManualPurge() = checkStore { db, _, life, id ->
        life.act(pair, root, "trash")
        now -= 35 * DAY_MS
        ticks += 31 * DAY_MS
        assertTrue(life.list(pair).single().clockHold)
        val restored = checkNotNull(life.act(pair, root, "restore"))
        life.act(pair, root, "purge")
        assertNull(db.syncHistoryDao().retained(id))
        assertNotNull(db.syncHistoryDao().retained(restored))
    }

    @Test fun forwardJumpRebootAndEarlierReplayDoNotAccelerateOrResetExpiry() = checkStore { db, _, life, id ->
        life.act(pair, root, "trash")
        now += 90 * DAY_MS
        ticks += 10 * DAY_MS
        assertTrue(life.list(pair).single().clockHold)
        val restarted = lifecycle(db)
        ticks = DAY_MS
        val earlier = PeerMetadata.decode(restarted.export(pair).getValue(root)).copy(deleted = DAY_MS)
        assertTrue(restarted.apply(pair, root, earlier.encode()))
        ticks = 20 * DAY_MS - 1
        assertFalse(PeerMetadata.decode(restarted.export(pair).getValue(root)).purged)
        ticks++
        assertTrue(runCatching { restarted.act(pair, root, "restore") }.isFailure)
        assertTrue(PeerMetadata.decode(restarted.export(pair).getValue(root)).purged)
        assertNull(db.syncHistoryDao().retained(id))
    }

    @Test fun legacyTrashWithoutCheckpointStartsAtFirstObservation() = checkStore { db, _, life, id ->
        life.act(pair, root, "trash")
        val dao = db.syncHistoryDao()
        dao.saveState(checkNotNull(dao.state(root)).copy(trashTicks = null, trashElapsed = null))
        now += 40 * DAY_MS
        ticks += 40 * DAY_MS
        assertTrue(life.list(pair).single().clockHold)
        assertNotNull(dao.retained(id))
        now += 30 * DAY_MS
        ticks += 30 * DAY_MS
        assertTrue(PeerMetadata.decode(life.export(pair).getValue(root)).purged)
        assertNull(dao.retained(id))
    }

    @Test fun branchRemovalRetainsSiblingAndRecoversOnlyUnseenDescendants() = checkStore { db, store, life, id ->
        append(db, id)
        val remote = PeerMetadata.initial(root, "Title", false, false).copy(removed = listOf(answer))
        assertTrue(life.apply(pair, root, remote.encode()))
        assertEquals(listOf(user), store.export(pair).single().messages.map { it.id })
        assertEquals("offline", life.list(pair).single { it.recovery }.preview)
        assertFalse(store.apply(pair, history))
        assertFalse(life.apply(pair, root, remote.encode()))
        assertEquals(1, db.syncHistoryDao().graphMessages(id).size)
    }

    @Test fun unsentLocalEditSurvivesAnIncomingPurge() = checkStore { db, _, life, id ->
        val original = db.syncHistoryDao().graphMessages(id).single { it.text == "Answer" }
        db.chatDao().upsertMessage(original.copy(text = "Unpublished edit"))
        val deletion = PeerMetadata(root, null, null, now, true, listOf(user, answer), emptyList())
        assertTrue(life.apply(pair, root, deletion.encode()))
        val recovery = life.list(pair).single { it.recovery }
        assertEquals("Unpublished edit", recovery.preview)
        assertNull(db.syncHistoryDao().retained(id))
    }

    @Test fun localSubtreeDeletionPublishesOnlyExplicitRemoval() = checkStore { db, _, life, id ->
        val row = db.syncHistoryDao().graphMessages(id).single { it.text == "Answer" }
        assertTrue(db.chatDao().deleteMessageSubtree(id, row.id, listOf(row.id), emptyList(), "{}", "{}", now))
        assertEquals(listOf(answer), PeerMetadata.decode(life.export(pair).getValue(root)).removed)
    }

    @Test fun lastBranchDoesNotRetireRootAndUnseenSiblingRemainsValid() = checkStore { db, store, life, id ->
        val rows = db.syncHistoryDao().graphMessages(id)
        val first = rows.single { it.parentId == null }
        assertTrue(db.chatDao().deleteMessageSubtree(id, first.id, rows.map { it.id }, listOf(first.runId), "{}", "{}", now))
        assertEquals(listOf(user, answer), PeerMetadata.decode(life.export(pair).getValue(root)).removed)
        assertNull(db.chatDao().getConversation(id))
        assertTrue(db.syncHistoryDao().isHidden(id))
        assertFalse(store.apply(pair, history))
        val siblingRun = "7".repeat(64)
        val siblingMessage = "8".repeat(64)
        val extended = history.copy(
            runs = history.runs + SyncRun(siblingRun, null, 2, 5, 8),
            messages = history.messages + SyncMessage(siblingMessage, null, siblingRun, 0, 0, 4, 5, "New", null),
        )
        assertTrue(store.apply(pair, extended))
        assertEquals(listOf(siblingMessage), store.export(pair).single().messages.map { it.id })
        assertNotNull(db.chatDao().getConversation(id))
    }

    @Test fun liveRunRejectsLocalAndRemoteTrash() = checkStore { db, _, life, id ->
        db.chatDao().insertRun(RunEntity("busy", id, null, RunStatus.ACTIVE, 1, 1, 1))
        assertTrue(runCatching { life.act(pair, root, "trash") }.isFailure)
        val deletion = PeerMetadata(root, null, null, now, true, emptyList(), emptyList())
        assertTrue(runCatching { life.apply(pair, root, deletion.encode()) }.isFailure)
        assertNotNull(db.chatDao().getLiveRun(id))
        assertNotNull(db.chatDao().getConversation(id))
    }

    @Test fun unpairedUnknownAndMalformedChangesCannotAttachToExistingHistory() = checkStore { db, store, life, id ->
        val otherRoot = "8".repeat(64)
        val unrelated = PeerMetadata.initial(otherRoot, "Other", false, false)
        assertTrue(runCatching { life.apply(pair, otherRoot, unrelated.encode()) }.isFailure)
        assertTrue(runCatching { life.apply(pair, root, unrelated.encode()) }.isFailure)
        val deleted = PeerMetadata(otherRoot, null, null, now, false, emptyList(), emptyList())
        assertTrue(life.apply(pair, otherRoot, deleted.encode()))
        assertFalse(life.canSyncRoot(pair, otherRoot))
        assertTrue(runCatching { store.apply(pair, history.copy(root = otherRoot)) }.isFailure)
        assertEquals(id, life.list(pair).single().conversationId)
        val future = deleted.copy(root = root, deleted = now + 2 * DAY_MS)
        assertTrue(runCatching { life.apply(pair, root, future.encode()) }.isFailure)
        assertTrue(runCatching { life.apply("d".repeat(64), root, deleted.copy(root = root).encode()) }.isFailure)
        assertNotNull(db.chatDao().getConversation(id))
    }

    private suspend fun append(db: ChatDatabase, id: String) {
        val row = db.syncHistoryDao().graphMessages(id).single { it.text == "Answer" }
        db.chatDao().insertRun(RunEntity(
            "new", id, row.runId, RunStatus.COMPLETED, null, 6, 7, endedAt = 7, endReason = RunEndReason.MODEL_COMPLETED,
        ))
        db.chatDao().insertMessage(MessageEntity(
            "extra", id, row.id, "offline", participant = Participant.USER, timestamp = 6,
            runId = "new", runSequence = 0, consumedAtPass = 0,
        ))
    }
}
