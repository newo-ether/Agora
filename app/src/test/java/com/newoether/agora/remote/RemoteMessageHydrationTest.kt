package com.newoether.agora.remote

import com.newoether.agora.ui.chat.message.infoModelLabel
import com.newoether.agora.ui.chat.message.tokenUsagePresentation
import com.newoether.agora.ui.chat.resolveMessagePayloadForRender
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteMessageHydrationTest {
    @Test fun wholeAdmittedPacketRemainsReadyForItsFirstLayoutWithinTheByteBudget() = runTest {
        val state = MutableStateFlow(snapshot())
        val hydration = RemoteMessageHydration(state, { _, _ -> error("Unexpected network") }, { throw it })
        val records = (0 until 128).map { index ->
            native.copy(id = "record-$index", turnId = "turn-$index", groupId = "record-$index", text = "Payload $index")
        }
        val metadata = records.map { node.copy(id = it.id, turnId = it.turnId, groupId = it.groupId, textLength = it.text.length) }
        val groups = projectRemoteTopology(metadata, RemoteRuntime("idle"))
        assertEquals(128, groups.size)
        val owner = state.value.owner!!
        hydration.accept(owner, page(records, metadata), groups, live = false)
        state.value = state.value.copy(messageGroups = groups)
        groups.forEachIndexed { index, group ->
            val message = hydration.cachedMessage(owner, group)
            assertEquals("Page body was evicted before its first frame", "Payload $index", message?.text)
            assertEquals("Payload $index", message!!.preparedMarkdown.values.single().content)
            assertTrue(message.preparedMarkdownBytes > 0)
        }
        assertTrue(hydration.retainedPayloadBytes <= 8L * 1024 * 1024)
    }

    private val native = RemoteMessage("answer", "turn", null, "assistant", "body", 1, groupId = "group")
    private val node = RemoteMessageNode("answer", "turn", null, "assistant", 1, "a".repeat(64), 4, groupId = "group")
    private fun page(messages: List<RemoteMessage>, nodes: List<RemoteMessageNode> = listOf(node)) =
        RemoteConversationPage(messages, null, emptyList(), nodes = nodes)
    private fun snapshot() = RemoteState(deviceId = "device", session = RemoteSession("session", "Task", "", 1),
        hydrationEnabled = true, messageGroups = projectRemoteTopology(listOf(node), RemoteRuntime("idle")))

    @Test fun desktopCompactDetailsStayVersionedWithoutBecomingOrdinaryAnswers() = runTest {
        val caps = RemoteCapabilities(history = true, live = true)
        val adapter = RemoteAdapter("agora-desktop", "agora", "desktop", "connected",
            nativeScopeId = "scope", capabilities = caps)
        val device = RemoteDevice("device", "Computer", "http://computer", RemoteDeviceStatus.CONNECTED,
            desktopStatus = RemoteDeviceStatus.CONNECTED, adapters = listOf(adapter), multiAdapter = true)
        val state = MutableStateFlow(snapshot().copy(devices = listOf(device),
            adapterSelections = mapOf("device" to adapter.id), session = RemoteSession("session", "Task", "", 1,
                access = RemoteSessionAccess("scope", "canonical", "binding", caps))))
        val owner = requireNotNull(state.value.payloadOwner)
        val hydration = RemoteMessageHydration(state, { _, _ -> error("Unexpected network") }, { throw it })
        val ids = mutableSetOf<String>()
        for ((i, status) in listOf("running", "running", "completed").withIndex()) {
            val marker = node.copy(id = "compact_a", textLength = 0, revision = i.toString().repeat(64),
                compaction = status, hasCompactDetail = i != 0)
            val detail = when (i) { 0 -> null; 1 -> "partial"; else -> "completed summary" }
            val body = native.copy(id = marker.id, text = "", compactDetail = detail)
            val group = projectRemoteTopology(listOf(marker), null).single()
            assertEquals("", group.stub.text)
            ids.add(group.stub.id)
            val packet = page(listOf(body), listOf(marker))
            assertEquals(detail.orEmpty().length * 2L, packet.topologyOnly(false).displayBytes)
            hydration.accept(owner, packet, listOf(group))
            state.value = state.value.copy(messageGroups = listOf(group))
            val result = hydration.observeMessage(owner, group.stub.id).filterNotNull().first()
            assertEquals(detail.orEmpty(), result.text)
            assertTrue(result.segments.isNullOrEmpty())
            assertEquals(group.stub.status, result.status)
            assertEquals(256L + 2L * detail.orEmpty().length, hydration.retainedRecordBytes)
        }
        assertEquals(1, ids.size)
        val oldGroup = state.value.messageGroups.single()
        state.value = snapshot()
        assertNull(hydration.cachedMessage(owner, oldGroup))
        val otherOwner = requireNotNull(state.value.payloadOwner)
        hydration.accept(otherOwner, page(listOf(native.copy(id = "compact_a", text = "", compactDetail = "other")),
            oldGroup.nodes), listOf(oldGroup))
        assertEquals("", hydration.cachedMessage(otherOwner, oldGroup)?.text)
    }

    @Test fun theSameIdWithANewerNativeRevisionCannotReplaceSelectedContentDuringHydration() = runTest {
        val state = MutableStateFlow(snapshot())
        val owner = requireNotNull(state.value.payloadOwner)
        val changed = node.copy(revision = "c".repeat(64))
        val hydration = RemoteMessageHydration(state, { _, _ ->
            page(listOf(native.copy(text = "edited elsewhere")), listOf(changed))
        }, { throw it })
        val group = state.value.messageGroups.single()
        val attempt = runCatching { hydration.loadMessages(owner, listOf(group.stub.id)) }
        assertTrue(attempt.exceptionOrNull() is IllegalArgumentException)
        assertNull(hydration.cachedMessage(owner, group))
        state.value = state.value.copy(messageGroups = projectRemoteTopology(listOf(changed), RemoteRuntime("idle")))
        assertEquals("edited elsewhere", hydration.loadMessages(owner, listOf(group.stub.id)).single().text)
    }

    @Test fun messageInfoSurvivesLazyCacheAndUsesTheOwnersLabelAndOnlyTheFinalReport() = runTest {
        val state = MutableStateFlow(snapshot())
        val owner = state.value.owner!!
        val report = kotlinx.serialization.json.Json.decodeFromString<RemoteMessage>(
            """{"id":"answer","turnId":"turn","clientId":null,"role":"assistant","text":"body","timestamp":1,
                "groupId":"group","modelName":"GPT 6.3 Astra (Relay)","tokenUsage":{"totalTokenCount":300,
                "inputTokenCount":200,"cachedInputTokenCount":0,"outputTokenCount":100,"generationDurationMs":2000}}""")
        val first = report.copy(id = "thought", activity = RemoteActivity(type = "thought"), text = "idea")
        val nodes = listOf(node.copy(id = "thought", activity = RemoteNodeActivity("thought")), node)
        val groups = projectRemoteTopology(nodes, null)
        state.value = state.value.copy(messageGroups = groups)
        val hydration = RemoteMessageHydration(state, { _, _ -> error("Unexpected network") }, { throw it })
        hydration.accept(owner, page(listOf(first, report), nodes), groups, live = false)
        val stub = groups.single().stub
        val cached = hydration.cachedMessage(owner, groups.single())!!
        val message = resolveMessagePayloadForRender(stub, null, null, cached)
        assertEquals("body", message.text)
        assertEquals(report.modelName, message.infoModelLabel(mapOf(report.modelName!! to "wrong"), emptyList(), true))
        val ui = tokenUsagePresentation(message.tokenUsage)
        assertEquals(300, message.tokenCount)
        assertEquals(200, ui.input)
        assertEquals(0, ui.cachedInput)
        assertEquals(100, ui.output)
        assertEquals(50.0, ui.generationTokensPerSecond!!, 0.001)
        assertEquals(message.tokenUsage, hydration.loadMessages(owner, listOf(stub.id)).single().tokenUsage)
        val old = projectRemoteMessages(listOf(report.copy(tokenUsage = null, modelName = "GPT 6.3 Astra"))).single()
        assertNull(old.tokenUsage)
        assertEquals("GPT 6.3 Astra", old.infoModelLabel(emptyMap(), emptyList(), true))
    }

    @Test fun invalidOrMissingUsageDoesNotTurnIntoZeroCounters() {
        assertNull(RemoteTokenUsage(generationDurationMs = 900).toUsage())
        assertNull(RemoteTokenUsage(outputTokenCount = -3, inputTokenCount = Long.MAX_VALUE).toUsage())
        val ui = tokenUsagePresentation(RemoteTokenUsage(totalTokenCount = 300, inputTokenCount = 200).toUsage())
        assertNull(ui.cachedInput)
        assertNull(ui.generationTokensPerSecond)
        assertEquals(100, ui.output)
    }

    @Test fun preparationPreservesReferenceLinksAndBothMathSettingsWhileStreamingStaysIncremental() = runTest {
        val state = MutableStateFlow(snapshot())
        val hydration = RemoteMessageHydration(state, { _, _ -> error("Unexpected network") }, { throw it })
        val owner = state.value.owner!!
        val text = "# Heading\n\nRead [guide][ref]. Formula: \$x + 1\$.\n\n[ref]: https://example.com"
        hydration.accept(owner, page(listOf(native.copy(text = text))), state.value.messageGroups, live = false)
        val completed = hydration.cachedMessage(owner, state.value.messageGroups.single())!!
        assertEquals(2, completed.preparedMarkdown.size)
        completed.preparedMarkdown.forEach { (content, parsed) ->
            assertEquals(content, parsed.content)
            assertTrue(parsed.linksLookedUp)
            assertEquals("https://example.com", parsed.referenceLinkHandler.find("[ref]"))
        }
        val runtime = RemoteRuntime("active", "turn", activeTurnHasUserMessage = true)
        val updated = node.copy(revision = "b".repeat(64))
        val groups = projectRemoteTopology(listOf(updated), runtime)
        hydration.accept(owner, page(listOf(native.copy(text = "Live")), listOf(updated)).copy(runtime = runtime), groups)
        state.value = state.value.copy(messageGroups = groups, runtime = runtime)
        val streaming = hydration.cachedMessage(owner, groups.single())!!
        assertEquals("Live", streaming.text)
        assertTrue(streaming.preparedMarkdown.isEmpty())
        assertEquals(0L, streaming.preparedMarkdownBytes)
    }

    @Test fun creatingOrUpdatingTopologyDoesNotReadBodiesAndHydrationKeepsAllStubPositions() = runTest {
        val state = MutableStateFlow(snapshot())
        var reads = 0
        val hydration = RemoteMessageHydration(state, { _, _ -> reads++; page(listOf(native)) }, { throw it })
        val before = state.value.messageGroups.map { it.stub }
        assertEquals(0, reads)
        val loaded = hydration.observeMessage(state.value.owner!!, "group").filterNotNull().first()
        assertEquals("body", loaded.text)
        assertEquals(1, reads)
        assertEquals(before, state.value.messageGroups.map { it.stub })
        assertEquals(loaded, hydration.loadMessages(state.value.owner!!, listOf("group")).single())
        assertEquals(1, reads)
    }

    @Test fun pageAdmissionPrimesVisibleBodiesWithoutAdditionalNetworkAndEvictionKeepsPositions() = runTest {
        val state = MutableStateFlow(snapshot())
        var reads = 0
        val hydration = RemoteMessageHydration(state, { _, _ -> reads++; page(listOf(native)) }, { throw it },
            maxRecordBytes = 512)
        val owner = state.value.owner!!
        hydration.accept(owner, page(listOf(native)), state.value.messageGroups)
        val before = state.value.messageGroups
        assertEquals("body", hydration.observeMessage(owner, "group").filterNotNull().first().text)
        assertEquals(0, reads)
        repeat(30) { index ->
            val record = native.copy(id = "other-$index", groupId = "other-$index", text = "x".repeat(100))
            val metadata = node.copy(id = record.id, groupId = record.groupId)
            val groups = projectRemoteTopology(listOf(metadata), null)
            state.value = state.value.copy(messageGroups = state.value.messageGroups + groups)
            hydration.accept(owner, page(listOf(record), listOf(metadata)), groups, live = false)
        }
        assertTrue(hydration.retainedRecordBytes <= 512)
        assertTrue(hydration.retainedPayloadBytes <= 512)
        assertEquals(before, state.value.messageGroups.take(before.size))
        assertEquals("body", hydration.loadMessages(owner, listOf("group")).single().text)
        assertEquals(1, reads)
    }

    @Test fun streamedPageUsesOriginalDeltaBoundariesButReopeningDoesNotAnimateOfflineHistory() = runTest {
        val state = MutableStateFlow(snapshot())
        val hydration = RemoteMessageHydration(state, { _, _ -> error("Unexpected network") }, { throw it })
        val owner = state.value.owner!!
        val runtime = RemoteRuntime("active", "turn", activeTurnHasUserMessage = true)
        suspend fun accept(text: String, revision: Char) {
            val metadata = node.copy(revision = revision.toString().repeat(64))
            val groups = projectRemoteTopology(listOf(metadata), runtime)
            hydration.accept(owner, page(listOf(native.copy(text = text)), listOf(metadata)).copy(runtime = runtime), groups)
            state.value = state.value.copy(messageGroups = groups, runtime = runtime)
        }
        accept("a", 'a')
        assertTrue(hydration.cachedMessage(owner, state.value.messageGroups.single())!!.segments!!.single().streamingTextDeltas.isEmpty())
        accept("ab", 'b')
        assertEquals(1, hydration.cachedMessage(owner, state.value.messageGroups.single())!!.segments!!.single()
            .streamingTextDeltas.single().codePointCount)
        hydration.resetStreaming()
        accept("abcdef", 'c')
        assertTrue(hydration.cachedMessage(owner, state.value.messageGroups.single())!!.segments!!.single().streamingTextDeltas.isEmpty())
    }

    @Test fun changingSelectionDuringPayloadReadCannotPublishOrCacheTheOldBody() = runTest {
        val state = MutableStateFlow(snapshot())
        val gate = CompletableDeferred<RemoteConversationPage>()
        val hydration = RemoteMessageHydration(state, { _, _ -> gate.await() }, { throw it })
        val read = async { hydration.loadMessages(state.value.owner!!, listOf("group")) }
        testScheduler.runCurrent()
        state.value = state.value.copy(session = null, messageGroups = emptyList())
        gate.complete(page(listOf(native)))
        try { read.await(); fail("Old selection must be cancelled") }
        catch (_: kotlinx.coroutines.CancellationException) {}
        assertTrue(state.value.messageGroups.isEmpty())
    }

    @Test fun stalePayloadRevisionIsRehydratedWhileUnchangedVisibleRowsUseOriginalCache() = runTest {
        val state = MutableStateFlow(snapshot())
        var reads = 0
        val hydration = RemoteMessageHydration(state, { _, _ -> reads++; page(listOf(native.copy(text = "body $reads")), state.value.messageGroups.single().nodes) }, { throw it })
        val owner = state.value.owner!!
        assertEquals("body 1", hydration.loadMessages(owner, listOf("group")).single().text)
        assertEquals("body 1", hydration.loadMessages(owner, listOf("group")).single().text)
        state.value = state.value.copy(messageGroups = projectRemoteTopology(
            listOf(node.copy(revision = "b".repeat(64))), RemoteRuntime("idle")))
        assertEquals("body 2", hydration.loadMessages(owner, listOf("group")).single().text)
        assertEquals(2, reads)
    }

    @Test fun hiddenThenReopenedPayloadRejectsTheEarlierReadEvenWhenOwnerAndRevisionMatch() = runTest {
        val state = MutableStateFlow(snapshot())
        val owner = requireNotNull(state.value.payloadOwner)
        val gate = CompletableDeferred<RemoteConversationPage>()
        var calls = 0
        val hydration = RemoteMessageHydration(state, { _, _ ->
            if (++calls == 1) gate.await() else page(listOf(native.copy(text = "current")))
        }, { throw it })
        val first = async { hydration.loadMessages(owner, listOf("group")) }
        try {
            testScheduler.runCurrent()
            assertEquals(1, calls)
            state.value = state.value.copy(hydrationEnabled = false)
            hydration.resetStreaming()
            state.value = state.value.copy(hydrationEnabled = true)
            gate.complete(page(listOf(native.copy(text = "stale"))))
            assertTrue(runCatching { first.await() }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
            assertNull(hydration.cachedMessage(owner, state.value.messageGroups.single()))
            assertEquals("current", hydration.loadMessages(owner, listOf("group")).single().text)
            hydration.resetStreaming()
            assertEquals("current", hydration.loadMessages(owner, listOf("group")).single().text)
            assertEquals(2, calls)
        } finally {
            first.cancel()
            gate.complete(page(emptyList()))
        }
    }

    @Test fun evictedBodiesDoNotAccumulateRevisionKeysAcrossHistoryPages() = runTest {
        val state = MutableStateFlow(snapshot())
        val hydration = RemoteMessageHydration(state, { _, _ -> error("Unexpected network") }, { throw it },
            maxRecordBytes = 4096)
        val owner = requireNotNull(state.value.payloadOwner)
        val groups = (0 until 32).map { index ->
            val id = "message-$index"
            val record = native.copy(id = id, turnId = id, groupId = id, role = "user", text = "Body $index")
            val metadata = node.copy(id = id, turnId = id, groupId = id, role = "user", textLength = record.text.length)
            val group = projectRemoteTopology(listOf(metadata), null).single()
            hydration.accept(owner, page(listOf(record), listOf(metadata)), listOf(group), live = false)
            group
        }
        val resident = groups.count { hydration.cachedMessage(owner, it) != null }
        assertTrue(resident in 1 until groups.size)
        assertTrue(hydration.retainedRevisionCount in resident..(2 * resident))
        assertTrue(hydration.retainedPayloadBytes <= 4096)
        assertTrue(hydration.retainedRecordBytes <= 4096)
    }
}
