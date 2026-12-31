package com.newoether.agora.remote

import com.newoether.agora.model.MessageStatus
import com.newoether.agora.ui.chat.message.AssistantInlineActivityMode
import com.newoether.agora.ui.chat.message.assistantInlineActivityMode
import com.newoether.agora.ui.chat.shouldShowStreamingTailIndicator
import org.junit.Assert.*
import org.junit.Test

class RemoteGenerationProjectionTest {
    @Test fun claudeCodeCanReportAnActiveInputWithoutPuttingATurnOnTheUserRow() {
        val input = answer.copy(id = "native-user", role = "user", turnId = "")
        val page = bodyPage(listOf(input), null, emptyList())
        val active = RemoteRuntime("active", "engine-turn", activeTurnHasUserMessage = true)
        val rows = projectRemoteTopology(page.nodes, active).map { it.stub }
        assertEquals(listOf(input.id, "remote-active-engine-turn"), rows.map { it.id })
        assertEquals(input.id, rows.last().parentId)
        assertEquals("", rows.first().runId)
        assertEquals(rows.map { it.id }, projectRemoteMessages(listOf(input), active, "claude-code").map { it.id })
        assertEquals(1, projectRemoteTopology(page.nodes, active.copy(activeTurnHasUserMessage = false)).size)
        assertEquals(1, projectRemoteTopology(page.nodes.map { it.copy(turnId = "older") }, active).size)
    }

    @Test fun allSourcesKeepOneActiveRowBeforeAndAfterFirstOutput() {
        for (source in RemoteSource.entries) {
            assertProgress("turn", source)
            assertProgress("previous", source)
        }
    }

    private fun assertProgress(inputTurn: String, source: RemoteSource) {
        val adapter = RemoteAdapter(source.id, source.family, source.origin, "connected", nativeScopeId = "scope")
        val state = RemoteState(deviceId = "device", devices = listOf(RemoteDevice("device", "", "",
            adapters = listOf(adapter), multiAdapter = true)), adapterSelections = mapOf("device" to adapter.id))
        val input = answer.copy(id = "input", role = "user", turnId = inputTurn)
        val empty = answer.copy(text = "", nativeId = answer.id, groupId = answer.id)
        val live = RemoteRuntime("active", "turn", activeTurnHasUserMessage = inputTurn == "turn")
        fun project(row: RemoteMessage, runtime: RemoteRuntime) = state.projectRemoteSnapshot(
            admitRemotePage(emptyList(), bodyPage(listOf(input, row), null, emptyList(), runtime)), runtime,
        ).map { it.stub }
        val rows = project(empty, live)
        assertEquals(source.id, listOf("input", "answer"), rows.map { it.id })
        val tail = requireNotNull(rows.remoteLiveMessage(live))
        assertEquals(MessageStatus.SENDING, tail.status)
        assertEquals("input", tail.parentId)
        assertEquals(tail.id, project(answer, live).remoteLiveMessage(live)?.id)
        val full = projectRemoteMessages(listOf(input, empty), live, adapter.id)
        assertEquals(rows.map { it.id }, full.map { it.id })
        val pending = requireNotNull(full.remoteLiveMessage(live))
        assertEquals(AssistantInlineActivityMode.EMPTY, assistantInlineActivityMode(
            pending.status == MessageStatus.SENDING, pending.text.isNotBlank(), !pending.segments.isNullOrEmpty(), pending.retryText))
        assertFalse(shouldShowStreamingTailIndicator(true, false, pending))
        val output = projectRemoteMessages(listOf(input, answer), live, adapter.id).last()
        assertTrue(shouldShowStreamingTailIndicator(true, false, output))
        assertFalse(shouldShowStreamingTailIndicator(true, true, output))
        assertEquals(1, project(empty, RemoteRuntime("idle")).size)
        assertNull(project(empty.copy(generationStatus = "stopped"), live).remoteLiveMessage(live))
        assertNull(project(empty.copy(generationStatus = "failed"), live).remoteLiveMessage(live))
        assertTrue(state.projectRemoteSnapshot(bodyPage(listOf(empty), null, emptyList()).nodes, live).isEmpty())
    }

    @Test fun userHistoryExposesAttachmentNamesWithoutLocalUris() {
        val user = RemoteMessage("u", "t", null, "user", "", 1, attachmentNames = listOf("image.png"))
        val item = projectRemoteMessages(listOf(user)).single().attachmentMeta!!.items.single()
        assertEquals("image.png", item.fileName)
        assertNull(item.originalUri)
    }

    private val answer = RemoteMessage("answer", "turn", null, "assistant", "Answer", 1)

