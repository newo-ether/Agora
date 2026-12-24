package com.newoether.agora.sync

import com.newoether.agora.data.local.ShareStamp
import com.newoether.agora.model.sync.SyncBlob
import com.newoether.agora.model.sync.SyncChat
import com.newoether.agora.model.sync.SyncMessage
import com.newoether.agora.model.sync.SyncRun
import org.junit.Assert.*
import org.junit.Test

class PeerSyncProgressTest {
    @Test
    fun conversationSwitchIsIndependentOfDevicePause() {
        val progress = PeerSyncProgress { 1L }
        progress.observe(listOf(ShareStamp("chat", "root", true, 1)))
        progress.network("Paused")
        assertEquals(setOf("chat"), progress.chatSwitches.value)
        progress.lifecycle(setOf("root"), emptySet())
        assertTrue(progress.chatSwitches.value.isEmpty())
        progress.network(null)
        assertTrue(progress.chatSwitches.value.isEmpty())
        progress.lifecycle(emptySet(), emptySet())
        assertEquals(setOf("chat"), progress.chatSwitches.value)
    }

    @Test
    fun refusalNeverCountsAsDeliveryAndTheNextReceiptRecovers() {
        val progress = PeerSyncProgress { 1L }
        val stamp = ShareStamp("chat", "root", true, 1)
        progress.observe(listOf(stamp))
        for (status in listOf("Peer rejected", "Peer not sharing", "Generation active")) {
            progress.report("root", status, stamp)
            assertEquals(stamp, progress.pending(listOf("root"))["root"])
            assertEquals(status != "Generation active", status.canRetrySync())
            progress.report("root", "Synced", stamp)
            assertTrue(progress.pending(listOf("root")).isEmpty())
        }
    }

    @Test
    fun newerWorkSurvivesAnOlderAcknowledgement() {
        var clock = 0L
        val progress = PeerSyncProgress { clock }
        val first = ShareStamp("local", "root", true, 1)
        val roots = listOf("root")
        val second = first.copy(dataChangedAt = 2)
        progress.observe(listOf(first))
        assertEquals(first, progress.pending(roots)["root"])
        progress.report("root", "Transferring attachments", first)
        assertEquals("Transferring attachments", progress.statuses.value["local"])
        progress.observe(listOf(second))
        for (late in listOf("Sync blocked", "Missing attachment", "Syncing", "Transferring attachments")) {
            progress.report("root", late, first)
            assertEquals("Some chats pending", progress.statuses.value["local"])
        }
        progress.report("root", "Synced", first)
        assertEquals("Some chats pending", progress.statuses.value["local"])
        assertEquals(second, progress.pending(roots)["root"])
        progress.report("root", "Synced", second)
        assertEquals("Synced", progress.statuses.value["local"])
        assertTrue(progress.pending(roots).isEmpty())
        clock += 300001
        assertEquals(second, progress.pending(roots)["root"])
        progress.network("Waiting for desktop")
        assertEquals("Waiting for desktop", progress.statuses.value["local"])
        progress.network(null)
        assertEquals("Some chats pending", progress.statuses.value["local"])
        progress.observe(emptyList())
        progress.report("root", "Synced", second)
        assertTrue(progress.statuses.value.isEmpty())
    }

    @Test
    fun retryOnlyWakesAnOfflineOrFailedChat() {
        val progress = PeerSyncProgress { 0L }
        val stamp = ShareStamp("chat", "root", true, 1)
        progress.observe(listOf(stamp))
        for (state in listOf("Syncing", "Transferring attachments", "Generation active", "Synced")) {
            progress.report("root", state, stamp)
            progress.retry("chat")
            assertEquals(state, progress.statuses.value["chat"])
        }
        progress.lifecycle(setOf("root"), emptySet())
        progress.retry("chat")
        progress.lifecycle(emptySet(), emptySet())
        assertEquals("Synced", progress.statuses.value["chat"])
        progress.lifecycle(emptySet(), setOf("root"))
        assertEquals("Some chats pending", progress.statuses.value["chat"])
        assertTrue("Waiting for desktop".canRetrySync())
        assertFalse("Connecting".canRetrySync())
    }

    @Test
    fun retriesPreserveTheLastSuccessfulConfirmationUntilUnshared() {
        val progress = PeerSyncProgress { 0L }
        val first = ShareStamp("local", "root", true, 1)
        progress.observe(listOf(first))
        progress.report("root", "Synced", first)
        val confirmed = progress.lastConfirmed.value.getValue("local")
        progress.report("root", "Missing attachment", first)
        assertEquals(first, progress.pending(listOf("root"))["root"])
        assertEquals("Missing attachment", progress.statuses.value["local"])
        progress.retry("local")
        assertEquals("Some chats pending", progress.statuses.value["local"])
        assertEquals(confirmed, progress.lastConfirmed.value["local"])
        progress.observe(emptyList())
        assertTrue(progress.lastConfirmed.value.isEmpty())
    }

    @Test
    fun largeSnapshotNeverContainsLocalPathsAndCannotUseTextConsent() {
        val root = "0".repeat(64)
        val run = "1".repeat(64)
        val msg = SyncMessage("2".repeat(64), null, run, 0, 0, 4, 1, "a".repeat(1100000), null, "{}")
        val blob = SyncBlob("3".repeat(64), 42L, "/private/test")
        val tree = SyncChat(root, "Tree", listOf(SyncRun(run, null, 2, 0, 5)), listOf(msg), true, listOf(blob))
        val bytes = tree.payload()
        assertFalse(bytes.decodeToString().contains(blob.path))
        assertEquals(tree.copy(blobs = listOf(blob.copy(path = ""))), parseChat(bytes, root.binary(), true))
        assertThrows(IllegalArgumentException::class.java) { parseChat(bytes, root.binary()) }
        assertThrows(IllegalArgumentException::class.java) { tree.copy(full = false).payload() }
        assertThrows(IllegalArgumentException::class.java) { tree.copy(blobs = listOf(blob, blob)).payload() }
    }
}
