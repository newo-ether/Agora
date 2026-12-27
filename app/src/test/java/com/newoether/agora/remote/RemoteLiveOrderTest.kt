package com.newoether.agora.remote

import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.ToolExecutionStates
import com.newoether.agora.ui.chat.message.detailSegmentAppearanceKey
import com.newoether.agora.ui.chat.message.resolvePinnedSegments
import com.newoether.agora.ui.chat.message.segmentDetailRequest
import com.newoether.agora.ui.chat.message.detailSegments
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class RemoteLiveOrderTest {
    private fun item(id: String, phase: String? = null, state: String? = null) =
        RemoteMessageNode(id, "turn", null, "assistant", 1, "rev-$id-$state", if (state != null) 0 else 12,
            phase = phase, activity = state?.let { RemoteNodeActivity("tool", it) }, codexShell = state != null)

    private val start = item("job", state = "running")
    private val done = item("job", state = "succeeded")
    private val note = item("progress", "commentary")
    private val end = item("final", "final_answer")
    private val later = item("later", state = "succeeded")
    private fun apply(old: List<RemoteMessageNode>, vararg packet: RemoteMessageNode) =
        RemoteHistoryWindow(listOf(RemoteConversationPage(emptyList(), "older", emptyList(),
            nodes = packet.toList())), old.isEmpty()).applyTo(old)
    private fun RemoteMessageGroup.body() = projectRemoteMessages(displayMessages(nodes.map { node ->
        RemoteMessage(node.id, node.turnId, null, node.role, if (node.activity == null) node.id else "", 1,
            phase = node.phase, activity = node.activity?.let {
                RemoteActivity("tool", "execute_shell_command", node.id, "result-${node.id}", it.state)
            })
    })).single()

    @Test fun detachedRunningCommandCannotTrimCommentaryOrResetAnOpenDetailsPage() {
        val first = apply(emptyList(), start, note, later)
        val moving = apply(first, start, later, item("more"))
        assertEquals(listOf("job", "progress", "later", "more"), moving.map { it.id })
        val initial = projectRemoteTopology(moving, null).single().body()
        assertEquals(ToolExecutionStates.BACKGROUND_RUNNING, initial.segments!!.first().toolState)
        val selected = initial.segmentDetailRequest(listOf(1), false).pinned!!
        val replay = apply(moving, note, later, item("more"), done, end)
        assertEquals(replay, apply(replay, done, later, item("more"), end))
        val group = projectRemoteTopology(replay, null).single()
        val body = group.body()
        assertEquals("job", group.stub.id)
        assertEquals(listOf("progress", "later", "more", "job", "final"), group.nodes.map { it.id })
        assertEquals(listOf("tool", "answer", "tool", "answer", "tool", "answer"), body.segments!!.map { it.type })
        val tools = body.detailSegments()
        assertEquals(3, tools.map { it.remoteSegmentId }.distinct().size)
        assertNull(tools.first().toolResult)
        assertEquals("result-job", tools.last().toolResult)
        assertEquals(selected, resolvePinnedSegments(selected, tools))
        assertEquals("job", tools.last().toolCallId)
        assertEquals("job", tools.first().toolArgs)
    }

    @Test fun completedHistoryAndBlockingShellHaveNoExtraLaunch() {
        val cold = apply(emptyList(), note, done, end)
        val group = projectRemoteTopology(cold, null).single()
        assertEquals(listOf("thought", "tool", "answer"), group.body().segments!!.map { it.type })
        val blocking = apply(apply(emptyList(), start), done, later)
        assertEquals(2, displayRemoteRows(blocking).size)
        assertTrue(blocking.none { it.background })
    }

    @Test fun overlappingJobsSettleOnceInArrivalOrderAcrossSteerAndCompact() {
        val second = start.copy(id = "other")
        val steer = item("user").copy(role = "user")
        val compact = item("compact").copy(compaction = "completed")
        val shown = apply(emptyList(), start, second, steer, later, compact)
        val result = apply(shown, second.copy(activity = RemoteNodeActivity("tool", "failed")), done, compact)
        val groups = projectRemoteTopology(result, null)
        assertEquals(groups.size, groups.distinctBy { it.stub.id }.size)
        assertEquals(listOf("job","other","user","later","compact","other","job"), displayRemoteRows(result).map { it.id })
        assertEquals(listOf("failed", "succeeded"), groups.last().body().detailSegments().map { it.toolState })
        assertEquals(2, groups.first().body().detailSegments().size)
    }

    @Test fun pinnedJobAloneCannotStopGapRecoveryOrOverwriteNewerRevisions() = runTest {
        val history = apply(emptyList(), start, note, later)
        fun page(vararg rows: RemoteMessageNode) =
            RemoteConversationPage(emptyList(), "earlier", emptyList(), nodes = rows.toList())
        val latest = page(done, end)
        var calls = 0
        val restored = liveHistoryWindow(history, latest, false) {
            check(++calls == 1)
            page(start, later, item("missed"))
        }.applyTo(history)
        assertEquals(1, calls)
        assertEquals(listOf("job", "progress", "later", "missed", "final"), restored.map { it.id })
        assertEquals("succeeded", restored.first().activity!!.state)
        assertEquals(restored.map { it.id }.toSet(), projectRemoteTopology(restored, null)
            .flatMap { it.nodes }.map { it.id }.toSet())
    }

    @Test fun reservedResultIdentifiersCannotCollideWithNativeOrGroupKeys() {
        val native = item(start.resultKey()).copy(turnId = "prior")
        val steer = item("u").copy(role = "user")
        val shown = apply(emptyList(), native, start, steer)
        val projected = projectRemoteTopology(apply(shown, done, steer), null)
        assertEquals(4, projected.size)
        assertEquals(4, projected.distinctBy { it.stub.id }.size)
    }

    @Test fun clickPinsBothSingleAndGroupTargetsAcrossInsertionsReorderRemovalAndHydration() {
        val a = item("a", state = "running")
        val b = item("b", state = "running")
        val selected = listOf(a, b)
        val body = RemoteMessageGroup(projectRemoteTopology(selected, null).single().stub, selected).body()
        val chosen = body.segmentDetailRequest(listOf(1), false).pinned!!
        val group = body.segmentDetailRequest(listOf(0,1), true).pinned!!
        val revised = chosen.single().copy(toolResult = "actual", remoteDetailRevision = "renewed")
        val new = listOf(MessageSegment("thought", "new", remoteSegmentId = "note"), revised, group.first())
        assertEquals(listOf(revised), resolvePinnedSegments(chosen, new))
        assertEquals(listOf(group.first(), revised), resolvePinnedSegments(group, new))
        assertEquals(chosen, resolvePinnedSegments(chosen, listOf(group.first())))
        assertEquals(detailSegmentAppearanceKey("m", 1, chosen.single()), detailSegmentAppearanceKey("m", 5, revised))
    }
}