    @Test fun pagedAndCompleteProjectionsKeepTheSameLiveTailAndNativeTerminalState() {
        val active = RemoteRuntime("active", "turn", model = "running model", activeTurnHasUserMessage = true)
        val user = answer.copy(id = "input", role = "user")
        val cases = listOf(
            user to MessageStatus.SENDING,
            answer to MessageStatus.SENDING,
            answer.copy(activity = RemoteActivity("thought")) to MessageStatus.THINKING,
            answer.copy(activity = RemoteActivity("tool", "run")) to MessageStatus.TOOL_CALLING,
            answer.copy(generationStatus = "failed") to MessageStatus.ERROR,
            answer.copy(generationStatus = "stopped") to MessageStatus.STOPPED,
            answer.copy(turnId = "older") to MessageStatus.SUCCESS,
        )
        for ((message, status) in cases) {
            val messages = listOf(message)
            val nodes = bodyPage(messages, null, emptyList()).nodes.map { it.copy(displayPageId = "page") }
            val page = projectRemoteTopology(nodes, active).map { it.stub }
            val full = projectRemoteMessages(messages, active)
            assertEquals(full.map { it.id }, page.map { it.id })
            assertEquals(status, page.last().status)
            assertEquals(status, full.last().status)
            assertEquals(full.last().modelName, page.last().modelName)
            assertEquals(full.last().parentId, page.last().parentId)
            assertEquals("page", page.last().displayPageId)
            assertEquals(if (message.role == "user") 2 else 1, page.size)
        }
    }

    @Test fun nativeUserAuthoritySurvivesPagingButAnUnacknowledgedUserDoesNotStartTheIndicator() {
        val pending = RemoteRuntime("active", "turn")
        assertFalse(pending.hasVisibleGeneration(listOf(answer)))
        val native = pending.copy(activeTurnHasUserMessage = true)
        assertTrue(native.hasVisibleGeneration(listOf(answer)))
        assertTrue(projectRemoteMessages(emptyList(), native).isEmpty())
        assertTrue(projectRemoteTopology(emptyList(), native).isEmpty())
        val previous = answer.copy(turnId = "old")
        assertEquals("answer", projectRemoteMessages(listOf(previous), native).single().id)
        val user = answer.copy(id = "input", role = "user")
        assertEquals("input", projectRemoteMessages(listOf(previous, user), native).last().parentId)
        assertEquals(MessageStatus.SENDING, projectRemoteMessages(listOf(answer), native).single().status)
        assertFalse(native.copy(status = "idle").hasVisibleGeneration(listOf(answer)))
        assertTrue(pending.hasVisibleGeneration(listOf(answer.copy(role = "user"))))
    }

    @Test fun completedImageViewWithoutTextOrDownloadedBytesUsesTheOriginalCompletedPresentation() {
        val image = answer.copy(text = "", activity = RemoteActivity("tool", "view_image",
            arguments = """{"path":"C:/image.png"}""", state = "succeeded", imagePath = "C:/image.png"))
        val segment = projectRemoteMessages(listOf(image)).single().segments!!.single()
        val presentation = com.newoether.agora.ui.chat.message.ToolPresentationResolver.resolve(segment)
        assertEquals(com.newoether.agora.ui.chat.message.ToolKind.IMAGE_VIEW, presentation.kind)
        assertEquals(com.newoether.agora.ui.chat.message.ToolPresentationState.COMPLETED, presentation.state)
        assertFalse(presentation.isActive)
        assertNull(segment.toolResult)
        assertTrue(segment.toolImages.isEmpty())
    }

    @Test fun oldNativeImageViewIsCompleteButItsNameAloneNeverInventsCompletion() {
        fun presentation(state: String? = null, path: String? = "C:/image.png") =
            com.newoether.agora.ui.chat.message.ToolPresentationResolver.resolve(
                projectRemoteMessages(listOf(answer.copy(text = "", activity =
                    RemoteActivity("tool", "view_image", state = state, imagePath = path))))
                    .single().segments!!.single())
        assertEquals(com.newoether.agora.ui.chat.message.ToolPresentationState.COMPLETED, presentation().state)
        assertEquals(com.newoether.agora.ui.chat.message.ToolPresentationState.RUNNING, presentation("running").state)
        assertEquals(com.newoether.agora.ui.chat.message.ToolPresentationState.FAILED, presentation("failed").state)
        assertEquals(com.newoether.agora.ui.chat.message.ToolPresentationState.CALLING, presentation(path = null).state)
    }

    @Test fun pagingPreservesTheAssistantBubbleIdentity() {
        val newer = answer.copy(id = "newer", groupId = "native-group")
        val older = answer.copy(id = "older", groupId = "native-group")
        assertEquals("native-group", projectRemoteMessages(listOf(newer)).single().id)
        assertEquals("native-group", projectRemoteMessages(listOf(older, newer)).single().id)
    }
}
