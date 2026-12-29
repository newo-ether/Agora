package com.newoether.agora.auth

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountActionsTest {
    @Test fun oldCallbackCannotRefreshOrRemoveItsReplacement() = runTest {
        val account = mockk<OAuthAccount>()
        val returned = CompletableDeferred<Unit>()
        val refreshed = mutableListOf<String>()
        val actions = AccountActions(this) { refreshed += it }
        coEvery { account.signIn() } coAnswers { withContext(NonCancellable) { returned.await() } }
        var signOutCancelled = false
        coEvery { account.signOut() } coAnswers {
            try { awaitCancellation() } finally { signOutCancelled = true }
        }
        actions.launch("account", account, true)
        runCurrent()
        actions.launch("account", account, false)
        runCurrent()
        returned.complete(Unit)
        runCurrent()
        assertTrue(refreshed.isEmpty())
        actions.cancel("account")
        runCurrent()
        assertTrue(signOutCancelled)
        assertTrue(refreshed.isEmpty())
    }

    @Test fun explicitCancelStopsPendingRefreshAndOtherProvidersContinue() = runTest {
        val provider = mockk<OAuthAccount>()
        coEvery { provider.signIn() } returns Unit
        coEvery { provider.signOut() } returns Unit
        val done = mutableListOf<String>()
        val actions = AccountActions(this) {
            if (it == "one") awaitCancellation()
            done += it
        }
        actions.launch("one", provider, true)
        actions.launch("two", provider, false)
        runCurrent()
        actions.cancel("one")
        runCurrent()
        assertEquals(listOf("two"), done)
    }
}
