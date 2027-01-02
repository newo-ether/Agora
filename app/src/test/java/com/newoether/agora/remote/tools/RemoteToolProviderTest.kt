package com.newoether.agora.remote.tools

import com.newoether.agora.model.RunEffectIdentity
import com.newoether.agora.remote.*
import com.newoether.agora.tool.SessionToolGroup
import com.newoether.agora.viewmodel.InteractiveToolGrants
import com.newoether.agora.viewmodel.ToolAdmission
import io.mockk.*
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemoteToolProviderTest {
    @get:Rule val temp = TemporaryFolder()
    private val paired = RemoteConnection("Desk", "https://host.invalid/", "a".repeat(64), cacheId = "pair")
    private val revision = MutableStateFlow(0L)
    private val connections = mockk<RemoteConnectionStore> {
        every { this@mockk.revision } returns this@RemoteToolProviderTest.revision
        coEvery { load() } returns listOf(paired)
    }
    private val caps = RemoteCapabilities(history = true, live = true, idleSend = true, activeSend = "native-steer", stop = true)
    private val source = RemoteAdapter("claude-code", "claude", "cli", "connected", nativeScopeId = "scope", capabilities = caps)
    private val access = RemoteSessionAccess("scope", "canonical", "binding", caps)
    private val row = RemoteSession("native", "Title", "/private", 1L, access = access)
    private val settings = RemoteToolSettings(enabled = true, deviceKeys = setOf("pair"), read = RemotePolicy.ASK)
    private var page = RemoteConversationPage(
        listOf(RemoteMessage("u", "one", null, "user", "hello", null),
            RemoteMessage("s", "one", null, "system", "hidden", null),
            RemoteMessage("a", "one", null, "assistant", "reply", null)),
        null, emptyList(), runtime = RemoteRuntime("idle"), access = access,
    )
    private var clientId = ""
    private var enabled = true
    private val client = mockk<FiloClient>()
    private val prompts = mutableListOf<RemoteConsent>()
    private var answer: suspend () -> Boolean = { true }
    private lateinit var store: RemoteToolStore
    private lateinit var provider: RemoteToolProvider
    private lateinit var ctx: RemoteToolAccess
    private lateinit var conversation: String
    private val effect = RunEffectIdentity("phone", 1L, "run", 0, "batch")

    private suspend fun start(scope: CoroutineScope, config: RemoteToolSettings = settings) {
        coEvery { client.connect() } returns RemoteDeviceStatus.CONNECTED
        every { client.adapters } returns listOf(source)
        every { client.scoped(any()) } returns client
        coEvery { client.sessions(any()) } returns RemoteSessionPage(listOf(
            row, row.copy(id = "second-native", title = "other", access = access.copy(canonicalSessionRef = "other"))), null)
        coEvery { client.conversation(any(), any()) } answers { page }
        coEvery { client.historyBodies(any(), any(), any(), any()) } answers { RemoteBodyPage(page) }
        coEvery { client.sendReceipt(any(), any(), any(), any()) } answers {
            clientId = thirdArg()
            RemoteSendReceipt(clientId = clientId, kind = "submitted_observed", state = "submitted")
        }
        coEvery { client.stop(any(), any()) } returns Unit
        store = RemoteToolStore(temp.root.resolve("preferences"), connections, scope)
        store.awaitReady()
        assertTrue(store.save(store.state.value, config))
        ctx = RemoteToolAccess(store.revision(), effect)
        provider = RemoteToolProvider(store, RemoteToolDirectory(connections) { _, _ -> client },
            RemoteToolReceipts(temp.root.resolve("receipts"), { it }, { it }),
            { prompts += it; answer() }, { enabled }, { it })
    }

    private suspend fun invoke(name: String, text: String, error: String? = null): JsonObject {
        val result = provider.executeOneShotResult(name, text, ctx)
        val json = Json.parseToJsonElement(result.text).jsonObject
        assertEquals(result.text, error != null, result.isError)
        if (error == null) return json.getValue("data").jsonObject
        assertEquals(result.text, error, json.getValue("error").jsonObject.string("code"))
        return json
    }

    private suspend fun call(action: String, fields: String = "", error: String? = null) =
        invoke(RemoteToolCatalog.CALL, """{"name":"$action","arguments":{$fields}}""", error)
    private suspend fun search() = invoke(RemoteToolCatalog.SEARCH, """{"query":""}""").getValue("tools").jsonArray
    private fun JsonObject.singleRow() = getValue("items").jsonArray.single().jsonObject
    private suspend fun browse() {
        assertEquals(8, search().size)
        val device = call("list_devices").singleRow().string("device_id")
        val harness = call("list_harnesses", """"device_id":"$device"""").singleRow().string("harness_id")
        assertEquals(source.id, harness)
        val rows = call("list_conversations", """"device_id":"$device","harness_id":"$harness"""")
        listOf("canonical", "/private", "native", "binding").forEach { assertFalse(it in rows.toString()) }
        val items = rows.getValue("items").jsonArray
        assertEquals(listOf("Title", "other"), items.map { it.jsonObject.string("title") })
        conversation = """"conversation_id":"${items.first().jsonObject.string("conversation_id")}""""
    }
    private suspend fun inspect() = call("get_conversation", conversation)
    private suspend fun sendArgs() = """$conversation,"mode":"idle","text":"private text","state_id":"${inspect().string("state_id")}""""
    private suspend fun lookup(op: JsonObject) = call("get_operation", """"operation_id":"${op.string("operation_id")}"""")

    @Test fun streamingTitleUsesOnlyACompleteRootOperationName() = runTest {
        start(backgroundScope)
        fun title(args: String?) = provider.presentationMetadata("remote_call_tool", args)?.displayName
        val prefix = """{"name":"read_messages"""
        assertNull(title(prefix))
        assertEquals("read_messages", title(prefix + '"'))
        assertEquals("read_messages", title(prefix + """","arguments":{"text":"""" + "x".repeat(100_000)))
        assertEquals("send_message", title("""{"arguments":{"name":"stop_turn"},"name":"send_\u006dessage"}"""))
        assertNull(title("""{"arguments":{"name":"stop_turn"}}"""))
        assertNull(title("""{"name":"stop_turn","name":"list_devices"}"""))
        assertNull(title("""{"name":"unknown_operation"}"""))
        assertNull(title("""{"name":42}"""))
        assertNull(provider.presentationMetadata("remote_search_tools", """{"name":"list_devices"}"""))
        assertTrue(prompts.isEmpty())
        coVerify(exactly = 0) { client.connect() }
    }

    @Test fun namedChildUsesHarnessNameAcrossDirectoryActionsAndConsent() = runTest {
        start(backgroundScope)
        coEvery { client.sessions(any()) } returns RemoteSessionPage(listOf(
            row.copy(title = "", parentId = "private-parent", agentName = "Hubble"),
            row.copy(id = "other", title = "Main", agentName = "Hubble",
                access = access.copy(canonicalSessionRef = "other")),
        ), null)
        search()
        val device = call("list_devices").singleRow().string("device_id")
        val route = """"device_id":"$device","harness_id":"${source.id}""""
        val item = call("list_conversations", """$route,"query":"hUBBle"""").singleRow()
        assertEquals("Hubble", item.string("title"))
        assertFalse("private-parent" in item.toString())
        conversation = """"conversation_id":"${item.string("conversation_id")}""""
        page = page.copy(runtime = RemoteRuntime("idle", title = "  "))
        val status = inspect()
        assertEquals("Hubble", status.string("title"))
        page = page.copy(runtime = RemoteRuntime("idle", title = "Internal label"))
        val history = call("read_messages", conversation)
        val sent = call("send_message", sendArgs())
        page = page.copy(runtime = RemoteRuntime("active", "two"))
        val turn = inspect().string("active_turn_id")
        val stopped = call("stop_turn", """$conversation,"turn_id":"$turn"""")
        listOf(item, status, history, sent, stopped, lookup(stopped)).forEach {
            assertEquals("Hubble", it.string("agent_name"))
        }
        assertEquals(3, prompts.size)
        assertTrue(prompts.all { it.title.startsWith("Hubble · ") })
    }

    @Test fun directMembersRequireBothGrantsAndNeverExposeNativeParentIds() = runTest {
        start(backgroundScope)
        browse()
        val device = call("list_devices").singleRow().string("device_id")
        val route = """"device_id":"$device","harness_id":"${source.id}""""
        val parent = conversation.substringAfter(""":"""").dropLast(1)
        val child = row.copy(id = "child", parentId = row.id, agentName = "Hubble",
            access = access.copy(canonicalSessionRef = "member"))
        coEvery { client.sessions(null) } returns RemoteSessionPage(listOf(child,
            child.copy(id = "denied", agentName = "Private", access = access.copy(capabilities = RemoteCapabilities())),
            child.copy(id = "sibling", parentId = "elsewhere", access = access.copy(canonicalSessionRef = "other"))), null)
        val fields = """$route,"parent_conversation_id":"$parent""""
        val member = call("list_conversations", fields).singleRow()
        assertEquals("Hubble", member.string("agent_name"))
        assertEquals(parent, member.string("parent_conversation_id"))
        assertFalse("parent_conversation_id" in call("list_conversations", route).toString())
        page = page.copy(access = access.copy(capabilities = RemoteCapabilities()))
        call("list_conversations", fields, "unsupported")
    }

    @Test fun titleQueryFillsAcrossSparseCatalogPagesAndBindsTheFilter() = runTest {
        start(backgroundScope)
        search()
        val device = call("list_devices").singleRow().string("device_id")
        val route = """"device_id":"$device","harness_id":"${source.id}""""
        coEvery { client.sessions(any()) } answers {
            val n = firstArg<String?>()?.toInt() ?: 0
            RemoteSessionPage(listOf(row.copy(title = if (n in setOf(7, 9)) "Match$n" else "other",
                id = "row$n", access = access.copy(canonicalSessionRef = "c$n"))), if (n < 9) (n+1).toString() else null)
        }
        val first = call("list_conversations", """$route,"query":"match","limit":1""")
        assertEquals("Match7", first.singleRow().string("title"))
        val more = """$route,"cursor":"${first.string("next_cursor")}""""
        call("list_conversations", """$more,"query":"other"""", "stale_cursor")
        val last = call("list_conversations", """$more,"query":"match"""")
        assertEquals("Match9", last.singleRow().string("title"))
        assertEquals(JsonNull, last["next_cursor"])
    }

    @Test fun blankRuntimeTitleRetainsOrdinaryListingWithoutExposingNativeId() = runTest {
        start(backgroundScope)
        browse()
        page = page.copy(runtime = RemoteRuntime("idle", title = " "))
        assertEquals("Title", inspect().string("title"))
        page = page.copy(runtime = RemoteRuntime("idle", title = row.id))
        assertEquals("Title", inspect().string("title"))
        assertFalse("agent_name" in inspect())
    }

    @Test fun endToEndSelectionReadSendReceiptStop() = runTest {
        start(backgroundScope)
        browse()
        val first = call("read_messages", """$conversation,"limit":1""")
        assertEquals("reply", first.singleRow().string("text"))
        val next = call("read_messages", """$conversation,"cursor":"${first.string("next_cursor")}"""")
        assertEquals("hello", next.singleRow().string("text"))
        val args = sendArgs()
        val op = call("send_message", args)
        assertEquals("submitted", lookup(op).string("status"))
        call("send_message", args, "stale_target")
        assertFalse("private text" in temp.root.resolve("receipts").readText())
        page = page.copy(runtime = RemoteRuntime("active", "two"),
            inputReceipts = listOf(RemoteInputReceipt(clientId, "two", "u", "submitted_observed", "submitted")))
        assertEquals("submitted", lookup(op).string("status"))
        page = page.copy(inputReceipts = listOf(page.inputReceipts.single().copy(state = "observed", turnId = "one")))
        assertEquals("delivered", lookup(op).string("status"))
        val turn = inspect().string("active_turn_id")
        val stopped = call("stop_turn", """$conversation,"turn_id":"$turn"""")
        assertEquals("stop_requested", stopped.string("status"))
        page = page.copy(runtime = RemoteRuntime("interrupted", completedTurnId = "two"))
        assertEquals("stopped", lookup(stopped).string("status"))
        assertEquals(listOf("read_messages", "read_messages", "send_message", "stop_turn"), prompts.map { it.action })
        assertTrue(prompts[2].detail.endsWith("private text"))
        coVerify(exactly = 1) { client.sendReceipt("native", "private text", clientId, emptyList()) }
        coVerify(exactly = 1) { client.stop("native", "two") }
    }

    @Test fun emptyNativePagesDoNotCostBodySlotsAndScanCanResume() = runTest {
        start(backgroundScope, settings.copy(read = RemotePolicy.ALLOW))
        browse()
        var calls = 0
        var gap = 7
        coEvery { client.historyBodies("native", any(), null, any()) } answers {
            calls++
            val n = secondArg<String?>()?.toInt() ?: 0
            RemoteBodyPage(if (n >= gap) page else page.copy(nextCursor = (n + 1).toString(), messages = listOf(
                page.messages.first().copy(phase = "commentary"), page.messages.last().copy(error = true),
                page.messages.last().copy(activity = RemoteActivity("thought")),
                page.messages.last().copy(activity = RemoteActivity("tool", "shell")),
                page.messages.last().copy(compactDetail = "completed"), page.messages.first().copy(text = " "),
            )))
        }
        val read = call("read_messages", """$conversation,"roles":["assistant"]""")
        assertEquals("reply", read.singleRow().string("text"))
        assertEquals(8, calls)
        assertEquals(JsonNull, read["next_cursor"])
        assertEquals(JsonPrimitive(false), read["scan_limited"])
        gap = 16
        val limited = call("read_messages", conversation)
        assertTrue(limited.getValue("items").jsonArray.isEmpty())
        assertEquals(JsonPrimitive(true), limited["scan_limited"])
        val more = """$conversation,"cursor":"${limited.string("next_cursor")}""""
        call("read_messages", """$more,"roles":["user"]""", "stale_cursor")
        val tail = call("read_messages", """$more,"roles":["assistant","user"]""")
        assertEquals(listOf("hello", "reply"), tail.getValue("items").jsonArray.map { it.jsonObject.string("text") })
        assertEquals(JsonNull, tail["next_cursor"])
        assertEquals(25, calls)
    }

    @Test fun bodyCursorSurvivesAppendAndEnforcesJsonBytesAndCodePoints() = runTest {
        start(backgroundScope, settings.copy(read = RemotePolicy.ALLOW))
        browse()
        val long = String(Character.toChars(0x1f600)).repeat(4100)
        page = page.copy(messages = (1..4).map { page.messages.first().copy(id = "$it", text = "$it$long") })
        val first = call("read_messages", conversation)
        val items = first.getValue("items").jsonArray
        assertEquals(2, items.size)
        assertTrue(items.toString().toByteArray().size <= 32768)
        for (item in items) {
            val text = item.jsonObject.string("text")
            assertEquals(4000, text.codePointCount(0, text.length))
            assertEquals(JsonPrimitive(true), item.jsonObject["truncated"])
        }
        page = page.copy(messages = page.messages + page.messages.last().copy(id = "new"))
        val next = call("read_messages", """$conversation,"cursor":"${first.string("next_cursor")}"""")
        assertEquals(listOf("1", "2"), next.getValue("items").jsonArray.map { it.jsonObject.string("text").take(1) })
        assertEquals(JsonNull, next["next_cursor"])
    }

    @Test fun roleSearchReturnsOnlyBoundedExcerptsAndBindsQuery() = runTest {
        start(backgroundScope, settings.copy(read = RemotePolicy.ALLOW))
        browse()
        val text = "z".repeat(5000) + "literal.*" + "q".repeat(500)
        page = page.copy(messages = listOf(page.messages.first().copy(text = text), page.messages.last().copy(text = text)))
        val search = """$conversation,"query":"Literal.*","limit":1"""
        val result = call("read_messages", search)
        val item = result.singleRow()
        assertEquals("assistant", item.string("role"))
        assertTrue(item.string("text").contains("literal.*"))
        assertEquals(240, item.string("text").length)
        assertFalse("text_cursor" in item)
        val cursor = """"cursor":"${result.string("next_cursor")}""""
        call("read_messages", """$conversation,$cursor,"query":"other"""", "stale_cursor")
        assertEquals("user", call("read_messages", "$search,$cursor").singleRow().string("role"))
        every { client.adapters } returns listOf(source.copy(bodyHistory = true))
        coEvery { client.searchBodies("native", null, "user", 8, "literal") } returns
            RemoteBodyPage(page.copy(messages = listOf(page.messages.first().copy(text = "literal"))), RemoteBodyFields(bodySearch = true, bodyRoles = "user"))
        val hit = call("read_messages", """$conversation,"query":"literal","roles":["user"]""")
        assertEquals("literal", hit.singleRow().string("text"))
    }

    @Test fun batchStatusIssuesNoWriteCredentialsAndRejectsOneMissingGrant() = runTest {
        start(backgroundScope)
        search()
        val device = call("list_devices").singleRow().string("device_id")
        val rows = call("list_conversations", """"device_id":"$device","harness_id":"${source.id}"""")
        val ids = JsonArray(rows.getValue("items").jsonArray.map { it.jsonObject.getValue("conversation_id") })
        val fields = """"conversation_ids":$ids"""
        call("get_conversation", fields, "stale_target")
        coEvery { client.historyBodies("second-native", null, null, 1) } returns
            RemoteBodyPage(page.copy(access = access.copy(canonicalSessionRef = "other")))
        val result = call("get_conversation", fields)
        val items = result.getValue("items").jsonArray
        assertEquals(ids, JsonArray(items.map { it.jsonObject.getValue("conversation_id") }))
        assertTrue(items.all { it.jsonObject.keys == setOf("conversation_id", "status") })
        coVerify(exactly = 0) { client.conversation(any(), any()) }
    }

    @Test fun expiredChangedAndConsumedStatesNeverRenewOrSend() = runTest {
        val state = RemoteInputState("id", "signature", 100)
        fun reason(saved: RemoteInputState?, now: Long) =
            (runCatching { saved.verifyState("id", "different", now) }.exceptionOrNull() as RemoteToolFailure).reason
        assertEquals("state_expired", reason(state, 100))
        assertEquals("state_changed", reason(state, 99))
        assertEquals("state_unavailable", reason(null, 99))
        start(backgroundScope)
        browse()
        val info = inspect()
        assertTrue(java.time.Instant.parse(info.string("state_expires_at")).isAfter(java.time.Instant.now()))
        val fields = sendArgs()
        page = page.copy(runtime = RemoteRuntime("idle", completedTurnId = "changed"))
        val error = call("send_message", fields, "stale_target")
        assertEquals("state_changed", error.getValue("error").jsonObject.string("reason"))
        coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
    }

    @Test fun incrementalReadSeparatesNoUpdateAppendAndInvalidAnchor() = runTest {
        start(backgroundScope, settings.copy(read = RemotePolicy.ALLOW))
        browse()
        val anchor = call("read_messages", conversation).getValue("items").jsonArray.last().jsonObject.string("message_id")
        val fields = """$conversation,"after_message_id":"$anchor""""
        assertEquals("no_update", call("read_messages", fields).string("update_status"))
        val previous = page
        page = page.copy(messages = page.messages + page.messages.last().copy(id = "extra", text = "new"))
        val update = call("read_messages", fields)
        assertEquals("updated", update.string("update_status"))
        assertEquals("new", update.singleRow().string("text"))
        page = previous.copy(messages = previous.messages.dropLast(1))
        assertEquals("anchor_invalid", call("read_messages", fields).string("update_status"))
        page = previous
        val pending = async(Dispatchers.Default) { call("read_messages", """$fields,"wait_ms":5000""") }
        withContext(Dispatchers.Default) { delay(100) }
        pending.cancelAndJoin()
        assertTrue(pending.isCancelled)
        call("read_messages", """$conversation,"wait_ms":1""", "invalid_arguments")
    }

    @Test fun originRequiresAnExactReceiptAndDoesNotInferAHuman() = runTest {
        start(backgroundScope)
        browse()
        val receipt = call("send_message", sendArgs())
        val sent = page.messages.first().copy(clientId = clientId, turnId = "two")
        page = page.copy(messages = listOf(sent))
        assertEquals("unknown", call("read_messages", conversation).singleRow().string("origin"))
        assertEquals("delivered", lookup(receipt).string("status"))
        page = page.copy(messages = listOf(sent, sent.copy(id = "b", clientId = null), sent.copy(id = "c", turnId = "other")))
        val result = call("read_messages", conversation)
        assertEquals(listOf("remote_tool", "unknown", "unknown"), result.getValue("items").jsonArray.map { it.jsonObject.string("origin") })
        assertFalse(clientId in result.toString())
    }

    @Test fun continuationChecksFullRevisionAndNativeTime() = runTest {
        start(backgroundScope, settings.copy(read = RemotePolicy.ALLOW))
        browse()
        val long = page.messages.first().copy(text = "a".repeat(8000) + "end", timestamp = 1700000000123L)
        page = page.copy(messages = listOf(long))
        val first = call("read_messages", conversation).singleRow()
        assertEquals("2023-11-14T22:13:20.123Z", first.string("created_at"))
        val more = """$conversation,"text_cursor":"${first.string("text_cursor")}""""
        call("read_messages", """$more,"limit":1""", "invalid_arguments")
        val second = call("read_messages", more).singleRow()
        val last = call("read_messages", """$conversation,"text_cursor":"${second.string("text_cursor")}"""").singleRow()
        assertEquals("end", last.string("text"))
        assertEquals(first.string("message_id"), last.string("message_id"))
        assertFalse("text_cursor" in last)
        page = page.copy(messages = listOf(long.copy(text = long.text + "x")))
        call("read_messages", more, "stale_cursor")
        page = page.copy(messages = listOf(long.copy(turnId = "different")))
        call("read_messages", more, "stale_cursor")
    }

    @Test fun negotiatedHistoryNeverFallsBackAndGrantChangesDiscardPartialResults() = runTest {
        start(backgroundScope, settings.copy(read = RemotePolicy.ALLOW))
        browse()
        every { client.adapters } returns listOf(source.copy(bodyHistory = true))
        coEvery { client.historyBodies("native", null, "user", 8) } returns
            RemoteBodyPage(page.copy(messages = page.messages.take(1)), RemoteBodyFields(bodyRoles = "user"))
        assertEquals("hello", call("read_messages", """$conversation,"roles":["user"]""").singleRow().string("text"))
        coEvery { client.historyBodies("native", null, "user", 8) } throws IOException()
        call("read_messages", """$conversation,"roles":["user"]""", "offline")
        coVerify(exactly = 0) { client.conversation(any(), any()) }
        every { client.adapters } returns listOf(source)
        coEvery { client.historyBodies(any(), null, null, any()) } returns RemoteBodyPage(page.copy(nextCursor = "next"))
        coEvery { client.historyBodies(any(), "next", null, any()) } returns RemoteBodyPage(page.copy(access = access.copy(capabilities = RemoteCapabilities())))
        call("read_messages", conversation, "unsupported")
        coEvery { client.historyBodies(any(), "next", null, any()) } returns RemoteBodyPage(page.copy(nextCursor = "next"))
        call("read_messages", conversation, "stale_cursor")
        listOf("[]", """["user","user"]""", """["tool"]""", """["user",1]""", "null").forEach {
            call("read_messages", """$conversation,"roles":$it""", "invalid_arguments")
        }
    }

    @Test fun revocationAndReplacementPreventWrites() = runTest {
        start(backgroundScope)
        browse()
        page = page.copy(runtime = RemoteRuntime("running", "a"))
        val turn = inspect().string("active_turn_id")
        answer = { page = page.copy(runtime = RemoteRuntime("running", "b")); true }
        call("stop_turn", """$conversation,"turn_id":"$turn"""", "stale_turn")
        page = page.copy(runtime = RemoteRuntime("idle"))
        answer = { false }
        call("send_message", sendArgs(), "confirmation_denied")
        answer = { store.save(store.state.value, settings.copy(enabled = false)) }
        call("send_message", sendArgs(), "disabled")
        assertTrue(provider.definitions(ctx).isEmpty())
        coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()); client.stop(any(), any()) }
    }

    @Test fun crossRunReceiptNeedsNoSearchAndStillChecksOwnerAndCurrentPolicy() = runTest {
        start(backgroundScope, settings.copy(send = RemotePolicy.ALLOW))
        browse()
        val op = call("send_message", sendArgs())
        assertTrue(prompts.isEmpty())
        val id = """"operation_id":"${op.string("operation_id")}""""
        ctx = ctx.copy(effect = effect.copy(runId = "another", ownerToken = 2L))
        revision.value++
        assertTrue(store.save(store.state.value, store.state.value.settings.copy(read = RemotePolicy.DENY)))
        assertEquals(op.string("operation_id"), lookup(op).string("operation_id"))
        call("read_messages", conversation, "not_authorized")
        ctx = ctx.copy(effect = effect.copy(conversationId = "foreign"))
        call("get_operation", id, "operation_expired")
        ctx = ctx.copy(effect = effect)
        assertTrue(store.save(store.state.value, settings.copy(send = RemotePolicy.DENY)))
        call("get_operation", id, "not_authorized")
        assertTrue(store.save(store.state.value, settings.copy(deviceKeys = emptySet())))
        call("get_operation", id, "not_authorized")
        assertTrue(store.save(store.state.value, settings))
        call("get_operation", id, "stale_target")
        ctx = ctx.copy(revision = store.revision())
        call("get_operation", id, "operation_expired")
        coVerify(exactly = 1) { client.sendReceipt(any(), any(), any(), any()) }
    }

    @Test fun unrelatedEditsPreserveConsentButRevocationRetiresWriteState() = runTest {
        start(backgroundScope)
        browse()
        val args = sendArgs()
        assertTrue(store.save(store.state.value, settings.copy(send = RemotePolicy.DENY)))
        call("send_message", args, "not_authorized")
        assertTrue(store.save(store.state.value, settings))
        call("send_message", args, "stale_target")
        ctx = ctx.copy(effect = effect.copy(runId = "another"))
        answer = { store.save(store.state.value, settings.copy(read = RemotePolicy.DENY)) }
        call("send_message", sendArgs())
        assertEquals(1, prompts.size)
        coVerify(exactly = 1) { client.sendReceipt(any(), any(), any(), any()) }
    }

    @Test fun scheduledCallsUseTheSameRouterAndLivePolicyAsPhoneChat() = runTest {
        start(backgroundScope)
        val executor = com.newoether.agora.viewmodel.GenerationToolExecutor.forTest(listOf(provider))
        for (kind in listOf("task", "loop")) {
            val grant = InteractiveToolGrants(remoteRevision = store.revision()).forAutomation(kind)
            val tools = ToolAdmission(conversationId = effect.conversationId, actions = grant)
            assertEquals(setOf(RemoteToolCatalog.SEARCH, RemoteToolCatalog.CALL),
                executor.definitions(tools).map { it.function.name }.toSet())
            assertTrue(executor.definitions(tools.copy(disabledToolGroups = setOf("remote"))).isEmpty())
            assertTrue(executor.minimalDefinitions(tools).isEmpty())
            ctx = com.newoether.agora.tool.ToolProjection.remote.select(tools, effect.copy(runId = kind), null)
            browse()
            enabled = false
            call("list_devices", error = "disabled")
            enabled = true
        }
        answer = { false }
        call("send_message", sendArgs(), "confirmation_denied")
        assertEquals(1, prompts.size)
        coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
        assertTrue(store.save(store.state.value, settings.copy(enabled = false)))
        assertTrue(provider.definitions(ctx).isEmpty())
        call("list_devices", error = "disabled")
    }

    @Test fun noImplicitGrantsAndOptionalCrossRunDiscovery() = runTest {
        start(backgroundScope)
        assertEquals(2, provider.definitions(ctx).size)
        assertEquals(SessionToolGroup.REMOTE, SessionToolGroup.of(provider))
        val tools = ToolAdmission(conversationId = "phone", actions = InteractiveToolGrants(remoteRevision = ctx.revision))
        assertTrue(provider.definitionsFor(tools.forConversation(null, true)).isEmpty())
        call("list_devices").singleRow()
        browse()
        ctx = ctx.copy(effect = effect.copy(runId = "next", ownerToken = 2L))
        inspect()
        page = page.copy(access = access.copy(canonicalSessionRef = "changed"))
        call("get_conversation", conversation, "stale_target")
        ctx = ctx.copy(effect = effect.copy(conversationId = "foreign"))
        call("get_conversation", conversation, "not_found")
        enabled = false
        call("list_devices", error = "disabled")
        enabled = true
        revision.value++
        call("list_devices").singleRow()
        ctx = ctx.copy(effect = null)
        call("list_devices", error = "invalid_context")
        ctx = RemoteToolAccess(null, effect)
        call("list_devices", error = "invalid_context")
    }

    @Test fun unknownReplyIsRecordedAndNeverResent() = runTest {
        start(backgroundScope, settings.copy(send = RemotePolicy.ALLOW))
        browse()
        coEvery { client.sendReceipt(any(), any(), any(), any()) } throws IOException("private transport info")
        val op = call("send_message", sendArgs())
        assertEquals("unknown", lookup(op).string("status"))
        call("send_message", sendArgs(), "duplicate_pending")
        assertTrue(prompts.isEmpty())
        coVerify(exactly = 1) { client.sendReceipt(any(), any(), any(), any()) }
    }

    @Test fun streamingSteerAllowsMoreAssistantTextInSameTurn() = runTest {
        start(backgroundScope)
        browse()
        page = page.copy(runtime = RemoteRuntime("running", "a"))
        val status = inspect()
        val turn = status.string("active_turn_id")
        val state = status.string("state_id")
        answer = { page = page.copy(messages = page.messages + page.messages.last().copy(id = "continued")); true }
        val args = """$conversation,"mode":"steer","text":"continue","turn_id":"$turn","state_id":"$state""""
        assertEquals("submitted", call("send_message", args).string("status"))
    }

    @Test fun receiptsKeepTheirOriginalTimestampAcrossRestartAndExpire() = runTest {
        val file = temp.root.resolve("journal")
        val target = RemoteTarget("pair", source.id, "scope", "id", "canonical")
        fun journal() = RemoteToolReceipts(file, { it }, { it })
        val now = System.currentTimeMillis()
        val item = RemoteOperation("owner", target, "conv_a", "send_message", "request", null, "digest", created = now)
        journal().record(item)
        assertEquals(now, Json.parseToJsonElement(file.readText()).jsonArray.single().jsonObject.string("created").toLong())
        assertEquals(item, journal().lookup("owner", item.id))
        file.writeText(file.readText().replace(now.toString(), (now - 86_400_000L).toString()))
        val error = runCatching { journal().lookup("owner", item.id) }.exceptionOrNull()
        assertEquals("operation_expired", (error as RemoteToolFailure).code)
        assertEquals("[]", file.readText())
    }

    @Test fun revocationCancelsUnansweredPrompt() = runTest {
        start(backgroundScope)
        browse()
        val entered = CompletableDeferred<Unit>()
        val ended = CompletableDeferred<Unit>()
        answer = {
            entered.complete(Unit)
            try { awaitCancellation() } finally { ended.complete(Unit) }
        }
        val args = sendArgs()
        val job = launch { call("send_message", args, "disabled") }
        entered.await()
        assertTrue(store.save(store.state.value, settings.copy(enabled = false)))
        job.join()
        assertTrue(ended.isCompleted)
        coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
    }

    @Test fun emptyDeviceSelectionPublishesNothing() = runTest {
        start(backgroundScope, settings.copy(deviceKeys = emptySet()))
        assertNull(store.revision())
        assertTrue(provider.definitions(ctx).isEmpty())
        call("list_devices", error = "not_authorized")
        coVerify(exactly = 0) { client.connect() }
    }

    @Test fun selectedDevicesCoverEveryVerifiedSourceAndSkipUnselectedPairings() = runTest {
        val legacy = RemoteConnection("Earlier", "https://earlier.invalid/", "b".repeat(64))
        val excluded = RemoteConnection("Private", "https://private.invalid/", "c".repeat(64), cacheId = "excluded")
        coEvery { connections.load() } returns listOf(paired, legacy, excluded)
        start(backgroundScope, settings.copy(deviceKeys = setOf("pair", legacy.toolPairingKey)))
        search()
        every { client.adapters } returns RemoteSource.entries.reversed().map {
            source.copy(id = it.id, family = it.family, origin = it.origin)
        } + source.copy(id = "unverified")
        val devices = call("list_devices").getValue("items").jsonArray
        assertEquals(listOf("Desk", "Earlier"), devices.map { it.jsonObject.string("name") })
        coVerify(exactly = 2) { client.connect() }
        for (device in devices) {
            val key = device.jsonObject.string("device_id")
            val rows = call("list_harnesses", """"device_id":"$key"""").getValue("items").jsonArray
            assertEquals(RemoteSource.entries.map { it.id }, rows.map { it.jsonObject.string("harness_id") })
        }
        coEvery { connections.load() } returns listOf(paired)
        call("list_harnesses", """"device_id":"${devices.last().jsonObject.string("device_id")}"""", "stale_target")
    }

    @Test fun oldScopedOptInCannotGrantEntireDeviceAndNewPoliciesSurviveRestart() = runTest {
        val file = temp.root.resolve("scope")
        file.writeText("""{"revision":"old","settings":{"enabled":true,"grants":[{}],"send_message":"deny"}}""")
        val migrated = RemoteToolStore(file, connections, backgroundScope)
        migrated.awaitReady()
        assertNull(migrated.revision())
        val current = migrated.state.value
        assertFalse(current.settings.enabled)
        assertEquals(RemotePolicy.DENY, current.settings.send)
        assertTrue(current.settings.deviceKeys.isEmpty())
        val updated = current.settings.copy(enabled = true, deviceKeys = setOf("pair"), read = RemotePolicy.ASK)
        assertTrue(migrated.save(current, updated))
        val restored = RemoteToolStore(file, connections, backgroundScope)
        assertEquals(migrated.revision(), restored.admittedRevision())
        assertEquals(updated, restored.state.value.settings)
        assertNotNull(restored.revision())
        assertFalse("grants" in file.readText())
    }

    @Test fun strictSchemaAndPermissions() {
        val defaults = RemoteToolSettings()
        assertFalse(defaults.enabled)
        assertEquals(RemotePolicy.ALLOW, defaults.read)
        assertEquals(RemotePolicy.ASK, defaults.send)
        assertEquals(RemotePolicy.ASK, defaults.stop)
        assertEquals(8, RemoteToolCatalog.search("", defaults).size)
        assertEquals(4, RemoteToolCatalog.search("", defaults.copy(read = RemotePolicy.DENY, send = RemotePolicy.DENY, stop = RemotePolicy.DENY)).size)
        assertEquals(setOf("send_message"), RemoteToolCatalog.search("send_message", defaults).keys)
        assertTrue("stop_turn" in RemoteToolCatalog.search("停止", defaults))
        val idle = """"conversation_id":"conv_a","mode":"idle","text":"x","state_id":"state_a""""
        listOf("""{"limit":"1"}""", """{"limit":0}""", """{"refresh":true,"cursor":"cur_a"}""",
            """{"key":null}""").forEach {
            assertThrows(RemoteToolFailure::class.java) {
                RemoteToolCatalog.parse(RemoteToolCatalog.CALL, """{"name":"list_devices","arguments":$it}""")
            }
        }
        listOf("""$idle,"turn_id":"turn_a"""", idle.replace("idle", "steer"), idle.replace("x\"", " \"")).forEach {
            assertThrows(RemoteToolFailure::class.java) {
                RemoteToolCatalog.parse(RemoteToolCatalog.CALL, """{"name":"send_message","arguments":{$it}}""")
            }
        }
    }
}
