package com.newoether.agora.viewmodel

import com.newoether.agora.sync.PeerRecord
import com.newoether.agora.sync.PeerSyncService
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class PeerChatCommandsTest {
    private val record = PeerRecord("root", "chat", "Title")

    @Test fun replacementAndSubmissionDuringLookupAreRejected() = runTest {
        val owner = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            for (replace in listOf(true, false)) {
                val peer = mockk<PeerSyncService>()
                var pair = "initial"
                var frozen = false
                every { peer.pairId } answers { pair }
                coEvery { peer.managedChats() } coAnswers {
                    yield()
                    if (replace) pair = "other" else frozen = true
                    listOf(record)
                }
                val commands = PeerChatCommands(owner, { frozen }) { fail() }
                val failure = runCatching { commands.manage(peer, "initial", record, "pause").await() }.exceptionOrNull()
                assertTrue(failure is IllegalStateException)
                coVerify(exactly = 0) { peer.manage(any(), any(), any()) }
            }
        } finally { owner.cancel() }
    }

    @Test fun closingAnObserverDoesNotCancelTheConfirmedActionOrDeliverToItsReplacement() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val peer = mockk<PeerSyncService>()
        every { peer.pairId } returns "pair"
        coEvery { peer.managedChats() } returns listOf(record)
        coEvery { peer.manage("root", "pause", "pair") } coAnswers {
            started.complete(Unit)
            release.await()
            "chat"
        }
        val commands = PeerChatCommands(this, { false }) { fail() }
        val action = commands.manage(peer, "pair", record, "pause")
        val observer = launch { action.await(); fail("retired sheet resumed") }
        started.await()
        observer.cancelAndJoin()
        release.complete(Unit)
        assertEquals("chat", action.await())
        coVerify(exactly = 1) { peer.manage("root", "pause", "pair") }
    }
}
