package com.newoether.agora.remote

import com.newoether.agora.model.MessageStatus
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class RemoteTopologyTest {
    @Test fun lateUserAtPacketBoundaryPrecedesExistingReplyAndUpdatesItsRevision() {
        val user = node("u", "user")
        val before = node("before")
        val after = node("after")
        val initial = admitRemoteNodes(emptyList(), listOf(user, before, after))
        val steer = node("steer", "user")
        val revised = after.copy(revision = "b".repeat(64), textLength = 130)
        val tool = node("tool").copy(activity = RemoteNodeActivity("tool"))
        val packet = listOf(steer, revised, tool)
        val merged = admitRemoteNodes(initial, packet)
        assertEquals(listOf("u", "before", "steer", "after", "tool"), merged.map { it.id })
        assertEquals(revised.revision, merged[3].revision)
        assertEquals(merged, admitRemoteNodes(merged, packet))
        val groups = projectRemoteTopology(merged, RemoteRuntime("active", "turn"))
        assertEquals(listOf("u", "before", "steer", "after"), groups.map { it.stub.id })
        assertEquals(listOf("after", "tool"), groups.last().nodes.map { it.id })
        assertEquals(MessageStatus.TOOL_CALLING, groups.last().stub.status)
    }

    @Test fun reorderedToolGroupKeepsItsKeyOnTheFragmentContainingItsAnchor() {
        val anchor = node("exec-anchor").copy(activity = RemoteNodeActivity("tool"))
        val second = node("exec-second").copy(activity = RemoteNodeActivity("tool"))
        val other = node("other", turn = "interleaved")
        val previous = admitRemoteNodes(emptyList(), listOf(anchor, second))
        val packet = listOf(second, other, anchor)
        val merged = admitRemoteNodes(previous, packet)
        val groups = projectRemoteTopology(merged, RemoteRuntime("active", "turn"))
        val stubs = groups.map { it.stub }
        val turns = com.newoether.agora.ui.chat.MessageListTurnCache().update(stubs)
        assertEquals(listOf("exec-second", "other", "exec-anchor"), turns.map { it.key })
        assertEquals(listOf(null, "exec-second", "other"), stubs.map { it.parentId })
        assertEquals(packet.map { it.id }, groups.flatMap { it.nodes }.map { it.id })
        val replay = admitRemoteNodes(merged, packet)
        assertEquals(stubs.map { it.id }, projectRemoteTopology(replay, null).map { it.stub.id })
    }

    @Test fun replayAcrossSplitAndOlderPagesKeepsEveryNativeNodeExactlyOnce() {
        val anchor = node("a")
        val b = node("b")
        val c = node("c")
        val turn = node("barrier", turn = "other")
        val compact = node("marker").copy(compaction = "completed")
        val previous = admitRemoteNodes(emptyList(), listOf(anchor, b, c))
        for (first in listOf(anchor, b, c)) for (last in listOf(anchor, b, c) - first) {
            val middle = (listOf(anchor, b, c) - first - last).single()
            val packet = listOf(first, turn, middle, compact, last)
            val merged = admitRemoteNodes(previous, packet + first)
            val old = node("old", turn = "history")
            val loaded = admitRemoteNodes(merged, listOf(old, old, first), older = true)
            assertEquals(listOf(old.id) + packet.map { it.id }, loaded.map { it.id })
            val groups = projectRemoteTopology(loaded, null)
            assertEquals(loaded.size, groups.map { it.stub.id }.toSet().size)
            for (group in groups.filter { it.nodes.isNotEmpty() }) {
                assertEquals(group.nodes.single().id, group.stub.id)
            }
        }
    }

    @Test fun generationPlaceholderCannotCollideWithAnIdenticallyNamedNativeNode() {
        val user = node("remote-active-turn", "user")
        val nodes = admitRemoteNodes(emptyList(), listOf(node("remote-node:remote-active-turn"), user))
        val groups = projectRemoteTopology(nodes, RemoteRuntime("active", "turn"))
        assertEquals(3, groups.map { it.stub.id }.toSet().size)
        assertEquals("remote-active-turn", groups.last().stub.id)
        assertEquals(user.id, groups[1].nodes.single().id)
    }

    @Test fun reorderedSnapshotKeepsTheNewOrderAndNeverDuplicatesAnOldRevision() {
        val initial = admitRemoteNodes(emptyList(), listOf(node("u", "user"), node("a"), node("b")))
        val reordered = listOf(node("b"), node("a").copy(textLength = 200))
        val merged = admitRemoteNodes(initial, reordered)
        assertEquals(listOf("u", "b", "a"), merged.map { it.id })
        assertEquals(200, merged.last().textLength)
    }

    @Test fun olderPagesPreserveCanonicalLazyItemsEvenWhenNativeRepliesCrossEveryPage() {
        fun record(id: String, role: String = "assistant") = RemoteMessage(id, "same-turn", null, role, id, 1)
        var nodes = admitRemotePage(emptyList(), bodyPage(listOf(record("visible")), "older", emptyList()))
        val cache = com.newoether.agora.ui.chat.MessageListTurnCache()
        val before = cache.update(projectRemoteTopology(nodes, null).map { it.stub }).single()
        repeat(200) { index ->
            val page = bodyPage(listOf(record("user-$index", "user"), record("older-$index")), "next", emptyList())
            nodes = admitRemotePage(nodes, page, older = true)
            val turns = cache.update(projectRemoteTopology(nodes, null).map { it.stub })
            assertSame(before, turns.first { it.key == before.key })
            assertEquals(listOf("visible"), turns.last().messages.map { it.id })
            assertNull(com.newoether.agora.ui.chat.messageListTailAnchorKey(turns))
        }
        assertEquals(401, nodes.size)
        assertEquals(nodes.size, nodes.map { it.id }.distinct().size)
    }

    @Test fun overlappingStreamUpdatesCannotReassignSealedPageKeysOrDropItsNativePrefix() {
        fun record(index: Int) = RemoteMessage("a$index", "turn", null, "assistant", "text $index", 1)
        var nodes = admitRemotePage(emptyList(), bodyPage((0..511).map(::record), null, emptyList()))
        val firstPage = projectRemoteTopology(nodes, null).single()
        nodes = admitRemotePage(nodes, bodyPage(listOf(record(511), record(512)), "older", emptyList()))
        val after = projectRemoteTopology(nodes, null)
        assertEquals(firstPage.stub, after.single().stub)
        assertEquals(firstPage.nodes, after.single().nodes.take(512))
        assertEquals((0..512).map { "a$it" }, nodes.map { it.id })
        val snapshot = nodes
        nodes = admitRemotePage(nodes, bodyPage(listOf(record(511), record(512)), "older", emptyList()))
        assertEquals(snapshot, nodes)
    }

    @Test fun liveTailKeepsItsFirstGroupThroughOverlapFullSnapshotsAndHistoryPrepend() = runBlocking {
        fun tool(i: Int) = RemoteMessage("t$i", "run", null, "assistant", "step $i", 1,
            activity = RemoteActivity("tool", state = "succeeded"))
        fun page(range: IntRange) = bodyPage(range.map(::tool), null, emptyList())
        val first = admitRemotePage(emptyList(), page(0..1023))
        val initial = projectRemoteTopology(first, null)
        assertEquals(listOf(512, 512), initial.map { it.nodes.size })
        for (branches in listOf(false, true)) {
            val live = liveHistoryWindow(first, page(0..1540), branches) { error("no more history") }.applyTo(first)
            val settled = liveHistoryWindow(live, page(0..1540), branches) { error("no more history") }.applyTo(live)
            val groups = projectRemoteTopology(settled, null)
            assertEquals(initial.map { it.stub }, groups.map { it.stub })
            assertEquals(listOf(512, 1029), groups.map { it.nodes.size })
            assertEquals(first, settled.take(first.size))
            val older = admitRemotePage(settled, page(-700..-1), older = true)
            assertEquals(listOf(512, 188, 512, 1029), projectRemoteTopology(older, null).map { it.nodes.size })
            assertEquals(settled, older.drop(700))
        }
    }

    @Test fun streamingGapLongerThanTheLoadedHistoryKeepsTheSameLazyItem() = runBlocking {
        val runtime = RemoteRuntime("active", activeTurnId = "run")
        fun packet(first: Int, last: Int, cursor: String?) = bodyPage((first..last).map {
            RemoteMessage("s$it", "run", null, "assistant", "", 1, activity = RemoteActivity("tool"))
        }, cursor, emptyList(), runtime)
        val original = admitRemotePage(emptyList(), packet(0, 1, "older"))
        for (branches in listOf(false, true)) {
            val cache = com.newoether.agora.ui.chat.MessageListTurnCache()
            val before = cache.update(projectRemoteTopology(original, runtime).map { it.stub }).single()
            val latest = packet(1024, 1535, "next")
            val window = liveHistoryWindow(original, latest, branches) {
                when (it) {
                    "next" -> packet(512, 1023, "first")
                    "first" -> packet(0, 511, "older")
                    else -> error("crossed the loaded start")
                }
            }
            val live = window.applyTo(original)
            assertEquals(1536, live.size)
            assertEquals((0..1535).map { "s$it" }, live.map { it.id })
            val groups = projectRemoteTopology(live, runtime)
            assertSame(before, cache.update(groups.map { it.stub }).single())
            assertEquals(1536, groups.single().nodes.size)
        }
    }

    @Test fun delayedNativeUserSplitsLiveAssistantGroupsWithUniqueStableKeys() {
        val user = node("u", "user")
        val before = node("a-before")
        val after = node("a-after")
        val delayed = node("steer", "user")
        val initial = admitRemoteNodes(emptyList(), listOf(user, before, after))
        val live = admitRemoteNodes(initial, listOf(user, before, delayed, after))
        val groups = projectRemoteTopology(live, null)
        assertEquals(listOf("u", "a-before", "steer", "a-after"), groups.map { it.stub.id })
        assertEquals(groups.size, groups.map { it.stub.id }.distinct().size)
        val cache = com.newoether.agora.ui.chat.MessageListTurnCache()
        val turns = cache.update(groups.map { it.stub })
        assertEquals(listOf("u", "steer"), turns.map { it.key })
        val extended = admitRemoteNodes(live, listOf(user, before, delayed, after, node("a-tail")))
        val next = projectRemoteTopology(extended, null)
        assertEquals(groups.map { it.stub.id }, next.map { it.stub.id })
        assertEquals(listOf("a-after", "a-tail"), next.last().nodes.map { it.id })
        val nextTurns = cache.update(next.map { it.stub })
        assertSame(turns.first(), nextTurns.first())
        val prepended = admitRemoteNodes(extended, listOf(node("older", turn = "old")), older = true)
        val olderTurns = cache.update(projectRemoteTopology(prepended, null).map { it.stub })
        nextTurns.forEach { original -> assertSame(original, olderTurns.first { it.key == original.key }) }
        assertEquals(extended.map { it.displayPageId }, prepended.drop(1).map { it.displayPageId })
        assertEquals(listOf("u", "a-before", "steer", "a-after"),
            projectRemoteTopology(admitRemoteNodes(emptyList(), listOf(user, before, delayed, after)), null).map { it.stub.id })
    }

    @Test fun continuousThoughtAndToolGroupsRespectDisplayPageLimitAndPreserveSealedFragments() {
        fun tool(index: Int) = RemoteMessage("tool-$index", "turn", null, "assistant", "", 1,
            activity = RemoteActivity(if (index % 2 == 0) "thought" else "tool", state = "succeeded"))
        val packet = bodyPage((0..1117).map(::tool), "older", emptyList())
        val nodes = admitRemotePage(emptyList(), packet)
        val groups = projectRemoteTopology(nodes, null)
        assertEquals(listOf(512, 512, 94), groups.map { it.nodes.size })
        val cache = com.newoether.agora.ui.chat.MessageListTurnCache()
        val before = cache.update(groups.map { it.stub })
        val answer = RemoteMessage("earlier-answer", "turn", null, "assistant", "Earlier", 1)
        val prepended = admitRemotePage(nodes, bodyPage(listOf(answer), null, emptyList()), older = true)
        val turns = cache.update(projectRemoteTopology(prepended, null).map { it.stub })
        before.forEach { original -> assertSame(original, turns.first { it.key == original.key }) }
        assertEquals(nodes, prepended.drop(1))
        val extended = admitRemotePage(nodes, bodyPage(listOf(tool(1117), tool(1118)), "older", emptyList()))
        assertEquals(listOf(512, 512, 95), projectRemoteTopology(extended, null).map { it.nodes.size })
        val complete = admitRemotePage(extended, bodyPage(listOf(tool(1118), answer.copy(id = "final")), null, emptyList()))
        assertEquals(listOf(512, 512, 96), projectRemoteTopology(complete, null).map { it.nodes.size })
    }

    private val revision = "a".repeat(64)
    private fun node(id: String, role: String = "assistant", turn: String = "turn") =
        RemoteMessageNode(id, turn, null, role, 1, revision, 100, groupId = if (role == "assistant") "group-$turn" else null)

    @Test fun splitTimelineUsesTheSameTextAndToolGapsAcrossGroupsAndPages() {
        for (page in listOf("first", "second")) {
            val records = listOf(
                node("report").copy(phase = "commentary", displayPageId = "first", displayGroupId = "a"),
                node("empty").copy(hasContent = false, displayPageId = page, displayGroupId = "b"),
                node("tools").copy(activity = RemoteNodeActivity("tool"), displayPageId = page, displayGroupId = "b"),
                node("more").copy(activity = RemoteNodeActivity("thought"), displayPageId = page, displayGroupId = "c"),
                node("answer").copy(phase = "final_answer", displayPageId = page, displayGroupId = "d"),
            )
            val stubs = projectRemoteTopology(records, null).map { it.stub }
            val gaps = com.newoether.agora.ui.chat.messageListPageTrailingSpacing(stubs)
            assertEquals(listOf(8, 0, 6, 24), stubs.map { gaps[it.id] })
        }
    }

    @Test fun largeTopologyHasStableBubbleKeysAndNoBodiesBeforeOrAfterPayloadRevisionChanges() {
        val nodes = (0..1000).flatMap { index ->
            listOf(node("u$index", "user", "t$index"), node("a$index", turn = "t$index"))
        }
        val before = projectRemoteTopology(nodes, RemoteRuntime("idle"))
        val changed = nodes.dropLast(1) + nodes.last().copy(revision = "b".repeat(64), textLength = 10000)
        val after = projectRemoteTopology(changed, RemoteRuntime("idle"))
        assertEquals(before.map { it.stub }, after.map { it.stub })
        assertEquals(2002, after.size)
        assertTrue(after.all { it.stub.text.isEmpty() && it.stub.segments == null })
        assertNotEquals(before.last().revision, after.last().revision)
    }

    @Test fun whitespaceOnlyNativeBodiesDoNotCreateEmptyStructuralCards() {
        assertTrue(projectRemoteTopology(listOf(node("blank").copy(hasContent = false)), null).isEmpty())
        assertEquals(1, projectRemoteTopology(listOf(node("u", "user").copy(hasContent = true)), null).size)
    }

    @Test fun transportPartsDoNotBecomeExtraBubblesOrAlterNativeToolCount() {
        val user = node("u", "user")
        val first = node("answer").copy(nativeId = "answer", textContinues = true)
        val part = first.copy(id = "filo-part:answer:16384", textOffset = 16384, textContinues = false)
        val tool = node("tool").copy(textLength = 0, activity = RemoteNodeActivity("tool", "succeeded"))
        val groups = projectRemoteTopology(listOf(user, first, part, tool), RemoteRuntime("idle"))
        assertEquals(listOf("u", "group-turn"), groups.map { it.stub.id })
        assertEquals(1, groups.last().nodes.count { it.activity?.type == "tool" })
        assertEquals(listOf(first.id, part.id, tool.id), groups.last().nodes.map { it.id })
    }

    @Test fun onlyTheNativeAcknowledgedActiveTailReceivesGenerationStatus() {
        val active = RemoteRuntime("active", "turn")
        assertTrue(projectRemoteTopology(emptyList(), active).isEmpty())
        val nodes = listOf(node("old", turn = "old"), node("u", "user"), node("thought").copy(activity = RemoteNodeActivity("thought")))
        val result = projectRemoteTopology(nodes, active)
        assertEquals(MessageStatus.SUCCESS, result.first().stub.status)
        assertEquals(MessageStatus.THINKING, result.last().stub.status)
        val answer = node("answer")
        assertEquals(MessageStatus.SENDING, projectRemoteTopology(nodes + answer, active).last().stub.status)
    }

    @Test fun pageAndStreamIncludeBodiesAndMetadataWithoutPerMessageRequests() = runBlocking {
        val session = "00000000-0000-0000-0000-000000000001"
        val message = RemoteMessage("a", "turn", null, "assistant", "body", 1)
        val page = bodyPage(listOf(message), "older", emptyList(), RemoteRuntime("idle"))
        val paths = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            assertEquals("Bearer " + "a".repeat(64), exchange.requestHeaders.getFirst("Authorization"))
            paths += exchange.requestURI.toString()
            val json = Json.encodeToString(page)
            val text = if (exchange.requestURI.path.endsWith("/events")) "data: $json\n\n" else json
            val bytes = text.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val client = applicationFixtureClient("http://127.0.0.1:" + server.address.port + "/", "a".repeat(64))
            assertEquals(page, client.conversation(session))
            assertEquals(1, paths.size)
            assertTrue(paths.single().endsWith("includeActivity=true&includeMetadata=true"))
            assertEquals(page, client.events(session).first())
            assertEquals(2, paths.size)
            assertTrue(paths.last().endsWith("events?view=paged"))
        } finally { server.stop(0) }
    }
}
