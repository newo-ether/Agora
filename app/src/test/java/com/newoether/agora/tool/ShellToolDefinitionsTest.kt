package com.newoether.agora.tool

import com.newoether.agora.viewmodel.ShellGrant
import com.newoether.agora.viewmodel.ShellToolAccess
import com.newoether.agora.api.ToolFunction
import com.newoether.agora.data.ShellDeviceConfig
import org.junit.Assert.*
import org.junit.Test

class ShellToolDefinitionsTest {
    private val local = "Local Sandbox"
    private val conch = ShellDeviceConfig(name = "Workstation", serverUrl = "http://localhost")
    private val ssh = ShellDeviceConfig(name = "SshHost", type = "ssh", sshHost = "localhost")
    private val standardTools = setOf(
        "shell_job_list", "shell_job_get", "shell_job_wait", "shell_job_stop", "file_view_image",
    )
    private val ordinaryTools = setOf(
        "shell_exec", "file_read", "file_write", "file_edit", "file_multi_edit", "file_glob", "file_grep",
    )
    private val allTools = standardTools + ordinaryTools + setOf("shell_list", "file_transfer")

    private fun context(sandbox: Boolean, vararg devices: ShellDeviceConfig) =
        ShellGrant(shellEnabled = true, sandboxEnabled = sandbox, shellDevices = devices.toList())

    private fun definitions(ctx: ShellGrant): Map<String, ToolFunction> =
        ShellToolDefinitions.build(ShellToolAccess(ctx)).map { it.function }.associateBy { it.name }

    private fun assertShellList(
        defs: Map<String, ToolFunction>,
        allEligible: List<String>,
        standardEligible: List<String>,
        excluded: List<String> = emptyList(),
    ) {
        val description = defs.getValue("shell_list").description
        for (target in allEligible) assertTrue("shell_list is missing $target", description.contains(target))
        for (target in excluded) assertFalse("shell_list exposes $target", description.contains(target))
        val mixed = standardEligible.isNotEmpty() && standardEligible.size < allEligible.size
        assertEquals("shell_list mixed-mode subset note", mixed, description.contains("Durable jobs, images, and transfer:"))
        if (mixed) {
            assertTrue(
                "shell_list must list standard subset",
                description.contains("Durable jobs, images, and transfer: ${standardEligible.joinToString(", ")}."),
            )
        }
    }

    private fun assertServers(
        defs: Map<String, ToolFunction>,
        names: Set<String>,
        eligible: List<String>,
        excluded: List<String> = emptyList(),
    ) {
        for (name in names) {
            val parameters = defs.getValue(name).parameters
            val server = parameters.properties.getValue("server")
            assertEquals("$name server type", "string", server.type)
            assertEquals("$name server requirement", eligible.size > 1, "server" in parameters.required)
            assertEquals("$name omission guidance", eligible.size == 1, server.description.contains("optional"))
            if (eligible.size == 1) {
                assertTrue("$name is missing ${eligible.single()}", server.description.contains(eligible.single()))
            } else {
                assertTrue("$name must point to shell_list", server.description.contains("shell_list"))
                for (target in eligible) assertFalse("$name must not repeat $target", server.description.contains(target))
            }
            for (target in excluded) assertFalse("$name exposes $target", server.description.contains(target))
            assertTrue("$name has undeclared required fields", parameters.properties.keys.containsAll(parameters.required))
        }
    }

