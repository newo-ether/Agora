package com.newoether.agora.remote

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.ThinkingSegmentDisplayModes
import com.newoether.agora.model.ToolCallDisplayModes
import com.newoether.agora.ui.chat.message.ToolDetailBody
import com.newoether.agora.ui.chat.message.assistantContentPresentation
import com.newoether.agora.ui.chat.message.toolDetailPresentation
import com.newoether.agora.ui.chat.message.toolDisplayName
import com.newoether.agora.ui.chat.message.toolSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RemoteAgoraPresentationTest {
    private val resources get() = ApplicationProvider.getApplicationContext<Application>().resources
    private val agora = RemoteSource.AGORA.id
    private val shell = RemoteActivity("tool", "shell_exec", """{"command":"pwd","server":"lab"}""",
        "plain text for model", "succeeded", target = "lab", resultText = "readable",
        structuredResult = """{"exit_code":0,"job_id":"job","output":"workspace","state":"succeeded"}""")
    private val record = RemoteMessage("msg", "turn", null, "assistant", "", 1, groupId = "msg")
    private val stale = RemoteRuntime("active", "turn")
    private fun presentation(message: ChatMessage) = assistantContentPresentation(
        message, false, ToolCallDisplayModes.GROUPED_TIMELINE, ThinkingSegmentDisplayModes.CARD, "Fallback")

    private fun assertNative(segment: MessageSegment, local: MessageSegment) {
        assertEquals(resources.toolDisplayName(local), resources.toolDisplayName(segment))
        assertEquals(resources.toolSummary(local), resources.toolSummary(segment))
        assertEquals(resources.toolDetailPresentation(local), resources.toolDetailPresentation(segment))
    }

    @Test fun stoppedAfterTwoSuccessfulCallsSurvivesTheActualPayloadCache() = runTest {
        val records = listOf(record.copy(activity = shell), record.copy(id = "second", activity = shell, generationStatus = "stopped"))
        val page = bodyPage(records, null, emptyList(), stale)
        val groups = projectRemoteTopology(admitRemotePage(emptyList(), page), stale)
        val group = groups.single()
        assertEquals(MessageStatus.STOPPED, group.stub.status)
        val adapter = RemoteAdapter(agora, "agora", "desktop", "connected")
        val device = RemoteDevice("device", "test", "localhost", adapters = listOf(adapter), multiAdapter = true)
        val state = MutableStateFlow(RemoteState(deviceId = "device", devices = listOf(device),
            session = RemoteSession("session", "Task", "", 1), messageGroups = groups, hydrationEnabled = true))
        val owner = requireNotNull(state.value.payloadOwner)
        val hydration = RemoteMessageHydration(state, { _, _ -> error("cached") }, { throw it })
        hydration.accept(owner, page, groups)
        val message = requireNotNull(hydration.cachedMessage(owner, group))
        assertEquals(MessageStatus.STOPPED, message.status)
        val parts = message.segments.orEmpty()
        assertEquals(2, parts.size)
        parts.forEach {
            assertEquals(agora, it.remoteToolSource)
            assertEquals("succeeded", it.toolState)
            val body = resources.toolDetailPresentation(it).body as ToolDetailBody.Shell
            assertEquals("workspace", body.output)
            assertEquals("lab", body.device)
        }
        val ui = presentation(message)
        assertEquals("Generation stopped", ui.inlineTerminalText(message, false, "Generation stopped"))
        assertFalse(ui.showsStoppedBar(message, false))
    }

    @Test fun interruptedAndFailedMessagesShowTheLocalStatusOnlyOnce() {
        for (records in listOf(listOf(record), listOf(record.copy(text = "partial")), listOf(record.copy(activity = shell)))) {
            val stopped = records.map { it.copy(generationStatus = "stopped") }
            val message = projectRemoteMessages(stopped, stale, agora).single()
            val ui = presentation(message)
            assertEquals(MessageStatus.STOPPED, message.status)
            assertEquals(message.text.isNotBlank(), ui.showsStoppedBar(message, false))
            assertEquals(message.text.isBlank(), ui.inlineTerminalText(message, false, "Stopped") == "Stopped")
            val error = record.copy(id = "failure", error = true, text = "provider failed", errorCode = "timeout")
            for (terminal in listOf("failed", "stopped")) {
                val failed = projectRemoteMessages(records + error.copy(generationStatus = terminal), stale, agora).single()
                val failure = presentation(failed)
                assertEquals("timeout", failed.segments.orEmpty().last().errorCode)
                assertEquals("provider failed", failure.errorContent?.errorText)
                assertFalse(failure.showsStoppedBar(failed, false))
                assertEquals(failed.text.isNotBlank(), failure.showsErrorBar)
            }
        }
        val empty = projectRemoteMessages(listOf(record.copy(generationStatus = "failed")), stale, agora).single()
        assertEquals("Fallback", presentation(empty).errorContent?.errorText)
        val retry = Json.decodeFromString<RemoteMessage>(
            """{"id":"m","turnId":"turn","clientId":null,"role":"assistant","text":"","timestamp":1,"retry":{"attempt":2,"maximum":7}}""")
        fun render(m: RemoteMessage) = projectRemoteMessages(listOf(m), stale, agora) { it.attempt.toString() + "/" + it.maximum }.single()
        assertEquals("2/7", render(retry).retryText)
        assertNull(render(retry.copy(generationStatus = "stopped")).retryText)
    }

    @Test fun nativeSummariesAndFullSheetsMatchLocalShellMemoryAndLiveTools() {
        val edit = RemoteActivity("tool", "memory_edit",
            """{"name":"n.md","operation":"patch","old_string":"a\nold","new_string":"a\nnew"}""",
            "Updated n.md", "succeeded")
        for (activity in listOf(shell, edit, shell.copy(state = "failed", structuredResult = """{"exit_code":7,"output":"error"}"""),
            shell.copy(state = "running", result = "live", structuredResult = null, resultText = null, progressFraction = 0.35f))) {
            val running = activity.state == "running"
            val local = MessageSegment("tool", toolName = activity.toolName, toolArgs = activity.arguments,
                toolState = activity.state, toolTarget = activity.target, toolResult = activity.result.takeUnless { running },
                toolResultText = activity.resultText, toolStructuredResult = activity.structuredResult,
                toolProgress = activity.result.takeIf { running }, toolProgressFraction = activity.progressFraction)
            val row = record.copy(activity = activity)
            val direct = projectRemoteMessages(listOf(row), adapterId = agora).single().segments.orEmpty().single()
            assertNative(direct, local)
            if (activity == edit) assertTrue(resources.toolDetailPresentation(direct).body is ToolDetailBody.Edit)
            val lazy = activity.copy(arguments = "…", structuredResult = null, result = "…", deferred = true)
            val preview = projectRemoteMessages(listOf(record.copy(activity = lazy)), adapterId = agora).single().segments.orEmpty().single()
            val full = preview.withRemoteToolContent(activity)
            assertNative(full, local)
            assertEquals(preview.remoteSegmentId, full.remoteSegmentId)
            assertEquals("filo", projectRemoteMessages(listOf(row)).single().segments.orEmpty().single().remoteToolSource)
        }
    }

    @Test fun legacyShellHeaderIsParsedWithoutTreatingOutputAsAnotherStatus() {
        val legacy = shell.copy(structuredResult = null, result = "server: lab\r\njob_id: job\r\nexit_code: 0\r\nstate: succeeded\r\n\r\nexit_code: 7")
        fun segment(a: RemoteActivity) = projectRemoteMessages(listOf(record.copy(activity = a)), adapterId = agora)
            .single().segments.orEmpty().single()
        val parsed = segment(legacy)
        assertEquals("exit_code: 7", (resources.toolDetailPresentation(parsed).body as ToolDetailBody.Shell).output)
        assertEquals(resources.toolSummary(segment(shell)), resources.toolSummary(parsed))
        assertNull(segment(legacy.copy(result = "server: lab\nexit_code: 1\n\nbody")).toolStructuredResult)
    }
}
