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
        call("send_message", sendArgs(), "not_authorized")
        assertTrue(provider.definitions(ctx).isEmpty())
        coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()); client.stop(any(), any()) }
    }

    @Test fun noImplicitGrantsOrCrossRunDiscovery() = runTest {
        start(backgroundScope)
        assertEquals(2, provider.definitions(ctx).size)
        assertEquals(SessionToolGroup.REMOTE, SessionToolGroup.of(provider))
        val tools = ToolAdmission(conversationId = "phone", actions = InteractiveToolGrants(remoteRevision = ctx.revision))
        assertTrue(provider.definitionsFor(tools.forConversation(null, true)).isEmpty())
        call("list_devices", error = "not_authorized")
        browse()
        ctx = ctx.copy(effect = effect.copy(runId = "next"))
        call("get_conversation", conversation, "not_authorized")
        search()
        page = page.copy(access = access.copy(canonicalSessionRef = "changed"))
        call("get_conversation", conversation, "stale_target")
        ctx = ctx.copy(effect = effect.copy(conversationId = "foreign"))
        search()
        call("get_conversation", conversation, "not_authorized")
        enabled = false
        call("list_devices", error = "not_authorized")
        enabled = true
        revision.value++
        call("list_devices", error = "not_authorized")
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
        val job = launch { call("send_message", args, "not_authorized") }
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
        restored.awaitReady()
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
