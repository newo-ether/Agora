package com.newoether.agora.data

import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.util.Constants
import androidx.datastore.preferences.core.edit
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test

class ProviderCertificateSettingsTest {
    private val url = "https://Gateway.Example:8443/v1"
    private val host = "gateway.example"

    @Test
    fun legacyGrantNeverExpandsToGlobalPermissionAndAnExplicitChoicePersists() = runTest {
        withImageQualityTestSettings { manager, context ->
            context.dataStore.edit { it[PROVIDER_USER_CA_HOSTS] = """{"builtin:OpenAI":"gateway.example"}""" }
            manager.modelPreferenceStore.saveProviderBaseUrl(Constants.PROVIDER_OPENAI, url)
            assertFalse(manager.trustUserCertificates.first())
            assertTrue(manager.providerCertificates.first().isEmpty())
            manager.saveTrustUserCertificates(true)
            val restored = SettingsManager(context)
            assertTrue(restored.trustUserCertificates.first())
            assertNull(context.dataStore.data.first()[PROVIDER_USER_CA_HOSTS])
            val grants = restored.providerCertificates.first()
            assertEquals(host, grants[Constants.PROVIDER_OPENAI]?.host)
            assertEquals("api.deepseek.com", grants[Constants.PROVIDER_DEEPSEEK]?.host)
            assertEquals("api.anthropic.com", grants[Constants.PROVIDER_ANTHROPIC]?.host)
            assertFalse(Constants.PROVIDER_CHATGPT in grants)
            assertFalse(Constants.PROVIDER_DEEPSEEK_ACCOUNT in grants)
            assertFalse(Constants.PROVIDER_OPENCODE_ACCOUNT in grants)
            for (other in listOf("http://gateway.example", "https://gateway.example@wrong.example", "gateway.example")) {
                assertNull(providerHttpsHost(other))
                manager.modelPreferenceStore.saveProviderBaseUrl(Constants.PROVIDER_OPENAI, other)
                assertFalse(Constants.PROVIDER_OPENAI in manager.providerCertificates.first())
            }
        }
    }

    @Test
    fun sharedHostFollowsGlobalChoiceButHostChangesRevokeAnAdmittedRequest() = runTest {
        withImageQualityTestSettings { manager, _ ->
            val draft = newProviderEditorDraft("1h").copy(name = "First", baseUrl = url)
            val editor = manager.providerEditorStore
            assertEquals(ProviderEditorCommitResult.SAVED, editor.create(draft))
            manager.saveTrustUserCertificates(true)
            assertEquals(ProviderEditorCommitResult.SAVED, editor.create(draft.copy(name = "Second")))
            val grants = MutableStateFlow(manager.providerCertificates.first())
            val settings = mockk<SettingsRepository>()
            every { settings.providerCertificates } returns grants
            val approved = requireNotNull(settings.userCaFor("First"))
            val other = requireNotNull(settings.userCaFor("Second"))
            assertTrue(approved.permits(true, host))
            assertFalse(approved.permits(false, host))
            assertFalse(approved.permits(true, "sub.$host"))
            assertFalse(approved.permits(true, "$host.evil"))
            manager.modelPreferenceStore.saveProviderBaseUrl("First", "https://other.example")
            grants.value = manager.providerCertificates.first()
            assertFalse(approved.permits(true, host))
            assertTrue(requireNotNull(settings.userCaFor("First")).permits(true, "other.example"))
            assertTrue(other.permits(true, host))
            manager.saveTrustUserCertificates(false)
            grants.value = manager.providerCertificates.first()
            assertFalse(other.permits(true, host))
            assertTrue(grants.value.isEmpty())
        }
    }

    @Test
    fun portableDataCannotExportOrEnableTrust() = runTest {
        withImageQualityTestSettings { manager, _ ->
            manager.saveTrustUserCertificates(true)
            val archive = PortableSettingsArchive.toJsonObject(manager, false)
            assertFalse(archive.containsKey(TRUST_USER_CERTIFICATES.name))
            assertFalse(archive.containsKey(PROVIDER_USER_CA_HOSTS.name))
            val untrusted = Json.parseToJsonElement("""{"trust_user_certificates":true,"trustUserCertificates":true,
                "provider_user_ca_hosts":{"builtin:OpenAI":"gateway.example"}}""")
            val imported = JsonObject(archive + (untrusted as JsonObject))
            PortableSettingsArchive.restoreFromJsonObject(imported, manager, true, false, null) { it }
            assertTrue(manager.providerCertificates.first().isEmpty())
            assertFalse(manager.trustUserCertificates.first())
        }
    }
}
