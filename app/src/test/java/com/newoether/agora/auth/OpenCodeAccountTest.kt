package com.newoether.agora.auth

import com.newoether.agora.R
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCodeAccountTest {
    private val grant = """{"device_code":"test-secret","user_code":"TEST-CODE","expires_in":600,"interval":5,
        "verification_uri_complete":"/console/device?client_id=agora&user_code=TEST-CODE"}"""
    private val authorized = """{"access_token":"sample","refresh_token":"first","expires_in":3600,"org_id":"org-test"}"""

    private class Fixture {
        var stored: String? = null
        var browser: String? = null
        var time = 0L
        val requests = mutableListOf<Request>()
        val replies = ArrayDeque<Pair<Int, String>>()
        fun account() = OpenCodeAccount(
            appVersion = "test",
            load = { stored },
            save = { stored = it },
            browser = { browser = it },
            send = { requests += it; replies.removeFirst() },
            message = { it.toString() },
            now = { time },
        )
    }

    private fun Request.text() = Buffer().also { body!!.writeTo(it) }.readUtf8()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun browserGrantBackoffRotationAndOfflineLogout() = runTest {
        val f = Fixture()
        f.replies += 200 to grant
        f.replies += 400 to """{"error":"authorization_pending"}"""
        f.replies += 400 to """{"error":"slow_down"}"""
        f.replies += 200 to authorized
        val account = f.account()
        val job = launch { account.signIn() }
        testScheduler.runCurrent()
        assertEquals("TEST-CODE", account.state.value.userCode)
        assertEquals("https://opencode.ai/console/device?client_id=agora&user_code=TEST-CODE", f.browser)
        assertTrue(f.requests.first().text().contains(""""supports_org_scope":true"""))
        job.join()
        assertEquals(20_000L, testScheduler.currentTime)
        assertNull(account.state.value.userCode)
        assertEquals("org-test", account.session()?.organization)
        assertTrue(f.requests.last().text().contains("urn:ietf:params:oauth:grant-type:device_code"))
        assertTrue(f.requests.all { it.url.host == "opencode.ai" && it.url.isHttps })
        val restored = f.account()
        f.time = 3_580_000L
        f.replies += 200 to """{"access_token":"fresh","refresh_token":"second","expires_in":3600}"""
        val calls = List(4) { async { restored.session() } }
        calls.forEach { assertEquals("fresh", it.await()?.token) }
        assertEquals("org-test", restored.session()?.organization)
        assertEquals(5, f.requests.size)
        assertTrue(f.requests.last().text().contains("first"))
        f.replies += 503 to ""
        restored.signOut()
        assertTrue(f.requests.last().text().contains("token=second"))
        assertEquals("/console/auth/oauth/revoke", f.requests.last().url.encodedPath)
        assertFalse(f.account().signedIn)
        assertNull(f.stored)
    }

    @Test fun transientFailurePreservesTokensButInvalidGrantClearsThem() = runTest {
        val f = Fixture()
        f.replies += 200 to grant
        f.replies += 200 to authorized
        val account = f.account()
        account.signIn()
        f.replies += 503 to "private response"
        val rejected = checkNotNull(account.session())
        val failure = runCatching { account.onUnauthorized(rejected) }.exceptionOrNull()
        assertTrue(failure is java.io.IOException)
        assertFalse(failure.toString().contains("private response"))
        assertTrue(f.account().signedIn)
        f.replies += 400 to """{"error":"invalid_grant"}"""
        assertNull(account.onUnauthorized(rejected))
        assertFalse(account.signedIn)
        assertNull(f.stored)
        assertEquals(R.string.opencode_sign_in_expired.toString(), account.state.value.error)
    }

    @Test fun unsafeBrowserAndExpiredOrCancelledGrantsNeverSaveCredentials() = runTest {
        val f = Fixture()
        val account = f.account()
        f.replies += 200 to grant.replace("/console/device", "https://example.org/console/device")
        account.signIn()
        assertNull(f.browser)
        assertEquals(R.string.opencode_sign_in_error.toString(), account.state.value.error)
        f.replies += 200 to grant.replace("600", "1")
        account.signIn()
        assertEquals(R.string.opencode_sign_in_expired.toString(), account.state.value.error)
        f.replies += 200 to grant
        val job = launch { account.signIn() }
        testScheduler.runCurrent()
        job.cancelAndJoin()
        assertEquals(OAuthAccountState(), account.state.value)
        assertNull(f.stored)
        assertEquals(3, f.requests.size)
    }

    @Test fun duplicateUnauthorizedAndSameAccountReentryKeepDistinctOwnership() = runTest {
        val f = Fixture()
        val account = f.account()
        f.replies += 200 to grant
        f.replies += 200 to authorized
        account.signIn()
        val sent = checkNotNull(account.session())
        f.replies += 200 to authorized
        val renewed = checkNotNull(account.onUnauthorized(sent))
        assertTrue(sent !== renewed && sent.login === renewed.login)
        assertTrue(renewed === account.onUnauthorized(sent))
        f.replies += 200 to "{}"
        account.signOut()
        f.replies += 200 to grant
        f.replies += 200 to authorized
        account.signIn()
        assertTrue(sent.login !== account.login)
        assertNull(account.session(sent.login))
        assertNull(account.onUnauthorized(renewed))
        assertEquals("sample", account.session()?.token)
        assertEquals(6, f.requests.size)
    }

    @Test fun signingOutDuringDevicePollingPreventsLateGrantAcceptance() = runTest {
        val f = Fixture()
        val account = f.account()
        f.replies += 200 to grant
        f.replies += 200 to authorized
        val job = launch { account.signIn() }
        testScheduler.runCurrent()
        assertEquals("TEST-CODE", account.state.value.userCode)
        account.signOut()
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(OAuthAccountState(), account.state.value)
        assertNull(f.stored)
        assertEquals(1, f.requests.size)
    }
}
