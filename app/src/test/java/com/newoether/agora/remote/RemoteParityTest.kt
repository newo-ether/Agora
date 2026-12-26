package com.newoether.agora.remote

import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.isContextCompact
import com.newoether.agora.viewmodel.AnimatedScrollDestination
import com.newoether.agora.viewmodel.ScrollRequestCoordinator
import com.newoether.agora.ui.chat.shouldShowStreamingTailIndicator
import com.newoether.agora.ui.chat.resolveScrollTargetIndex
import com.newoether.agora.ui.chat.resolveMessagePayloadForRender
import com.newoether.agora.ui.chat.message.CompactSegmentIcon
import com.newoether.agora.ui.chat.message.compactSegmentIcon
import com.newoether.agora.ui.chat.message.visualizationHtml
import com.newoether.agora.ui.remote.catalogRoots
import com.newoether.agora.ui.remote.conversationAgents
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class RemoteParityTest {
    private val before = RemoteMessageNode("report", "turn", null, "assistant", 1, "rev", 5)
    private val marker = before.copy(id = "c1", textLength = 0, compaction = "completed")
    private val active = RemoteRuntime("active", activeTurnId = "turn", compacting = true)
    private fun projected(nodes: List<RemoteMessageNode>, runtime: RemoteRuntime? = null) =
        RemoteState(deviceId = "device", session = RemoteSession("session", "Task", "", 1),
            hydrationEnabled = true, messageGroups = projectRemoteTopology(admitRemoteNodes(emptyList(), nodes), runtime))

    @Test fun compactSurvivesCompletionPagingAndReopeningWithinOneTurn() {
        val progress = projected(listOf(before, marker.copy(compaction = "running")), active).messageGroups
        val done = projected(listOf(before, marker), active.copy(compacting = false)).messageGroups
        assertEquals(2, progress.size)
        assertEquals(MessageStatus.THINKING, progress.last().stub.status)
        assertEquals(progress.last().stub.id, done.last().stub.id)
        assertEquals(MessageStatus.SUCCESS, done.last().stub.status)
        val later = listOf(before.copy(id = "later"), marker.copy(id = "c2"), before.copy(id = "final"))
        val history = listOf(before, marker) + later
        val reopened = projected(history).messageGroups
        assertEquals(listOf(false, true, false, true, false), reopened.map { it.stub.isContextCompact() })
        assertEquals(5, reopened.map { it.stub.id }.distinct().size)
        assertEquals(done.last().stub.id, reopened[1].stub.id)
        assertEquals(reopened[1].stub.id, reopened[2].stub.parentId)
        val paged = admitRemoteNodes(admitRemoteNodes(emptyList(), later), listOf(before, marker), older = true)
        assertEquals(reopened.map { it.stub.id }, projectRemoteTopology(paged, null).map { it.stub.id })
    }

    @Test fun compactAloneOwnsLoadingEvenWhenThePreviousToolBodyIsStillCached() {
        val tool = before.copy(activity = RemoteNodeActivity("tool"))
        val ordinary = active.copy(compacting = false)
        val previous = projected(listOf(tool), ordinary).messageGroups.single().stub
        val segments = listOf(com.newoether.agora.model.MessageSegment(type = "tool", content = "shell"))
        val cached = previous.copy(segments = segments)
        assertEquals(MessageStatus.TOOL_CALLING, previous.status)
        for (nodes in listOf(listOf(tool), listOf(tool, marker.copy(compaction = "running")), listOf(tool, marker))) {
            val groups = projected(nodes, active).messageGroups
            assertEquals(2, groups.size)
            val capsule = groups.last().stub
            assertTrue(capsule.isContextCompact())
            for (observed in listOf(null, cached)) {
                val row = resolveMessagePayloadForRender(groups.first().stub, capsule, observed, cached)
                assertSame(segments, row.segments)
                assertEquals(MessageStatus.SUCCESS, row.status)
                assertEquals(CompactSegmentIcon.TOOL, compactSegmentIcon(segments, row,
                    row.status == MessageStatus.TOOL_CALLING, true, false, "Called 1 tool"))
            }
        }
        val resumed = projected(listOf(tool, marker, tool.copy(id = "new")), ordinary).messageGroups
        assertEquals(MessageStatus.SUCCESS, resumed.first().stub.status)
        assertEquals(MessageStatus.TOOL_CALLING, resumed.last().stub.status)
    }

    @Test fun followCompactOnceOnlyWhileAttachedAndNeverReplayOnReload() {
        val scroll = ScrollRequestCoordinator()
        val base = projected(listOf(before))
        val pending = projected(listOf(before), active)
        val running = projected(listOf(before, marker.copy(compaction = "running")), active)
        val done = projected(listOf(before, marker))
        scroll.followRemoteCompact(base, running)
        val request = requireNotNull(scroll.request.value)
        assertEquals(AnimatedScrollDestination.ABSOLUTE_BOTTOM, request.destination)
        assertTrue(request.attachedOnly)
        assertEquals(done.messageGroups.last().stub.id, request.targetMessageId)
        assertEquals(1, resolveScrollTargetIndex(running.messageGroups.map { it.stub }, request.targetMessageId))
        scroll.complete(request.id)
        scroll.followRemoteCompact(running, running)
        scroll.followRemoteCompact(running, done)
        scroll.followRemoteCompact(projected(emptyList()), done)
        scroll.followRemoteCompact(pending, running)
        scroll.followRemoteCompact(pending, done)
        assertNull(scroll.request.value)
        scroll.followRemoteCompact(done, projected(listOf(before, marker, marker.copy(id = "c2"))))
        assertNotNull(scroll.request.value)
    }

    @Test fun compactUsesItsOwnStatusWithoutFetchingTextOrAHiddenSummary() = runTest {
        val state = kotlinx.coroutines.flow.MutableStateFlow(projected(listOf(marker)))
        val hydration = RemoteMessageHydration(state, { _, _ -> error("Unexpected network") }, { throw it })
        val owner = requireNotNull(state.value.payloadOwner)
        for ((wire, expected) in listOf("completed" to MessageStatus.SUCCESS, "stopped" to MessageStatus.STOPPED,
            "failed" to MessageStatus.ERROR)) {
            state.value = projected(listOf(marker.copy(compaction = wire)))
            val group = state.value.messageGroups.single()
            assertEquals(expected, hydration.cachedMessage(owner, group)?.status)
            assertEquals("", hydration.loadMessages(owner, listOf(group.stub.id)).single().text)
        }
    }

    @Test fun codexMenuPutsNewerVersionsFirst() {
        val versions = listOf("6", "6.2", "6.10", "6.3", "6.1")
        val models = versions.map { RemoteModel(it, "GPT $it Astra") }
        assertEquals(listOf("6.10", "6.3", "6.2", "6.1", "6"), models.menuOrder("codex").map { it.id })
    }

    @Test fun collapseOnlyMarkedCommentaryAtFinalAnswer() {
        val report = RemoteMessage("report", "turn", null, "assistant", "checking", 1, phase = "commentary")
        val tool = report.copy(id = "tool", phase = null, text = "", activity = RemoteActivity("tool", "fixture"))
        val final = report.copy(id = "answer", phase = "final_answer", text = "done")
        assertEquals("checking", projectRemoteMessages(listOf(report, tool)).single().text)
        val message = projectRemoteMessages(listOf(report, tool, final)).single()
        assertEquals("done", message.text)
        assertEquals(listOf("thought", "tool", "answer"), message.segments!!.map { it.type })
        assertTrue(shouldShowStreamingTailIndicator(true, false, message.copy(status = MessageStatus.SENDING)))
    }

    @Test fun collapsedLongPromptDoesNotCountAsAFullScreenOfHistory() {
        val node = RemoteMessageNode("long", "turn", null, "user", 1, "r", 12000)
        val page = RemoteConversationPage(emptyList(), "older", emptyList(), nodes = listOf(node))
        assertTrue(needsRemoteHistory(listOf(page)))
        assertFalse(needsRemoteHistory(listOf(page.copy(nodes = listOf(node.copy(role = "assistant"))))))
    }

    @Test fun shortPageBatchesUntilCeilingWithPerPacketBookmarks() = runTest {
        var count = 0
        val batch = loadHistoryBatch("0") { cursor ->
            count++
            val rows = (0..127).map { i ->
                RemoteMessageNode("$cursor-$i", "turn", null, "assistant", 1, "r", 0,
                    activity = RemoteNodeActivity("tool"), pageCursor = cursor)
            }
            RemoteConversationPage(emptyList(), count.toString(), emptyList(), nodes = rows)
        }
        assertEquals(4, count)
        assertEquals(512, batch.nodes.size)
        assertEquals("3", batch.nodes.first().pageCursor)
        assertEquals("0", batch.nodes.last().pageCursor)
        assertEquals("4", batch.nextCursor)
    }

    @Test fun liveAnswerNeedsNoOnPageUserAndToolIsNotAnAnswerTail() {
        val node = RemoteMessageNode("tail", "turn", null, "assistant", 1, "r", 3)
        val runtime = RemoteRuntime("active", "turn")
        assertEquals(MessageStatus.SENDING, projectRemoteTopology(listOf(node), runtime).single().stub.status)
        val tool = node.copy(activity = RemoteNodeActivity("tool"))
        assertEquals(MessageStatus.TOOL_CALLING, projectRemoteTopology(listOf(tool), runtime).single().stub.status)
    }

    @Test fun normalizePortableNamesBeforeUpload() {
        assertEquals("demo_21.mp4", remoteUploadName("demo:21.mp4"))
        assertEquals("_CON.pdf", remoteUploadName("CON.pdf"))
        assertTrue(remoteUploadName("长".repeat(200) + ".pdf").toByteArray().size <= 180)
    }

    @Test fun agentsStayReachableAndMarkupIsBounded() {
        val root = RemoteSession("parent", "task", "", 0)
        val child = RemoteSession("child", "", "", 0, parentId = root.id, agentName = "Worker")
        assertEquals("Worker", child.displayTitle("New Chat"))
        assertEquals(listOf(root), listOf(child, root).catalogRoots())
        assertTrue(listOf(child).catalogRoots().isEmpty())
        val parent = RemoteState(session = root, sessions = listOf(child, root))
        assertEquals(child.id, parent.conversationAgents().single().id)
        val agents = List(94) { RemoteChildAgent("agent-$it", "Worker $it") }
        val opened = parent.copy(session = root.copy(agents = agents))
        val children = opened.conversationAgents()
        assertEquals(94, children.size)
        assertEquals(opened.session, children.last().returnTo)
        assertNull(children.last().access)
        val nested = opened.copy(session = children.last().copy(agents = listOf(
            RemoteChildAgent(root.id, "cycle"), RemoteChildAgent("nested", "Nested"))))
        assertEquals("nested", nested.conversationAgents().single().id)
        assertEquals(root.id, nested.conversationAgents().single().returnTo?.returnTo?.id)
        assertTrue(parent.copy(session = root.copy(agents = emptyList())).conversationAgents().isEmpty())
        assertEquals("<html>chart</html>", visualizationHtml("""{"html":"<html>chart</html>"}"""))
        assertNull(visualizationHtml("text"))
    }
}
