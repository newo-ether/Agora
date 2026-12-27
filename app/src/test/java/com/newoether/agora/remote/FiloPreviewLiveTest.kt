package com.newoether.agora.remote

import kotlinx.coroutines.delay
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

/** Opt-in only. Two isolated host prompts instruct the test model to return different markers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class FiloPreviewLiveTest {
    @Test fun previewSendSwitchRenameAndForkOnANativeDesktop() = runBlocking {
        assumeTrue(System.getenv("FILO_TEST_NATIVE_DISPOSABLE") == "1" &&
            System.getenv("FILO_TEST_NATIVE_SOURCE") == "agora-desktop" &&
            System.getenv("FILO_TEST_NATIVE_PREVIEW") == "1")
        val url = requireNotNull(System.getenv("FILO_TEST_URL"))
        require(url.startsWith("http://127.0.0.1:"))
        val root = FiloClient(url, File(requireNotNull(System.getenv("FILO_TEST_TOKEN_FILE"))).readText().trim())
        root.connect()
        val source = root.adapters.orEmpty().single { it.id == "agora-desktop" }
        val path = RemoteAccessPath(source.id, nativeScopeId = source.nativeScopeId)
        val draft = root.scoped(path)
        val before = draft.sessions().sessions.map { it.id }.toSet()
        val model = draft.models().single { it.id == System.getenv("FILO_TEST_PREVIEW_MODEL") }
        val baseline = RemoteSettings(model = model.id)
        val initial = draft.composerPreview(null, baseline)
        fun prompt(slot: Int) = initial.prompts.single { it.title == "Filo preview fixture $slot" }.id
        val first = RemoteComposerPatch(model.id, systemPromptId = prompt(0), shell = false,
            parameters = RemoteGenerationParameters(32768, null, null, null, null, null))
        val second = RemoteComposerPatch(model.id, systemPromptId = prompt(1))
        val options = baseline.copy(composer = first)
        val sample = requireNotNull(draft.composerPreview(null, options).sample())
        assertEquals(32768, sample.contextWindow)
        assertEquals(0, sample.breakdown()?.messageTokens)
        val other = draft.composerPreview(null, options.copy(composer = first.merge(second)))
        assertNotEquals(sample.breakdown()?.systemTokens, other.contextBreakdown?.systemTokens)
        assertEquals(before, draft.sessions().sessions.map { it.id }.toSet())

        val created = draft.create("Return the requested marker.", UUID.randomUUID().toString(), settings = options)
        val id = created.id
        require(id !in before)
        val client = root.scoped(path.copy(binding = requireNotNull(created.access).binding))
        suspend fun completed(marker: String) = withTimeout(90000) {
            var page = client.conversation(id)
            while (page.runtime?.status != "idle" || page.messages.none {
                    it.role == "assistant" && it.activity == null && marker in it.text
                }) {
                check(page.messages.none { it.error }) { "Native generation failed" }
                delay(400)
                page = client.conversation(id)
            }
            page
        }
        val firstPage = completed("PREVIEW_TOKEN_LAB_ATLAS")
        assertTrue(first.confirmedBy(requireNotNull(firstPage.runtime)))
        assertNull(client.composerPreview(id, baseline).sample())
        client.updateSettings(id, RemoteSettings(composer = second))
        assertTrue(second.confirmedBy(requireNotNull(client.conversation(id).runtime)))
        client.send(id, "Return the requested marker again.", UUID.randomUUID().toString())
        completed("PREVIEW_TOKEN_LAB_PEAR")
        val title = "Filo native preview verification"
        assertEquals(title, client.rename(id, title).title)
        val grant = requireNotNull(client.conversation(id).messages.last().actions)
        assertTrue(grant.forkConversation)
        val receipt = client.messageAction(id, grant, "forkConversation", null)
        val clone = requireNotNull(receipt.sessionId)
        val copied = draft.conversation(clone)
        assertTrue(copied.messages.any { it.text.contains("PREVIEW_TOKEN_LAB_ATLAS") })
        assertTrue(copied.messages.any { it.text.contains("PREVIEW_TOKEN_LAB_PEAR") })
        client.updateSettings(id, RemoteSettings(composer = second.copy(systemPromptId = "")))
        assertEquals("", client.conversation(id).runtime?.composer?.systemPromptId)
    }
}
