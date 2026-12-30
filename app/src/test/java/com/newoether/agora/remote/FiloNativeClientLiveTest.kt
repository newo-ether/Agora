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

/** Real Filo encrypted HTTP, using an explicitly selected seeded session. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class FiloNativeClientLiveTest {
    @Test fun discoverReadAndSubscribe() = runBlocking {
        val file = System.getenv("FILO_TEST_INTEROP_FILE")
        val source = System.getenv("FILO_TEST_NATIVE_SOURCE")
        val id = System.getenv("FILO_TEST_NATIVE_SESSION")
        assumeTrue(!file.isNullOrBlank() && !id.isNullOrBlank() && !source.isNullOrBlank())
        val owner = requireNotNull(source)
        val (address, key) = File(file!!).readLines()
        require(address.startsWith("http://127.0.0.1:"))
        val root = FiloClient(address, key)
        root.connect()
        val info = root.adapters.orEmpty().single { it.id == owner }
        assertEquals(RemoteDeviceStatus.CONNECTED, info.status)
        val client = root.scoped(RemoteAccessPath(info.id, nativeScopeId = info.nativeScopeId))
        val row = client.sessions().sessions.single { it.id == id }
        assertTrue(row.updatedAt in 1..10_000_000_000)
        val access = requireNotNull(row.access)
        val chat = root.scoped(RemoteAccessPath(info.id, access.binding, access.nativeScopeId))
        if (access.capabilities.models) assertTrue(client.models().isNotEmpty())
        if (info.origin == "cli") assertFalse(access.capabilities.create)
        val page = chat.conversation(row.id)
        assertFalse(page.nodes.isEmpty())
        assertEquals(page.nodes.size, page.nodes.map { it.id }.toSet().size)
        assertNotNull(page.runtime)
        if (System.getenv("FILO_TEST_NATIVE_EFFORT_MAP") == "1") {
            require(info.family == "antigravity" && System.getenv("FILO_TEST_NATIVE_DISPOSABLE") == "1")
            assertTrue(access.capabilities.settings.containsAll(listOf("model", "effort")))
            val catalog = client.models()
            assertEquals(catalog.size, catalog.distinctBy { it.id }.size)
            val model = catalog.first { "medium" in it.reasoningEfforts.orEmpty() && "high" in it.reasoningEfforts.orEmpty() }
            val effortSuffix = Regex("""(?i)\((none|minimal|low|medium|high|xhigh|extra high|max)\)$""")
            assertFalse(catalog.any { effortSuffix.containsMatchIn(it.name) })
            val request = RemoteSettings(model.id, "medium")
            chat.updateSettings(row.id, request)
            val first = requireNotNull(chat.conversation(row.id).runtime?.settingsChange)
            assertEquals("pending", first.state)
            assertEquals(request, first.requested)
            chat.updateSettings(row.id, RemoteSettings(effort = "high"))
            val second = requireNotNull(chat.conversation(row.id).runtime?.settingsChange)
            assertNotEquals(first.id, second.id)
            assertEquals(request.copy(effort = "high"), second.requested)
        }
        val want = System.getenv("FILO_TEST_NATIVE_TEXT").orEmpty()
        if (want.isNotEmpty()) assertTrue(page.messages.any { it.role == "assistant" && want in it.text })
        System.getenv("FILO_TEST_NATIVE_CACHED_INPUT")?.let { expected ->
            require(want.isNotBlank() && expected.toLong() > 0)
            val message = page.messages.single { it.role == "assistant" && want in it.text }
            val usage = requireNotNull(message.tokenUsage)
            val cached = requireNotNull(usage.cachedInputTokenCount)
            val input = requireNotNull(usage.inputTokenCount)
            assertEquals(expected.toLong(), cached)
            assertEquals(cached + requireNotNull(usage.uncachedInputTokenCount), input)
            assertEquals(input + requireNotNull(usage.outputTokenCount), usage.totalTokenCount)
            assertNotNull(usage.toUsage())
        }
        page.nodes.firstOrNull { it.activity?.type == "tool" }?.let { node ->
            val tool = chat.toolPayload(row.id, node.id, node.revision)
            assertFalse(tool.toolName.isNullOrBlank())
        }
        page.nextCursor?.let { cursor ->
            val more = chat.conversation(row.id, cursor)
            assertNotEquals(cursor, more.nextCursor)
        }
        if (System.getenv("FILO_TEST_NATIVE_DOWNLOAD") == "1") {
            val role = System.getenv("FILO_TEST_NATIVE_DOWNLOAD_ROLE") ?: "user"
            require(role == "user" || role == "assistant")
            val message = page.messages.first { row ->
                row.role == role && row.artifacts.any { it.name == "filo-probe.csv" }
            }
            val csv = message.artifacts.single { it.name == "filo-probe.csv" }
            val node = page.nodes.single { it.id == message.id }
            val ref = com.newoether.agora.model.RemoteFileReference(message.id, node.revision,
                message.artifacts.indexOf(csv), csv.name, csv.mime)
            val dir = kotlin.io.path.createTempDirectory("filo-artifact").toFile()
            try {
                var received = 0L
                var total = 0L
                val cache = RemoteFileCache(this)
                val downloaded = cache.load(dir, info.id, ref, { _, _ -> }) {
                    chat.artifact(row.id, ref, dir) { read, size -> received = read; total = size }
                }
                assertEquals("answer\n42", downloaded.readText())
                assertEquals(downloaded.length(), received)
                assertEquals(received, total)
                assertEquals(downloaded, RemoteFileCache(this).load(dir, info.id, ref, { _, _ -> }) {
                    error("second transfer")
                })
                assertTrue(downloaded.delete())
            } finally {
                dir.delete()
            }
        }
        if (System.getenv("FILO_TEST_NATIVE_DECLINE") == "1") {
            require(owner in listOf("claude-code", "claude-desktop", "antigravity-desktop") &&
                System.getenv("FILO_TEST_NATIVE_DISPOSABLE") == "1")
            val pending = withTimeout(55_000L) {
                var current = page
                while (current.runtime?.question == null) {
                    delay(350)
                    current = chat.conversation(row.id)
                }
                current
            }
            val request = requireNotNull(pending.runtime?.question)
            val description = request.questions.single().question
            if (owner == "claude-desktop") {
                assertEquals("commandExecution", request.approval)
                require(description.lines().take(2) == listOf("Bash", "python3 -V"))
                require("FILO_INTEROP_DECLINE" in pending.messages.last { it.role == "user" }.text)
            } else if (owner == "antigravity-desktop") {
                assertEquals("fileChange", request.approval)
                val lines = description.lines()
                require(lines.size == 2 && lines.first() == "read_file")
                require(lines.last().substringAfterLast('/').substringAfterLast('\\') == "FILO_INTEROP_DECLINE.txt")
                require("FILO_INTEROP_DECLINE.txt" in pending.messages.last { it.role == "user" }.text)
            } else {
                assertEquals("fileChange", request.approval)
                require("FILO_INTEROP_DECLINE" in description)
            }
            assertTrue(pending.runtime!!.hasAnswerTarget())
            assertTrue(requireNotNull(pending.access).capabilities.controlsFor(owner).answer)
            assertEquals(request.id, client.statuses(listOf(row.id)).single().requestId)
            chat.answer(row.id, request.reply(mapOf(1L to listOf(request.decision(allow = false)))))
            withTimeout(12_000L) {
                while (chat.conversation(row.id).runtime?.question?.id == request.id) delay(250)
            }
        }
        if (System.getenv("FILO_TEST_NATIVE_PROMPTS") == "1") {
            require(owner == "agora-desktop" && System.getenv("FILO_TEST_NATIVE_DISPOSABLE") == "1")
            val prompt = requireNotNull(page.runtime?.question)
            assertTrue(prompt.async && prompt.questions.single().allowMultiple)
            require(prompt.questions.single().question == "FILO_INTEROP_MULTI")
            assertTrue(page.runtime!!.hasAnswerTarget())
            chat.answer(row.id, prompt.reply(mapOf(1L to listOf("First", "Second"))))
            assertNull(chat.conversation(row.id).runtime?.question)
            val enabled = client.models().single { it.id == "Parity:deepseek-flash" }
            assertTrue("high" in enabled.reasoningEfforts.orEmpty())
            chat.updateSettings(row.id, RemoteSettings(enabled.id, effort = "high", updateServiceTier = true))
            assertEquals("high", chat.conversation(row.id).runtime?.effort)
            chat.updateSettings(row.id, RemoteSettings(effort = "none"))
            assertEquals("none", chat.conversation(row.id).runtime?.effort)
        }
        if (System.getenv("FILO_TEST_NATIVE_ACTIONS") == "1") {
            require(owner == "agora-desktop" && System.getenv("FILO_TEST_NATIVE_DISPOSABLE") == "1")
            require(access.capabilities.controls?.messageActions == true)
            val fork = chat.messageAction(row.id, page.action("assistant"), "fork", null)
            val fresh = client.sessions().sessions.single { it.id == fork.sessionId }
            val binding = requireNotNull(fresh.access)
            val replica = root.scoped(RemoteAccessPath(info.id, binding.binding, binding.nativeScopeId))
            exerciseFork(replica, fresh.id)
        }
        if (access.capabilities.live) {
            val statuses = client.statuses(listOf(row.id))
            assertEquals(row.id, statuses.single().id)
            assertNotNull(statuses.single().status)
            val initial = withTimeout(25000L) { chat.events(row.id).first() }
            assertEquals(access.binding, initial.access?.binding)
            assertTrue(initial.nodes.isNotEmpty())
        }
    }

    private fun RemoteConversationPage.action(role: String) =
        nodes.last { it.role == role && it.actions != null }.actions!!

    // Mutate only the new disposable fork. This also checks the original binding survives the edits.
    private suspend fun exerciseFork(chat: FiloClient, id: String) {
        suspend fun apply(role: String, name: String, text: String? = null): RemoteConversationPage {
            val grant = chat.conversation(id).action(role)
            val receipt = chat.messageAction(id, grant, name, text)
            return withTimeout(60000) {
                var result = chat.conversation(id)
                while (result.runtime?.isRunning == true ||
                    (receipt.turnId != null && result.runtime?.completedTurnId != receipt.turnId)) {
                    delay(400)
                    result = chat.conversation(id)
                }
                result
            }
        }
        val original = chat.conversation(id).action("assistant")
        val replacement = apply("assistant", "regenerate").action("assistant")
        assertEquals(2, replacement.branchCount)
        assertNotEquals(original.messageId, replacement.messageId)
        assertEquals(original.messageId, apply("assistant", "previous").action("assistant").messageId)
        assertEquals(replacement.messageId, apply("assistant", "next").action("assistant").messageId)
        val edited = apply("user", "edit", "Reply with FILO_EDIT_OK only")
        assertEquals(2, edited.action("user").branchCount)
        assertTrue(edited.messages.any { it.role == "assistant" && "FILO_EDIT_OK" in it.text })
        assertEquals(replacement.messageId, apply("user", "delete").action("assistant").messageId)
    }
}
