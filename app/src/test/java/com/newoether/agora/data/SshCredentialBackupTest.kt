package com.newoether.agora.data

import com.newoether.agora.util.SecretCrypto
import io.mockk.*
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test

class SshCredentialBackupTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val local = ShellDeviceConfig(
        id = "stable-device", name = "Renamed server", type = "ssh", sshAuthMode = SSH_AUTH_PRIVATE_KEY,
        sshPrivateKeyName = "id_rsa", sshPrivateKey = "local-key", sshKeyPassphrase = "local-passphrase",
        sshPassword = "local-password", apiKey = "local-api-key",
    )

    @Test
    fun absentAuthenticationFieldStillMeansPassword() {
        val legacy = json.decodeFromString<ShellDeviceConfig>("""{"name":"legacy","type":"ssh","sshPassword":"secret"}""")
        assertEquals(SSH_AUTH_PASSWORD, legacy.sshAuthMode)
        assertEquals("secret", legacy.sshPassword)
        assertEquals("", legacy.sshPrivateKey)
    }

    @Test
    fun captureUsesStableIdsAndSecretRestoreHonorsMergeReplaceAndLegacyRecords() = runTest {
        withDevices(listOf(local, local.copy(id = "unmatched", name = "Other"))) { manager ->
            suspend fun devices() = manager.shellDeviceStore.shellDevices.first()
            val capture = NativeBackupSecretsPolicy.capture(manager)
            assertEquals("local-key", capture.shellDevices.getValue(local.id).sshPrivateKey)
            assertFalse(capture.shellDevices.containsKey(local.name))
            val imported = NativeBackupSecrets(shellDevices = mapOf(
                local.id to ShellDeviceSecrets(sshPrivateKey = "imported-key", sshKeyPassphrase = "imported-passphrase"),
                "orphan" to ShellDeviceSecrets(sshPrivateKey = "orphan-key"),
            ))
            val warnings = NativeBackupSecretsPolicy.restore(imported, manager, replace = false)
            assertEquals("imported-key", devices().first().sshPrivateKey)
            assertEquals("imported-passphrase", devices().first().sshKeyPassphrase)
            assertEquals("local-key", devices().last().sshPrivateKey)
            assertTrue(warnings.single().contains("1 shell credential"))
            assertEquals(2, devices().size)
            val old = json.decodeFromString<NativeBackupSecrets>("""{"shellDevices":{"stable-device":{"sshPassword":"old-password"}}}""")
            NativeBackupSecretsPolicy.restore(old, manager, replace = false)
            assertEquals("imported-key", devices().first().sshPrivateKey)
            assertEquals("imported-passphrase", devices().first().sshKeyPassphrase)
            assertEquals("old-password", devices().first().sshPassword)
            NativeBackupSecretsPolicy.restore(old, manager, replace = true)
            assertEquals("", devices().first().sshPrivateKey)
            assertEquals("", devices().first().sshKeyPassphrase)
            assertEquals("", devices().last().sshPrivateKey)
            manager.seed(listOf(local))
            val legacy = NativeBackupSecrets(shellApiKeys = mapOf(local.name to "legacy-api-key"))
            NativeBackupSecretsPolicy.restore(legacy, manager, replace = false)
            assertEquals("local-key", devices().single().sshPrivateKey)
            assertEquals("legacy-api-key", devices().single().apiKey)
            NativeBackupSecretsPolicy.restore(legacy, manager, replace = true)
            assertEquals("", devices().single().sshPrivateKey)
            assertEquals("", devices().single().sshKeyPassphrase)
        }
    }

    @Test
    fun explicitEmptySecretClearsButAnAbsentFieldPreservesDuringMerge() = runTest {
        withDevices(listOf(local)) { manager ->
            suspend fun devices() = manager.shellDeviceStore.shellDevices.first()
            NativeBackupSecretsPolicy.restore(
                NativeBackupSecrets(shellDevices = mapOf(local.id to ShellDeviceSecrets(sshPrivateKey = "", sshKeyPassphrase = ""))),
                manager, replace = false,
            )
            assertEquals("", devices().single().sshPrivateKey)
            assertEquals("", devices().single().sshKeyPassphrase)
        }
    }

    @Test
    fun structuralImportNeverAcceptsPrivateKeyBytesEvenUnderLegacySecretPermission() = runTest {
        withDevices(listOf(local)) { manager ->
            suspend fun devices() = manager.shellDeviceStore.shellDevices.first()
            val malicious = local.copy(sshPrivateKey = "settings-key", sshKeyPassphrase = "settings-passphrase")
            val archive = json.parseToJsonElement("""{"shellDevices":${json.encodeToString(listOf(malicious))}}""") as JsonObject
            for (replace in listOf(false, true)) {
                for (legacy in listOf(false, true)) {
                    manager.seed(listOf(local))
                    PortableSettingsArchive.restoreFromJsonObject(archive, manager, replace, legacy, null) { it }
                    assertEquals("local-key", devices().single().sshPrivateKey)
                    assertEquals("local-passphrase", devices().single().sshKeyPassphrase)
                    assertEquals(SSH_AUTH_PRIVATE_KEY, devices().single().sshAuthMode)
                    manager.seed(emptyList())
                    PortableSettingsArchive.restoreFromJsonObject(archive, manager, replace, legacy, null) { it }
                    assertEquals("", devices().single().sshPrivateKey)
                    assertEquals("", devices().single().sshKeyPassphrase)
                }
            }
        }
    }

    @Test
    fun keyBearingCompositeRequiresEncryptedEnvelopeAndRoundTripsInsideIt() {
        mockkObject(SecretCrypto)
        try {
            every { SecretCrypto.encrypt(any()) } answers { firstArg<String>() }
            every { SecretCrypto.isEncrypted(any()) } answers { firstArg<String>().startsWith("enc:v1:") }
            assertTrue(runCatching { encryptShellDevices(listOf(local), json) }.isFailure)
            every { SecretCrypto.encrypt(any()) } answers { "enc:v1:" + firstArg<String>().reversed() }
            every { SecretCrypto.decrypt(any()) } answers { firstArg<String>().removePrefix("enc:v1:").reversed() }
            val stored = encryptShellDevices(listOf(local), json)
            assertFalse(stored.contains("local-key"))
            val preferences = androidx.datastore.preferences.core.mutablePreferencesOf(SHELL_DEVICES_JSON to stored)
            assertEquals(listOf(local), decodeEncryptedShellDevices(preferences, json))
        } finally {
            unmockkObject(SecretCrypto)
        }
    }

    private suspend fun SettingsManager.seed(devices: List<ShellDeviceConfig>) {
        context.dataStore.edit { it.writeShellDevices(devices, json) }
    }

    private suspend fun withDevices(
        initial: List<ShellDeviceConfig>,
        block: suspend (SettingsManager) -> Unit,
    ) = withFileSettings { manager, _ ->
        every { SecretCrypto.encrypt(any()) } answers { "fixture:" + firstArg<String>() }
        every { SecretCrypto.decrypt(any()) } answers { firstArg<String>().removePrefix("fixture:") }
        every { SecretCrypto.isEncrypted(any()) } answers { firstArg<String>().startsWith("fixture:") }
        manager.seed(initial)
        block(manager)
    }
}
