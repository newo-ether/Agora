package com.newoether.agora.remote

import com.newoether.agora.model.MessageStatus
import com.newoether.agora.ui.chat.shouldShowStreamingTailIndicator
import com.newoether.agora.ui.chat.message.visualizationHtml
import com.newoether.agora.ui.remote.withAgentChildren
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class RemoteParityTest {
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
        assertEquals(listOf(root, child), listOf(child, root).withAgentChildren())
        assertEquals(listOf(child), listOf(child).withAgentChildren())
        assertEquals("<html>chart</html>", visualizationHtml("""{"html":"<html>chart</html>"}"""))
        assertNull(visualizationHtml("text"))
    }
}
