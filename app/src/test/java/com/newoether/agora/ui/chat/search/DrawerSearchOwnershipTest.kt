package com.newoether.agora.ui.chat.search

import com.newoether.agora.data.local.MessageEntity
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class DrawerSearchOwnershipTest {
    @Test fun lateQueryCannotPublishAfterTheDrawerWasClearedOrAnotherQueryWon() = runTest {
        val state = DrawerSearchState()
        val old = mockk<MessageEntity>()
        val current = mockk<MessageEntity>()
        for (next in listOf("second", "")) {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            state.query = "first"
            val job = launch {
                state.runSearch {
                    entered.complete(Unit)
                    release.await()
                    listOf(old to 1f)
                }
            }
            entered.await()
            state.query = next
            state.runSearch { listOf(current to 0f) }
            release.complete(Unit)
            job.join()
            assertFalse(state.isSearching)
            assertEquals(next.isNotBlank(), state.isActive)
            if (next.isEmpty()) assertTrue(state.results.isEmpty())
            else assertSame(current, state.results.single().first)
        }
    }
}