    @Test fun disabledAndRevokedDevicesAreHiddenAndCannotBeReachedByOldCalls() = kotlinx.coroutines.test.runTest {
        val disabled = ssh.copy(enabled = false)
        var latest = listOf(conch, disabled)
        val ctx = context(false, conch, disabled).copy(currentShellDevices = { latest })
        val provider = ShellToolProvider()
        val args = """{"server":"Workstation","command":"echo test","timeout_ms":1000}"""
        assertShellList(definitions(ctx), listOf(conch.name), listOf(conch.name), listOf(ssh.name))
        assertFalse(provider.execute("shell_list", "{}", ShellToolAccess(ctx)).contains(ssh.name))
        assertNull(openShellBackend(ssh.name, ShellToolAccess(ctx), null))
        var confirmations = 0
        provider.confirm = { _, _, _, _, _ ->
            confirmations++
            latest = listOf(conch.copy(enabled = false), disabled)
            true
        }
        assertTrue(provider.execute("shell_exec", args, ShellToolAccess(ctx)).contains("denied"))
        assertEquals(1, confirmations)
        assertTrue(definitions(ctx).isEmpty())
        assertTrue(provider.minimalDefinitions(ShellToolAccess(ctx)).isEmpty())
        assertFalse(provider.execute("shell_list", "{}", ShellToolAccess(ctx)).contains(conch.name))
        assertNull(openShellBackend("", ShellToolAccess(ctx), null))
        assertNull(openShellBackend(conch.name.lowercase(), ShellToolAccess(ctx), null, standardOnly = true))
        assertTrue(provider.execute("shell_exec", args, ShellToolAccess(ctx)).contains("error"))
        val transfer = """{"source_server":"Workstation","source_path":"a","destination_server":"Workstation","destination_path":"b"}"""
        assertTrue(provider.execute("file_transfer", transfer, ShellToolAccess(ctx)).contains("Unknown"))
        assertEquals(1, confirmations)
        latest = listOf(conch.copy(id = "substitution"))
        assertTrue(definitions(ctx).isEmpty())
        latest = listOf(conch)
        assertEquals(listOf(conch.name), shellServerNames(ShellToolAccess(ctx)))
    }

    @Test fun localOnlyExposesTheCompleteStandardToolSetWithOptionalServer() {
        val defs = definitions(context(true))
        assertEquals(allTools, defs.keys)
        assertShellList(defs, listOf(local), listOf(local))
        assertServers(defs, standardTools + ordinaryTools, listOf(local))
        assertEquals(listOf("description", "command", "timeout_ms"), defs.getValue("shell_exec").parameters.required)
        assertEquals(listOf("description"), defs.getValue("shell_job_list").parameters.required)
        assertEquals(listOf("job_id", "description"), defs.getValue("shell_job_get").parameters.required)
        assertEquals(listOf("job_id", "timeout_ms", "description"), defs.getValue("shell_job_wait").parameters.required)
        assertEquals(listOf("job_id", "description"), defs.getValue("shell_job_stop").parameters.required)
        assertEquals(listOf("path"), defs.getValue("file_view_image").parameters.required)
    }

    @Test fun localAndConchRequireServerForEveryTargetedTool() {
        val defs = definitions(context(true, conch))
        assertEquals(allTools, defs.keys)
        assertShellList(defs, listOf(local, conch.name), listOf(local, conch.name))
        assertServers(defs, standardTools + ordinaryTools, listOf(local, conch.name))
        assertEquals(listOf("description", "command", "server", "timeout_ms"), defs.getValue("shell_exec").parameters.required)
        assertEquals(listOf("job_id", "description", "server"), defs.getValue("shell_job_get").parameters.required)
        assertEquals(listOf("path", "server"), defs.getValue("file_view_image").parameters.required)
    }

    @Test fun sshAndLocalOnlyRequireServerForOrdinaryTools() {
        val defs = definitions(context(true, ssh))
        assertEquals(allTools, defs.keys)
        assertShellList(defs, listOf(local, ssh.name), listOf(local))
        assertServers(defs, standardTools, listOf(local), listOf(ssh.name))
        assertServers(defs, ordinaryTools, listOf(local, ssh.name))
    }

    @Test fun conchOnlyKeepsOptionalServerWithoutExposingDisabledSandbox() {
        val defs = definitions(context(false, conch))
        assertEquals(allTools, defs.keys)
        assertShellList(defs, listOf(conch.name), listOf(conch.name), listOf(local))
        assertServers(defs, standardTools + ordinaryTools, listOf(conch.name), listOf(local))
    }

