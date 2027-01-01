package com.newoether.agora.remote.tools

import com.newoether.agora.model.RunEffectIdentity
import com.newoether.agora.remote.*
import java.time.Instant
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

internal class RemoteToolSession(
    private val effect: RunEffectIdentity,
    revision: String,
    private val preferences: RemotePreferences,
    private val directory: RemoteToolDirectory,
    private val refs: RemoteToolHandles,
    private val receipts: RemoteToolReceipts,
    private val confirm: suspend (RemoteConsent) -> Boolean,
    private val checkAccess: () -> Unit,
    private val sourceName: (String) -> String,
    private val currentPolicy: (String) -> RemotePolicy,
) {
    private val settings = preferences.settings
    private val owner = remoteKey(effect.conversationId, revision)
    private fun deviceRef(id: String) = "dev_" + remoteKey(owner, id)
    private fun turnRef(id: String, turn: String) = "turn_" + remoteKey(owner, id, turn, preferences.epoch("stop_turn"))
    private fun ref(target: RemoteTarget) = "conv_" +
        remoteKey(owner, target.pairing, target.adapter, target.scope, target.id, target.canonical)

    suspend fun call(action: String, args: JsonObject): JsonObject {
        if (action == "get_operation") return operation(args.string("operation_id"))
        if (action.startsWith("list_")) return list(action, args)
        if (action == "get_conversation" && "conversation_ids" in args) {
            val statuses = args.getValue("conversation_ids").jsonArray.map { item ->
                checkAccess()
                val token = item.jsonPrimitive.content
                val target = refs.conversations.get(token)?.target ?: stale()
                if (ref(target) != token) throw RemoteToolFailure("not_found")
                if (target.pairing !in settings.deviceKeys) denied()
                val live = directory.inspect(target, statusOnly = true)
                buildJsonObject {
                    put("conversation_id", token)
                    put("status", live.status)
                }
            }
            return buildJsonObject { put("items", JsonArray(statuses)) }
        }
        val conversation = args.string("conversation_id")
        val row = refs.conversations.get(conversation) ?: stale()
        if (ref(row.target) != conversation) throw RemoteToolFailure("not_found")
        if (row.target.pairing !in settings.deviceKeys) denied()
        return when (action) {
            "get_conversation" -> describe(row, directory.inspect(row.target))
            "read_messages" -> messages(row, args)
            "send_message", "stop_turn" -> mutate(row, action, args)
            else -> invalid()
        }
    }

    private fun bookmark(key: String, args: JsonObject): RemotePageRef {
        val cursor = args.optional("cursor") ?: return RemotePageRef(key, null, 0, null)
        return refs.pages.get(cursor)?.takeIf { it.query == key }
            ?: throw RemoteToolFailure("stale_cursor", "refresh")
    }

    private fun page(items: List<JsonObject>, more: RemotePageRef?, bounded: Boolean? = null, agentName: String? = null, scanLimited: Boolean? = null) = buildJsonObject {
        agentName?.let { put("agent_name", it) }
        put("items", JsonArray(items))
        put("next_cursor", more?.let { newRemoteRef("cur").also { key -> refs.pages.put(key, it, 300) } })
        bounded?.let { put("bounded", it) }
        scanLimited?.let { put("scan_limited", it) }
    }

    private suspend fun list(action: String, args: JsonObject): JsonObject {
        val size = args.optional("limit")?.toInt() ?: 20
        val refresh = args.optional("refresh") == "true"
        val device = args.optional("device_id").orEmpty()
        val source = args.optional("harness_id").orEmpty()
        val filter = args.optional("query").orEmpty()
        val parentId = args.optional("parent_conversation_id")
        val pos = bookmark(remoteKey(owner, action, device, source, filter, parentId.orEmpty()), args)
        val selected = settings.deviceKeys.filterTo(mutableSetOf()) { device.isEmpty() || deviceRef(it) == device }
        if (selected.isEmpty()) throw RemoteToolFailure("not_found")
        if (action == "list_conversations") {
            val pairing = selected.singleOrNull() ?: invalid()
            val parent = parentId?.let { token ->
                val target = refs.conversations.get(token)?.target ?: stale()
                if (ref(target) != token || target.pairing != pairing || target.adapter != source)
                    throw RemoteToolFailure("not_found")
                directory.inspect(target)
                target
            }
            if (filter.isNotEmpty() || parent != null) {
                val result = pos.collectFiltered(size, 16, load = { cursor ->
                    checkAccess()
                    val batch = directory.sessions(pairing, source, cursor)
                    checkAccess()
                    val rows = batch.rows.filter {
                        (parent == null || parent.scope == batch.scope && it.parentId == parent.id && it.target != parent) &&
                            (it.title.contains(filter, true) || it.agentName?.contains(filter, true) == true)
                    }
                    FilteredBatch(rows, batch.next, batch.scope)
                }, identity = { ref(it.target) }) { row ->
                    conversationItem(if (parent == null) row else row.copy(authorizedParent = parent))
                }
                if (parent != null) directory.inspect(parent)
                return page(result.items, result.next, scanLimited = result.limited)
            }
            val batch = directory.sessions(pairing, source, pos.nativeCursor)
            return slice(pos, size, batch.rows.map { ref(it.target) }, batch.next) { conversationItem(batch.rows[it]) }
        }
        val devices = directory.devices(selected, refresh)
        if (action == "list_devices") {
            return slice(pos, size, devices.map { it.pairing }, null) { i ->
                val item = devices[i]
                buildJsonObject {
                    put("device_id", deviceRef(item.pairing)); put("name", item.name)
                    put("status", if (item.online) "online" else "offline")
                    put("checked_at", item.checkedAt)
                }
            }
        }
        val item = devices.singleOrNull() ?: stale()
        val sources = item.sources.filter { it.verifiedSource != null && it.nativeScopeId.isNotBlank() }
            .sortedBy { it.verifiedSource?.ordinal }
        return slice(pos, size, sources.map { remoteKey(it.id, it.nativeScopeId) }, null) { i ->
            val adapter = sources[i]
            val status = when {
                !item.online -> "offline"
                adapter.status == RemoteDeviceStatus.CONNECTED -> "online"
                adapter.status == RemoteDeviceStatus.CONNECTING -> "connecting"
                else -> "offline"
            }
            buildJsonObject {
                put("harness_id", adapter.id); put("name", sourceName(adapter.id).take(80))
                put("origin", adapter.origin)
                put("status", status); put("checked_at", item.checkedAt)
                put("catalog_access", status == "online" && adapter.capabilities.history)
            }
        }
    }

    private fun conversationItem(row: ToolSessionRow): JsonObject {
        val id = ref(row.target)
        refs.conversations.put(id, row)
        return buildJsonObject {
            put("conversation_id", id)
            put("title", row.displayTitle().ifBlank { null })
            row.authorizedParent?.let { parent ->
                val key = ref(parent)
                if (refs.conversations.get(key) == null) refs.conversations.put(key, ToolSessionRow(parent, "", 0, null, null))
                put("parent_conversation_id", key)
            }
            row.agentName?.let { put("agent_name", it) }
            put("updated_at", row.updated.takeIf { it in 1..253402300799L }?.let { Instant.ofEpochSecond(it).toString() })
            put("status", remoteState(row.status))
        }
    }

    private fun slice(
        pos: RemotePageRef, size: Int, keys: List<String>, next: String?, item: (Int) -> JsonObject,
    ): JsonObject {
        val signature = pos.checkPage(keys)
        val end = minOf(pos.offset + size, keys.size)
        return page((pos.offset until end).map(item), pos.advance(end, keys.size, signature, next))
    }

    private fun RemotePageRef.checkPage(keys: List<String>): String {
        val actual = remoteKey(*keys.toTypedArray())
        if (offset > keys.size || signature != null && signature != actual)
            throw RemoteToolFailure("stale_cursor", "refresh")
        return actual
    }

    private fun RemotePageRef.advance(end: Int, count: Int, sig: String, next: String?) = when {
        end < count -> copy(offset = end, signature = sig)
        next != null && next != nativeCursor -> RemotePageRef(query, next, 0, null)
        next != null -> throw RemoteToolFailure("stale_cursor", "refresh")
        else -> null
    }

    private fun describe(row: ToolSessionRow, live: VerifiedRemote) = buildJsonObject {
        val target = row.target
        val id = ref(target)
        val turn = live.turn
        val mode = live.mode?.takeIf { settings.send != RemotePolicy.DENY }
        put("conversation_id", id); put("device_id", deviceRef(target.pairing)); put("harness_id", target.adapter)
        put("title", row.displayTitle(live.page.runtime).ifBlank { null })
        row.agentName?.let { put("agent_name", it) }
        put("status", live.status)
        put("read_messages", if (live.grant.history) settings.read.name.lowercase() else "deny")
        put("send_message", if (mode != null) settings.send.name.lowercase() else "deny")
        put("stop_turn", if (turn != null && live.grant.stop) settings.stop.name.lowercase() else "deny")
        put("send_modes", JsonArray(listOfNotNull(mode?.let(::JsonPrimitive))))
        put("active_turn_id", turn?.let { turnRef(id, it) })
        put("state_id", mode?.let {
            put("state_expires_at", Instant.now().plusSeconds(120).toString())
            newRemoteRef("state").also { key -> refs.states.put(key, RemoteInputState(id, live.sendSignature()), 300) }
        })
    }

    private suspend fun ask(row: ToolSessionRow, live: VerifiedRemote, action: String, detail: String) {
        checkAccess()
        when (settings.policy(action)) {
            RemotePolicy.DENY -> denied()
            RemotePolicy.ALLOW -> return
            RemotePolicy.ASK -> {
                val title = row.displayTitle(live.page.runtime)
                val consent = RemoteConsent(action, effect.conversationId, live.device.name,
                    sourceName(row.target.adapter), title + " · " + ref(row.target).takeLast(8), detail)
                val allowed = withTimeoutOrNull(90_000) { confirm(consent) }
                    ?: throw RemoteToolFailure("confirmation_expired")
                if (!allowed) throw RemoteToolFailure("confirmation_denied")
                checkAccess()
            }
        }
    }

    private suspend fun messages(row: ToolSessionRow, args: JsonObject): JsonObject {
        val id = ref(row.target)
        val text = args.optional("text_cursor")?.let { token ->
            refs.texts.get(token)?.takeIf { it.conversation == id } ?: stalePage()
        }
        val count = if (text != null) 1 else args.optional("limit")?.toInt() ?: 8
        val roles = text?.roles?.split(',')?.toSet() ?: args["roles"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet()
            ?: setOf("user", "assistant")
        val filter = listOf("user", "assistant").filter { it in roles }.joinToString(",")
        val query = args.optional("query")?.also { if (it.isBlank()) invalid() }
        val after = args.optional("after_message_id")
        val wait = args.optional("wait_ms")?.toLong() ?: 0L
        val pos = bookmark(remoteKey(owner, "read", id, filter, after.orEmpty(), query.orEmpty()), args).let {
            if (text == null) it else it.copy(nativeCursor = text.cursor, fence = text.fence)
        }
        val first = directory.inspect(row.target, pos.nativeCursor, filter, count, query = query)
        ask(row, first, "read_messages", count.toString())
        val live = if (settings.read == RemotePolicy.ASK)
            directory.inspect(row.target, pos.nativeCursor, filter, count, query = query) else first
        if (live.signature != first.signature || live.adapter.bodyHistory != first.adapter.bodyHistory) stale()
        val sends = if ("user" in roles) receipts.sends(owner, row.target) else emptyList()
        val nativeTime = live.adapter.bodyHistory || live.adapter.source?.usesCodexMessages == false
        val expected = after?.let { refs.anchors.get(remoteKey(it, filter)) }
        suspend fun collect(head: VerifiedRemote): JsonObject {
            var reached = false
            var invalid = after != null && expected == null
            val result = pos.collectFiltered(
                count, if (live.adapter.bodyHistory) 1 else 16, 32 * 1024, sourceBudget = live.adapter.bodyHistory,
                load = { cursor ->
                    checkAccess()
                    val chunk = if (cursor == pos.nativeCursor) head
                        else directory.inspect(row.target, cursor, filter, count, head, query = query)
                    checkAccess()
                    val batch = chunk.page
                    val fence = remoteKey(batch.access?.binding.orEmpty(), chunk.adapter.bodyHistory.toString())
                    val bodies = batch.visibleBodies(roles, text != null).mapNotNull {
                        val message = if (query == null || chunk.fields.bodySearch) it else it.excerpt(query) ?: return@mapNotNull null
                        RemoteBody(message, fence, cursor, chunk.fields.textCursors[it.id])
                    }
                    if (after != null) {
                        val index = bodies.indexOfFirst { it.messageId(owner, id) == after }
                        if (index >= 0) {
                            reached = true
                            if (bodies[index].anchor(id, filter) != expected) invalid = true
                        }
                        if (invalid || reached) FilteredBatch(if (invalid) emptyList() else bodies.take(index), null, fence)
                        else FilteredBatch(bodies, batch.nextCursor, fence, chunk.fields.scanLimited)
                    } else if (text == null) FilteredBatch(bodies, batch.nextCursor, fence, chunk.fields.scanLimited)
                    else {
                        val current = bodies.singleOrNull { it.message.id == text.id } ?: stalePage()
                        if (text.revision != null && current.revision() != text.revision) stalePage()
                        if (text.revision == null && (!chunk.adapter.bodyHistory || current.textToken == text.cursor)) stalePage()
                        FilteredBatch(listOf(current), null, fence)
                    }
                },
                identity = { remoteKey(it.message.role, it.message.id) },
            ) { body ->
                if (text == null && query == null) refs.anchors.put(remoteKey(body.messageId(owner, id), filter), body.anchor(id, filter))
                body.project(owner, id, filter, refs, text?.offset ?: 0, nativeTime, sends)
            }
            val status = when {
                after == null -> null
                invalid || !reached && result.next == null -> "anchor_invalid"
                result.limited -> "scan_limited"
                result.next != null -> "more"
                result.items.isEmpty() && pos.nativeCursor == null && pos.anchor == null -> "no_update"
                else -> "updated"
            }
            val items = if (status == "anchor_invalid") emptyList() else result.items.asReversed()
            val payload = page(items, result.next, head.grant.historyMode != "complete", row.agentName, result.limited)
            if (query != null) return JsonObject(payload + ("search" to JsonPrimitive(true)))
            return if (status == null) payload else JsonObject(payload + ("update_status" to JsonPrimitive(status)))
        }
        val initial = collect(live)
        if (wait == 0L || initial.optional("update_status") != "no_update") return initial
        return withTimeoutOrNull(wait) {
            var value = initial
            while (value.optional("update_status") == "no_update") {
                delay(500)
                checkAccess()
                val head = directory.inspect(row.target, null, filter, count)
                if (head.page.access?.binding != live.page.access?.binding) stale()
                value = collect(head)
            }
            value
        } ?: initial
    }

    private fun VerifiedRemote.sendSignature() = remoteKey(signature, preferences.epoch("send_message"))

    private fun verifyMutation(target: RemoteTarget, live: VerifiedRemote, action: String, args: JsonObject, consume: Boolean) {
        val id = ref(target)
        if (action == "stop_turn" || args.optional("mode") == "steer") {
            if (live.turn?.let { turnRef(id, it) } != args.string("turn_id"))
                throw RemoteToolFailure("stale_turn", "refresh")
        }
        if (action == "stop_turn") {
            if (!live.grant.stop) throw RemoteToolFailure("unsupported")
        } else {
            if (args.string("text").isBlank()) invalid()
            if (args.string("mode") == "idle" && !live.grant.idleSend ||
                args.string("mode") == "steer" && live.grant.activeSend != "native-steer")
                throw RemoteToolFailure("unsupported")
            if (live.mode != args.string("mode")) throw RemoteToolFailure("busy", "refresh")
            refs.states.get(args.string("state_id"), consume).verifyState(id, live.sendSignature())
        }
    }

    private suspend fun mutate(row: ToolSessionRow, action: String, args: JsonObject): JsonObject {
        val target = row.target
        val first = directory.inspect(target)
        verifyMutation(target, first, action, args, false)
        val detail = if (action == "stop_turn") args.string("turn_id").takeLast(8)
            else args.string("mode") + "\n" + args.string("text")
        ask(row, first, action, detail)
        return refs.mutations.withLock {
            checkAccess()
            val live = directory.inspect(target)
            verifyMutation(target, live, action, args, true)
            if (action == "stop_turn" && first.turn != live.turn) stale()
            val op = RemoteOperation(owner, target, ref(target), action,
                remoteKey(effect.runId, effect.effectId, action, ref(target), args.toString()),
                live.turn, remoteKey(detail, live.turn.orEmpty()), created = System.currentTimeMillis())
            checkAccess()
            val admitted = receipts.record(op)
            if (admitted.id != op.id) return@withLock receipt(admitted)
            checkAccess()
            currentCoroutineContext().ensureActive()
            val response = submit(live, op, args)
            val recorded = try { receipts.update(response) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { op }
            receipt(recorded)
        }
    }

    private suspend fun submit(live: VerifiedRemote, op: RemoteOperation, args: JsonObject): RemoteOperation = try {
        withTimeoutOrNull(15_000) {
            if (op.action == "stop_turn") {
                live.client.stop(op.target.id, requireNotNull(op.turn))
                op.copy(status = "stop_requested")
            } else {
                val result = live.client.sendReceipt(op.target.id, args.string("text"), op.clientId)
                op.copy(status = if (result.state == "unconfirmed") "unknown" else "submitted",
                    turn = result.turnId.takeIf { it.isNotBlank() && result.state != "submitted" } ?: op.turn)
            }
        } ?: op
    } catch (e: CancellationException) { throw e }
    catch (_: FiloInputException) { op.copy(status = "rejected") }
    catch (e: FiloHttpException) {
        if (e.status in setOf(400, 401, 403, 404, 409, 413, 415, 429)) op.copy(status = "rejected") else op
    } catch (_: Exception) { op }

    private suspend fun operation(id: String): JsonObject {
        val saved = receipts.lookup(owner, id)
        if (saved.target.pairing !in settings.deviceKeys || currentPolicy(saved.action) == RemotePolicy.DENY) denied()
        directory.requirePairing(saved.target.pairing)
        if (saved.status in setOf("rejected", "delivered", "finished", "stopped")) return receipt(saved)
        val live = try { directory.inspect(saved.target) }
        catch (e: CancellationException) { throw e }
        catch (e: RemoteToolFailure) { if (e.code == "offline") return receipt(saved) else throw e }
        catch (_: java.io.IOException) { return receipt(saved) }
        return receipt(receipts.update(saved.observe(live.page)))
    }

    private fun receipt(operation: RemoteOperation) = buildJsonObject {
        checkAccess()
        if (currentPolicy(operation.action) == RemotePolicy.DENY) denied()
        put("operation_id", operation.id); put("conversation_id", operation.conversation)
        refs.conversations.get(operation.conversation)?.takeIf { it.target == operation.target }
            ?.agentName?.let { put("agent_name", it) }
        put("action", operation.action); put("status", operation.status)
        put("turn_id", operation.turn?.let { turnRef(operation.conversation, it) })
    }
}

private fun remoteState(status: String?) = when (status) {
    "active", "running" -> "running"
    "idle", "ready", "completed", "stopped", "failed", "interrupted" -> "idle"
    "waiting_input", "compacting" -> status
    else -> "unknown"
}

private val VerifiedRemote.turn get() = page.runtime?.takeIf { it.isRunning }?.activeTurnId?.takeIf(String::isNotBlank)
private val VerifiedRemote.status get() = when {
    page.runtime?.compacting == true -> "compacting"
    page.runtime?.question != null -> "waiting_input"
    page.runtime?.status == "notLoaded" && adapter.source?.usesCodexMessages == true && grant.idleSend -> "idle"
    else -> remoteState(page.runtime?.status)
}
private val VerifiedRemote.mode get() = when {
    status == "idle" && grant.idleSend && page.runtime?.activeTurnId == null -> "idle"
    status == "running" && turn != null && grant.activeSend == "native-steer" -> "steer"
    else -> null
}

private val VerifiedRemote.signature get() = remoteKey(
    page.access?.binding.orEmpty(), status, turn.orEmpty(), page.runtime?.completedTurnId.orEmpty(),
    page.nodes.lastOrNull { turn == null || it.role == "user" }?.let { remoteKey(it.id, it.revision) }.orEmpty(),
    page.messages.lastOrNull { turn == null || it.role == "user" }?.id.orEmpty(),
)
