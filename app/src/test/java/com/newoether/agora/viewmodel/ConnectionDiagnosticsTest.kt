package com.newoether.agora.viewmodel

import com.newoether.agora.data.ShellDeviceConfig
import com.newoether.agora.data.SSH_AUTH_PRIVATE_KEY
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionDiagnosticsTest {
    @Test
    fun blankSshHostFailsBeforeCreatingSession() = runTest {
        var created = false
        val verifier = SshHostKeyVerifier(
            createSession = { _ ->
                created = true
                error("unexpected")
            },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        val result = verifier.verify(ShellDeviceConfig(name = "SSH", sshHost = " ", sshUser = "user", sshPassword = "password"))

        assertEquals("Host is empty", result.exceptionOrNull()?.message)
        assertFalse(created)
    }

    @Test
    fun sshProbeUsesRootDefaultReturnsFingerprintAndAlwaysCloses() = runTest {
        val calls = mutableListOf<String>()
        val verifier = SshHostKeyVerifier(
            createSession = { device ->
                calls += "${device.sshHost}:${device.sshPort}:${device.sshUser}:${device.sshPassword}"
                HostKeyCaptureSession(
                    probe = { calls += "probe" },
                    capturedHostKey = { "key" },
                    close = { calls += "close" },
                )
            },
            fingerprint = { "fingerprint:$it" },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        val result = verifier.verify(ShellDeviceConfig(name = "SSH", sshHost = "host", sshPort = 2222, sshUser = "", sshPassword = "secret"))

        assertEquals("key" to "fingerprint:key", result.getOrNull())
        assertEquals(listOf("host:2222:root:secret", "probe", "close"), calls)
    }

    @Test
    fun sshAuthenticationFailureStillAcceptsCapturedKey() = runTest {
        var closed = false
        val verifier = SshHostKeyVerifier(
            createSession = { _ ->
                HostKeyCaptureSession(
                    probe = { throw IllegalStateException("auth") },
                    capturedHostKey = { "key" },
                    close = { closed = true },
                )
            },
            fingerprint = { "fingerprint" },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        val result = verifier.verify(ShellDeviceConfig(name = "SSH", sshHost = "host", sshUser = "user", sshPassword = "bad"))

        assertTrue(result.isSuccess)
        assertTrue(closed)
    }

    @Test
    fun missingSshKeyFailsAfterClosingSession() = runTest {
        var closed = false
        val verifier = SshHostKeyVerifier(
            createSession = { _ ->
                HostKeyCaptureSession(
                    probe = {},
                    capturedHostKey = { null },
                    close = { closed = true },
                )
            },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        val result = verifier.verify(ShellDeviceConfig(name = "SSH", sshHost = "host", sshUser = "user", sshPassword = "password"))

        assertEquals(
            "Could not reach host or no host key presented",
            result.exceptionOrNull()?.message,
        )
        assertTrue(closed)
    }

    @Test
    fun sshProbePreservesPrivateKeySelectionAndCancellationCloses() = runTest {
        val device = ShellDeviceConfig(
            name = "SSH", sshHost = "host", sshAuthMode = SSH_AUTH_PRIVATE_KEY,
            sshPrivateKey = "private-key", sshKeyPassphrase = "passphrase",
        )
        var received: ShellDeviceConfig? = null
        var closed = false
        val verifier = SshHostKeyVerifier(
            createSession = {
                received = it
                HostKeyCaptureSession(
                    probe = { throw CancellationException("cancelled") },
                    capturedHostKey = { "must not be accepted" },
                    close = { closed = true },
                )
            },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )
        val error = runCatching { verifier.verify(device) }.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertEquals(device, received)
        assertTrue(closed)
    }

    @Test
    fun embeddingProbeUsesExplicitConnectionAndReportsDimension() = runTest {
        val calls = mutableListOf<List<String>>()
        val tester = RemoteEmbeddingConnectionTester(
            computeEmbedding = { text, key, model, url ->
                calls += listOf(text, key, model, url)
                floatArrayOf(1f, 2f, 3f)
            },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        val result = tester.test("model", "https://base", "key")

        assertEquals("OK (dim=3)", result)
        assertEquals(
            listOf(listOf("test connection", "key", "model", "https://base")),
            calls,
        )
    }

    @Test
    fun embeddingProbePreservesKeylessEndpointsAndFailureMessages() = runTest {
        var result: FloatArray? = null
        var failure: Exception? = null
        val calls = mutableListOf<Pair<String, String>>()
        val tester = RemoteEmbeddingConnectionTester(
            computeEmbedding = { _, key, _, url ->
                calls += key to url
                failure?.let { throw it }
                result
            },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        assertEquals(
            "Request failed. Check API key, URL, and model name.",
            tester.test("model", "http://localhost:11434/v1", ""),
        )
        failure = IllegalStateException("network")
        assertEquals("network", tester.test("model", "http://localhost:11434/v1", ""))
        failure = Exception()
        assertEquals("Error", tester.test("model", "http://localhost:11434/v1", ""))
        assertEquals(
            listOf(
                "" to "http://localhost:11434/v1",
                "" to "http://localhost:11434/v1",
                "" to "http://localhost:11434/v1",
            ),
            calls,
        )
    }
}