    @Test fun sshDoesNotMakeAConchJobOrImageTargetAmbiguous() {
        val defs = definitions(context(false, ssh, conch))
        assertEquals(allTools, defs.keys)
        assertShellList(defs, listOf(ssh.name, conch.name), listOf(conch.name), listOf(local))
        assertServers(defs, standardTools, listOf(conch.name), listOf(local, ssh.name))
        assertServers(defs, ordinaryTools, listOf(ssh.name, conch.name), listOf(local))
        val mixed = definitions(context(true, ssh, conch))
        assertShellList(mixed, listOf(local, ssh.name, conch.name), listOf(local, conch.name))
        assertServers(mixed, standardTools, listOf(local, conch.name), listOf(ssh.name))
    }

    @Test fun sshOnlyDoesNotExposeUnsupportedJobOrImageTools() {
        val defs = definitions(context(false, ssh))
        assertEquals(allTools - standardTools, defs.keys)
        assertShellList(defs, listOf(ssh.name), emptyList(), listOf(local, conch.name))
        assertServers(defs, ordinaryTools, listOf(ssh.name), listOf(local, conch.name))
    }

    @Test fun disabledShellAndNoEligibleServersExposeNoTools() {
        assertTrue(definitions(context(false)).isEmpty())
        assertTrue(definitions(context(true, conch).copy(shellEnabled = false)).isEmpty())
    }

    @Test fun executionDescriptionsPromiseTheSameLocalAndConchWaitAndRetentionSemantics() {
        val defs = definitions(context(true, conch))
        val command = defs.getValue("shell_exec")
        val timeout = command.parameters.properties.getValue("timeout_ms").description
        val background = command.parameters.properties.getValue("background").description
        for (text in listOf(command.description, timeout, background)) {
            assertTrue(text.contains(local))
            assertTrue(text.contains("Conch"))
        }
        assertTrue(command.description.contains("independently of"))
        assertTrue(command.description.contains("app process death"))
        assertTrue(command.description.contains("interrupted"))
        assertTrue(command.description.contains("never replayed"))
        assertFalse(command.description.contains("64KB"))
        assertFalse(command.description.contains("32KB"))

        assertTrue(timeout.contains("job_id"))
        assertTrue(timeout.contains("295000ms"))
        assertTrue(timeout.contains("same durable job"))
        assertTrue(timeout.contains("never killed or restarted"))

        assertTrue(background.contains("job_id"))
        assertTrue(background.contains("immediately"))
        assertFalse(background.contains("independently of"))
        assertFalse(background.contains("app process death"))
        assertFalse(background.contains("never replayed"))

        for (name in standardTools) {
            assertTrue("$name must describe local support", defs.getValue(name).description.contains(local))
            assertTrue("$name must describe Conch support", defs.getValue(name).description.contains("Conch"))
        }
        val wait = defs.getValue("shell_job_wait")
        assertTrue(wait.description.contains("leaves the job running"))
        assertTrue(wait.description.contains("shell_job_wait again"))
        assertFalse(wait.description.contains("shell-style output block"))
        assertFalse(wait.parameters.properties.getValue("timeout_ms").description.contains("shell_job_wait again"))
        assertTrue(wait.parameters.properties.keys.containsAll(listOf("head_lines", "tail_lines")))

        val transfer = defs.getValue("file_transfer")
        assertFalse(transfer.description.contains("parent must exist"))
        assertFalse(transfer.description.contains("defaults to false"))
        assertTrue(transfer.parameters.properties.getValue("destination_path").description.contains("parent directory must exist"))
        assertTrue(transfer.parameters.properties.getValue("overwrite").description.contains("default false"))

        val write = defs.getValue("file_write")
        assertFalse(write.description.contains("1MB"))
        assertTrue(write.parameters.properties.getValue("content").description.contains("1MB"))
        for (name in listOf("file_write", "file_edit", "file_multi_edit", "file_glob", "file_grep")) {
            assertFalse("$name must not repeat server host boilerplate", defs.getValue(name).description.contains("shell server or local sandbox"))
        }
        for (name in defs.keys.filter { it.startsWith("shell_") }) {
            assertTrue("$name requires description", "description" in defs.getValue(name).parameters.required)
        }
    }
}
