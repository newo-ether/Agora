package com.newoether.agora.remote

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/** Empty isolated DesktopRuntime + native pipe + private worker + encrypted gateway, never personal sessions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class FiloComposerLiveTest {
    @Test fun draftAndLiveModelControlsRoundTripThroughTheNativeOwner() = runBlocking {
        val file = System.getenv("FILO_TEST_INTEROP_FILE")
        assumeTrue(!file.isNullOrBlank() && System.getenv("FILO_TEST_NATIVE_SOURCE") == "agora-desktop" &&
            System.getenv("FILO_TEST_NATIVE_DISPOSABLE") == "1" && System.getenv("FILO_TEST_NATIVE_COMPOSER") == "1")
        val (address, secret) = File(file!!).readLines()
        require(address.startsWith("http://127.0.0.1:"))
        val root = FiloClient(address, secret)
        root.connect()
        val info = root.adapters.orEmpty().single { it.id == "agora-desktop" }
        assertEquals(RemoteDeviceStatus.CONNECTED, info.status)
        assertEquals(true, info.capabilities.controls?.composer)
        val draft = root.scoped(RemoteAccessPath(info.id, nativeScopeId = info.nativeScopeId))
        require(draft.sessions().sessions.isEmpty())
        val catalog = draft.models()
        val model = catalog.single { it.id == "Relay:a" }
        val responses = catalog.single { it.id == "Responses:b" }
        val gemini = catalog.single { it.id == "Gemini:gemini-2.5-flash" }
        assertNull(requireNotNull(model.composer).tier)
        assertEquals("Fast", responses.serviceTiers?.single { it.id == "fast" }?.name)
        assertEquals("openai", responses.composer?.searchProvider)
        assertEquals(false, gemini.composer?.googleSearch)
        val tools = draft.composerTools(null, model.id)
        assertTrue(tools.groups.single { it.id == "ask_user" }.tools.any { it.tokens > 0 && it.name.isNotBlank() })
        val parameters = RemoteGenerationParameters(32768, 0.35f, 2048, 0.92f, -0.1f, 0.7f)
        val reset = RemoteGenerationParameters(null, null, null, null, null, null)
        val patch = RemoteComposerPatch(model.id, webSearch = false, shell = false, parameters = parameters,
            groups = mapOf("ask_user" to false))
        val created = draft.create("FILO_COMPOSER", UUID.randomUUID().toString(), settings =
            RemoteSettings(model.id, model.defaultReasoningEffort, model.defaultServiceTier,
                updateServiceTier = model.serviceTiers != null, composer = patch))
        val id = created.id
        val access = requireNotNull(created.access)
        assertEquals(true, access.capabilities.controls?.composer)
        val chat = root.scoped(RemoteAccessPath(info.id, access.binding, access.nativeScopeId))
        val first = withTimeout(20000) {
            var page = chat.conversation(id)
            while (page.runtime?.status != "idle") {
                delay(120)
                page = chat.conversation(id)
            }
            page
        }
        assertTrue(first.messages.any { it.role == "assistant" && it.text.contains("FILO_COMPOSER_OK") })
        val original = requireNotNull(first.runtime)
        assertNotNull(original.breakdown())
        assertTrue(patch.confirmedBy(original))
        assertEquals(32768, original.contextWindow)
        assertFalse(chat.composerTools(id, model.id).groups.single { it.id == "ask_user" }.catalogEnabled)
        val enabled = patch.copy(webSearch = true, groups = mapOf("ask_user" to true), parameters = reset)
        chat.updateSettings(id, RemoteSettings(composer = enabled))
        val restored = requireNotNull(chat.conversation(id).runtime)
        assertTrue(enabled.confirmedBy(restored))
        assertTrue(chat.composerTools(id, model.id).groups.single { it.id == "ask_user" }.catalogEnabled)
        chat.updateSettings(id, RemoteSettings(model = responses.id))
        val editor = RemoteComposerPatch(responses.id)
        chat.updateSettings(id, RemoteSettings(serviceTier = "fast", updateServiceTier = true, composer = editor))
        assertEquals("fast", chat.conversation(id).runtime?.serviceTier)
        chat.updateSettings(id, RemoteSettings(serviceTier = "default", updateServiceTier = true, composer = editor))
        assertEquals("default", chat.conversation(id).runtime?.serviceTier)
        chat.updateSettings(id, RemoteSettings(updateServiceTier = true, composer = editor))
        assertNull(chat.conversation(id).runtime?.serviceTier)
        chat.updateSettings(id, RemoteSettings(model = gemini.id))
        val google = RemoteComposerPatch(gemini.id, googleSearch = true, codeExecution = true)
        chat.updateSettings(id, RemoteSettings(composer = google))
        val final = withTimeout(15000) { chat.events(id).first() }
        val runtime = requireNotNull(final.runtime)
        assertTrue(google.confirmedBy(runtime))
        assertNotNull(runtime.breakdown())
        assertNull(runtime.composer?.tier)
        assertEquals(access.binding, final.access?.binding)
        assertEquals(id, draft.sessions().sessions.single().id)
    }
}
