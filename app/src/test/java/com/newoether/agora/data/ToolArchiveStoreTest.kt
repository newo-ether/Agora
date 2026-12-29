package com.newoether.agora.data

import androidx.datastore.preferences.core.edit
import com.newoether.agora.util.SecretCrypto
import io.mockk.every
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import org.junit.Assert.*
import org.junit.Test

/** Real isolated preference files. These records never create network clients. */
class ToolArchiveStoreTest {
    private val shell = ShellDeviceConfig(
        id = "lab", name = "Lab", serverUrl = "https://first.invalid", apiKey = "fixture-one",
    )
    private val mcp = McpServerConfig(
        id = "notes", name = "Notes", url = "https://first.invalid", headers = mapOf("Example" to "fixture-two"),
    )
    private val movedShell = shell.copy(serverUrl = "https://second.invalid").withoutSecrets()
    private val movedMcp = mcp.copy(url = "https://second.invalid").withoutSecrets()
    private fun settings(device: ShellDeviceConfig = movedShell, server: McpServerConfig = movedMcp) =
        buildJsonObject {
            put("shellDevices", Json.encodeToJsonElement(listOf(device)))
            put("mcpServers", Json.encodeToJsonElement(listOf(server)))
        }

    private suspend fun SettingsManager.seed() {
        assertTrue(tools.shell.add(shell))
        assertTrue(tools.mcp.add(this@ToolArchiveStoreTest.mcp))
    }

    @Test fun settingsAloneCannotMoveCredentialsToAnotherAddress() = runTest {
        withFileSettings { manager, _ ->
            manager.seed()
            for (replace in listOf(false, true)) {
                val warnings = PortableSettingsArchive.restoreFromJsonObject(
                    settings(), manager, replace, false, null,
                ) { it }
                assertEquals(listOf(shell), manager.tools.shell.shellDevices.first())
                assertEquals(listOf(mcp), manager.tools.mcp.mcpServers.first())
                assertTrue(warnings.isNotEmpty())
            }
        }
    }

    @Test fun aKeysOnlyDecisionChecksIdentityAndDestinationFromTheSameArchive() = runTest {
        withFileSettings { manager, _ ->
            manager.seed()
            val imported = NativeBackupSecrets(
                shellDevices = mapOf(shell.id to ShellDeviceSecrets(apiKey = "incoming")),
                mcpHeaders = mapOf(mcp.id to mapOf("Example" to "incoming")),
            )
            for (replace in listOf(false, true)) {
                val warnings = NativeBackupSecretsPolicy.restore(imported, manager, replace, archiveSettings = settings())
                assertEquals(listOf(shell), manager.tools.shell.shellDevices.first())
                assertEquals(listOf(mcp), manager.tools.mcp.mcpServers.first())
                assertTrue(warnings.isNotEmpty())
            }
        }
    }

    @Test fun unreadableDeviceDataSurvivesAnUnrelatedMerge() = runTest {
        withFileSettings { manager, context ->
            context.dataStore.edit { it[SHELL_DEVICES_JSON] = "{" }
            NativeBackupSecretsPolicy.restore(NativeBackupSecrets(), manager, replace = false)
            assertEquals("{", context.dataStore.data.first()[SHELL_DEVICES_JSON])
        }
    }

    @Test fun bothCategoriesExportOneRevisionEvenIfAnEditorRepointsTheDevice() = runTest {
        withFileSettings { manager, _ ->
            manager.seed()
            val before = manager.tools.archive.capture()
            assertTrue(manager.tools.shell.update(shell, movedShell.copy(apiKey = "updated")))
            assertTrue(manager.tools.mcp.replace(mcp, movedMcp.copy(headers = mapOf("Example" to "updated"))))
            val structural = PortableSettingsArchive.toJsonObject(manager, false, toolSettings = before.settings)
            assertEquals(settings(shell.withoutSecrets(), mcp.withoutSecrets())["shellDevices"], structural["shellDevices"])
            assertEquals(settings(shell.withoutSecrets(), mcp.withoutSecrets())["mcpServers"], structural["mcpServers"])
            assertFalse(structural.toString().contains("fixture-"))
            val credentials = NativeBackupSecretsPolicy.capture(manager, tools = before)
            assertEquals(shell.apiKey, credentials.shellDevices.getValue(shell.id).apiKey)
            assertEquals(mcp.headers, credentials.mcpHeaders[mcp.id])
        }
    }

