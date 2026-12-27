package com.newoether.agora.data

import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.util.Constants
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
    fun exactHttpsHostIsRequiredEvenWhenSavingAnOutdatedDraft() = runTest {
        val draft = newProviderEditorDraft("1h").copy(name = "Work", baseUrl = url, userCaHost = host)
        assertEquals(host, providerHttpsHost(url))
        assertEquals(host, draft.withBaseUrl("https://gateway.example/other").userCaHost)
        for (other in listOf("http://gateway.example", "https://gateway.example.evil",
            "https://sub.gateway.example", "https://gateway.example@wrong.example", "", "gateway.example")) {
            assertNull(draft.withBaseUrl(other).userCaHost)
        }
        withImageQualityTestSettings { manager, _ ->
            assertEquals(ProviderEditorCommitResult.SAVED, manager.providerEditorStore.create(
                draft.copy(baseUrl = "https://other.example"),
            ))
            assertTrue(manager.providerCertificates.first().isEmpty())
        }
    }

    @Test
    fun sharedHostDoesNotTransferConsentAndRevokingStopsAnAdmittedRequest() = runTest {
        withImageQualityTestSettings { manager, context ->
            val draft = newProviderEditorDraft("1h").copy(name = "First", baseUrl = url, userCaHost = host)
            val editor = manager.providerEditorStore
            assertTrue(manager.providerCertificates.first().isEmpty())
            assertEquals(ProviderEditorCommitResult.SAVED, editor.create(draft))
            assertEquals(ProviderEditorCommitResult.SAVED, editor.create(draft.copy(name = "Second", userCaHost = null)))
            val grants = MutableStateFlow(SettingsManager(context).providerCertificates.first())
            val settings = mockk<SettingsRepository>()
            every { settings.providerCertificates } returns grants
            assertNull(settings.userCaFor("Second"))
            val approved = requireNotNull(settings.userCaFor("First"))
            assertTrue(approved.permits(true, host))
            assertFalse(approved.permits(false, host))
            assertFalse(approved.permits(true, "sub.$host"))
            assertEquals(ProviderEditorCommitResult.NAME_CONFLICT, editor.commit("First", draft.copy(name = "Second")))
            assertEquals(grants.value, manager.providerCertificates.first())
            assertEquals(ProviderEditorCommitResult.SAVED, editor.commit("First", draft.copy(name = "Renamed")))
            grants.value = manager.providerCertificates.first()
            assertFalse(approved.permits(true, host))
            val renamed = requireNotNull(settings.userCaFor("Renamed"))
            assertTrue(renamed.permits(true, host))
            assertEquals(ProviderEditorCommitResult.SAVED, editor.commit("Renamed", draft.copy(name = "Renamed", userCaHost = null)))
            grants.value = manager.providerCertificates.first()
            assertFalse(renamed.permits(true, host))
        }
    }

    @Test
    fun portableDataCannotEnableConsentAndChangingAwayThenBackDoesNotRestoreIt() = runTest {
        withImageQualityTestSettings { manager, _ ->
            val name = Constants.PROVIDER_OPENAI
            val draft = newProviderEditorDraft("1h").copy(name = name, baseUrl = url, userCaHost = host)
            val editor = manager.providerEditorStore
            assertEquals(ProviderEditorCommitResult.SAVED, editor.commit(name, draft))
            assertEquals(host, manager.providerCertificates.first()[name]?.host)
            val archive = PortableSettingsArchive.toJsonObject(manager, false)
            assertFalse(archive.toString().contains("userCaHost", ignoreCase = true))
            assertFalse(archive.containsKey(PROVIDER_USER_CA_HOSTS.name))
            manager.saveProviderBaseUrls(mapOf(name to "https://other.example"))
            manager.saveProviderBaseUrl(name, url)
            assertTrue(manager.providerCertificates.first().isEmpty())
            assertEquals(ProviderEditorCommitResult.SAVED, editor.commit(name, draft))
            manager.providerListStore.removeBuiltIn(name)
            assertTrue(manager.providerCertificates.first().isEmpty())
            assertEquals(ProviderEditorCommitResult.SAVED, editor.commit(name, draft))
            val untrusted = Json.parseToJsonElement("""{"provider_user_ca_hosts":{"builtin:OpenAI":"gateway.example"}}""")
            val imported = JsonObject(archive + (untrusted as JsonObject))
            PortableSettingsArchive.restoreFromJsonObject(imported, manager, true, false, null) { it }
            assertTrue(manager.providerCertificates.first().isEmpty())
        }
    }
}
