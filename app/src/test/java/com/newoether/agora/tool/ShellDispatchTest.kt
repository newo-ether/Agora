package com.newoether.agora.tool

import com.newoether.agora.data.ShellDeviceConfig
import com.newoether.agora.viewmodel.ShellGrant
import com.newoether.agora.viewmodel.ShellToolAccess
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** A progress collector runs between UI approval and dispatch. Both transports are synthetic. */
class ShellDispatchTest {
    private val device = ShellDeviceConfig(name = "fixture", serverUrl = "https://fixture.invalid")
    private val ssh = device.copy(type = "ssh", serverUrl = "", sshHost = "fixture.invalid")

    @Test fun disabledConchDeviceCannotStartAnAlreadyApprovedCommand() =
        exercise(device, device.copy(enabled = false), expectedDispatches = 0)

    @Test fun replacedSshIdentityCannotRunAnAlreadyApprovedCommand() =
        exercise(ssh, ssh.copy(sshHostKey = "changed"), expectedDispatches = 0)

    @Test fun unchangedConchDeviceReceivesExactlyOneApprovedCommand() =
        exercise(device, device.copy(), expectedDispatches = 1)

    @Test fun unchangedSshDeviceReceivesExactlyOneApprovedCommand() =
        exercise(ssh, ssh.copy(), expectedDispatches = 1)

    private fun exercise(original: ShellDeviceConfig, afterProgress: ShellDeviceConfig, expectedDispatches: Int) = runTest {
        var live = listOf(original)
        val access = ShellToolAccess(ShellGrant(
            shellEnabled = true, shellDevices = live, currentShellDevices = { live },
        ))
        val events = mutableListOf<String>()
        val provider = ShellToolProvider().apply {
            confirm = { _, _, _, _, _ -> events += "approved"; true }
        }
        val arguments = """{"server":"fixture","command":"synthetic","timeout_ms":1000}"""
        mockkConstructor(ConchBackend::class, SshBackend::class)
        try {
            coEvery { anyConstructed<ConchBackend>().startJob(any(), any(), any(), any()) } returns
                """{"error":"synthetic job refused"}"""
            every { anyConstructed<SshBackend>().executeCommandEvents(any(), any(), any()) } returns
                flowOf(ToolExecutionEvent.Completed("""{"exit_code":0,"output":"synthetic"}"""))
            every { anyConstructed<SshBackend>().close() } just Runs
            val completed = mutableListOf<ToolExecutionResult>()
            provider.executeEvents("shell_exec", arguments, access).collect { event ->
                when (event) {
                    is ToolExecutionEvent.Progress -> {
                        events += "progress"
                        live = listOf(afterProgress)
                    }
                    is ToolExecutionEvent.Completed -> completed += event.result
                    else -> Unit
                }
            }
            assertEquals(listOf("approved", "progress"), events)
            coVerify(exactly = if (original.type == "conch") expectedDispatches else 0) {
                anyConstructed<ConchBackend>().startJob(any(), any(), any(), any())
            }
            verify(exactly = if (original.type == "ssh") expectedDispatches else 0) {
                anyConstructed<SshBackend>().executeCommandEvents(any(), any(), any())
            }
            val result = completed.single()
            if (expectedDispatches == 0) assertTrue(result.text.contains("disabled or changed"))
        } finally {
            unmockkConstructor(ConchBackend::class, SshBackend::class)
        }
    }
}