    @Test fun explicitReplacementInstallsOnlyTheSelectedSecretsAtNewAddresses() = runTest {
        withFileSettings { manager, _ ->
            manager.seed()
            val secrets = NativeBackupSecrets(
                shellDevices = mapOf(shell.id to ShellDeviceSecrets(apiKey = "incoming")),
                mcpHeaders = mapOf(mcp.id to mapOf("Example" to "incoming")),
            )
            val warnings = PortableSettingsArchive.restoreFromJsonObject(
                settings(), manager, true, false, null, toolKeys = ToolKeyImport(secrets, true),
            ) { it }
            assertTrue(warnings.isEmpty())
            val after = manager.tools.archive.capture()
            assertEquals(listOf(movedShell.copy(apiKey = "incoming")), after.devices)
            assertEquals(listOf(movedMcp.copy(headers = mapOf("Example" to "incoming"))), after.servers)
        }
    }

    @Test fun keyMergeRejectsChangedPinsUsersTransportsOrMissingOwners() = runTest {
        withFileSettings { manager, _ ->
            val ssh = shell.copy(type = "ssh", sshHost = "host.invalid", sshHostKey = "pinned", sshPassword = "local")
            assertTrue(manager.tools.shell.add(ssh))
            assertTrue(manager.tools.mcp.add(mcp))
            val keys = ToolKeyImport(NativeBackupSecrets(
                shellDevices = mapOf(ssh.id to ShellDeviceSecrets(sshPassword = "incoming")),
                mcpHeaders = mapOf(mcp.id to mapOf("Example" to "incoming")),
            ), false)
            for (source in listOf(ssh.copy(sshUser = "other"), ssh.copy(sshHostKey = ""), ssh.copy(sshPort = 23),
                ssh.copy(id = "other"), ssh.copy(type = "conch"))) {
                val warnings = mutableListOf<String>()
                val incoming = settings(source.withoutSecrets(), mcp.withoutSecrets().copy(transport = McpTransportType.SSE))
                manager.tools.archive.restore(incoming, null, false, keys, warnings)
                assertEquals(2, warnings.size)
                val after = manager.tools.archive.capture()
                assertEquals(listOf(ssh), after.devices)
                assertEquals(listOf(mcp), after.servers)
            }
        }
    }

    @Test fun malformedOrAmbiguousImportsAndFailedSecondWriteLeaveBothRecordsIntact() = runTest {
        withFileSettings { manager, context ->
            every { SecretCrypto.encrypt(any()) } answers { "fixture:" + firstArg<String>() }
            every { SecretCrypto.decrypt(any()) } answers { firstArg<String>().removePrefix("fixture:") }
            every { SecretCrypto.isEncrypted(any()) } answers { firstArg<String>().startsWith("fixture:") }
            manager.seed()
            val before = context.dataStore.data.first()
            val keys = ToolKeyImport(NativeBackupSecrets(), true)
            val invalid = buildJsonObject { put("shellDevices", Json.encodeToJsonElement("bad-record")) }
            val duplicate = buildJsonObject { put("shellDevices", Json.encodeToJsonElement(listOf(shell, movedShell))) }
            for (obj in listOf(invalid, duplicate)) {
                val error = runCatching { manager.tools.archive.restore(obj, true, false, keys, mutableListOf()) }.exceptionOrNull()
                assertTrue(error is IllegalArgumentException)
                assertFalse(error?.message.orEmpty().contains("bad-record"))
                assertEquals(before, context.dataStore.data.first())
            }
            every { SecretCrypto.encrypt(any()) } answers {
                val value = firstArg<String>()
                if (value.contains(mcp.id)) value else "fixture:" + value
            }
            val error = runCatching {
                manager.tools.archive.restore(settings(), true, false, keys, mutableListOf())
            }.exceptionOrNull()
            assertTrue(error is IllegalStateException)
            assertEquals(before, context.dataStore.data.first())
        }
    }

    @Test fun aConcurrentAdditionCannotBeDiscardedByAKeyMerge() = runTest {
        withFileSettings { manager, _ ->
            manager.seed()
            val merge = ToolKeyImport(NativeBackupSecrets(
                shellDevices = mapOf(shell.id to ShellDeviceSecrets(apiKey = "incoming")),
                mcpHeaders = mapOf(mcp.id to mapOf("Example" to "incoming")),
            ), false)
            val extra = shell.copy(id = "other", name = "Other")
            val server = mcp.copy(id = "extra", name = "Extra")
            coroutineScope {
                launch { manager.tools.archive.restore(null, null, false, merge, mutableListOf()) }
                launch { assertTrue(manager.tools.shell.add(extra)) }
                launch { assertTrue(manager.tools.mcp.add(server)) }
            }
            val after = manager.tools.archive.capture()
            assertEquals(listOf(shell.copy(apiKey = "incoming"), extra), after.devices)
            assertEquals(listOf(mcp.copy(headers = mapOf("Example" to "incoming")), server), after.servers)
        }
    }
}
