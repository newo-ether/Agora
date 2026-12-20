package com.newoether.agora.sync

import android.app.Application
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.local.RunEntity
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.Participant
import com.newoether.agora.model.RunEndReason
import com.newoether.agora.model.RunStatus
import com.newoether.agora.model.sync.SyncBlob
import com.newoether.agora.model.sync.SyncChat
import com.newoether.agora.model.sync.SyncMessage
import com.newoether.agora.model.sync.SyncRun
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class FullRoomSyncTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val pair = "1".repeat(64)
    private val run = "2".repeat(64)
    private val root = "3".repeat(64)
    private val input = "4".repeat(64)
    private val tool = "5".repeat(64)
    private val result = "6".repeat(64)
    private val answer = "7".repeat(64)
    private val bytes = "history".toByteArray()
    private val hash = MessageDigest.getInstance("SHA-256").digest(bytes).hexDigest()

    private fun history() = SyncChat(
        root, "Chat", listOf(SyncRun(run, null, 2, 1, 4)),
        listOf(SyncMessage(input, null, run, 0, 0, 4, 1, "Hello", null)),
    )

    private fun historyWithMedia(blob: SyncBlob): SyncChat {
        val ref = MEDIA_PREFIX + blob.hash
        val call = """{"type":"tool","toolCallId":"call_1","toolName":"demo","toolState":"succeeded","toolResult":"OK"}"""
        val image = """{"path":"$ref","mimeType":"image/png","sizeBytes":7}"""
        return history().copy(
            full = true, blobs = listOf(blob),
            messages = listOf(
                history().messages.single().copy(
                    detail = """{"images":["$ref"],"attachmentMeta":{"items":[{"type":"image","image_index":0,"imageArtifacts":[$image]}]}}""",
                ),
                SyncMessage(tool, input, run, 1, 1, 4, 2, "", null, """{"kind":"tool","segments":[$call]}"""),
                SyncMessage(result, tool, run, 2, 0, 4, 3, "OK", null,
                    """{"kind":"result","segments":[{"type":"tool","toolCallId":"call_1","toolImages":[$image]}]}"""),
                SyncMessage(answer, result, run, 3, 1, 4, 4, "Answer", null,
                    """{"thoughts":"Thinking","segments":[{"type":"tool","toolCallId":"call_1","toolRoundId":"$tool"}]}"""),
            ),
        )
    }

    private suspend fun exercise(block: suspend (ChatDatabase, RoomSyncStore) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(context, ChatDatabase::class.java).build()
        try {
            block(db, RoomSyncStore(db, context))
        } finally {
            db.close()
        }
    }

    private fun staged(): SyncBlob {
        val file = File(context.noBackupFilesDir, "peer-incoming/$pair/$hash.part")
        file.parentFile!!.mkdirs()
        file.writeBytes(bytes)
        return SyncBlob(hash, bytes.size.toLong(), file.absolutePath)
    }

    @Test fun firstSendSharesOnlyInsideTheAdmissionTransaction() = runBlocking {
        exercise { db, store ->
            val id = "new-chat"
            val chat = com.newoether.agora.data.local.ChatEntity(id = id, title = "Chat", lastUpdated = 3, dataChangedAt = 3)
            db.chatDao().upsertConversation(chat)
            assertTrue(runCatching { store.shareNew(pair, id) }.isFailure)
            assertTrue(runCatching {
                db.withTransaction {
                    store.shareNew(pair, id)
                    error("Admission was rejected")
                }
            }.isFailure)
            assertTrue(store.shared(pair).isEmpty())
            db.withTransaction { store.shareNew(pair, id) }
            assertEquals(setOf(id), store.full(pair).keys)
            assertTrue(store.export(pair).isEmpty())
        }
    }

    @Test fun localEditKeepsItsRevisionAndAdmitsAnUnrelatedSiblingAfterRestart() = runBlocking {
        exercise { db, store ->
            val old = history().copy(full = true)
            store.apply(pair, old)
            val id = store.full(pair).keys.single()
            val inputId = db.syncHistoryDao().messages(id).single().id
            val original = checkNotNull(db.chatDao().getMessage(inputId))
            db.chatDao().upsertMessage(original.copy(text = "Edited"))
            val edited = checkNotNull(store.exportRoot(pair, root))
            assertNotEquals(input, edited.messages.single().id)
            assertNotEquals(run, edited.runs.single().id)
            val reopened = RoomSyncStore(db, context)
            assertFalse(reopened.apply(pair, old))
            assertEquals(edited, reopened.exportRoot(pair, root))
            val concurrent = old.copy(
                runs = old.runs + SyncRun(tool, null, 2, 5, 6),
                messages = old.messages + SyncMessage(result, null, tool, 0, 0, 4, 5, "Sibling", null),
            )
            assertTrue(reopened.apply(pair, concurrent))
            assertFalse(reopened.apply(pair, concurrent))
            assertEquals(setOf("Edited", "Sibling"), db.syncHistoryDao().messages(id).map { it.text }.toSet())
            val forged = old.copy(messages = listOf(old.messages.single().copy(text = "Forged")))
            assertTrue(runCatching { reopened.apply(pair, forged) }.isFailure)
        }
    }

    @Test fun localDeletionIgnoresReplayAndLateChildrenButAcceptsANewBranch() = runBlocking {
        exercise { db, store ->
            val old = history().copy(
                full = true,
                messages = history().messages + SyncMessage(answer, input, run, 1, 1, 4, 3, "Deleted", null),
            )
            store.apply(pair, old)
            val id = store.full(pair).keys.single()
            val target = db.syncHistoryDao().messages(id).single { it.text == "Deleted" }
            assertTrue(db.chatDao().deleteMessageSubtree(id, target.id, listOf(target.id), emptyList(), "{}", "{}", 5L))
            val reopened = RoomSyncStore(db, context)
            assertEquals(input, reopened.exportRoot(pair, root)!!.messages.single().id)
            assertFalse(reopened.apply(pair, old))
            val concurrent = old.copy(
                runs = old.runs + listOf(SyncRun(tool, run, 2, 5, 6), SyncRun("8".repeat(64), run, 2, 7, 8)),
                messages = old.messages + listOf(
                    SyncMessage(result, answer, tool, 0, 0, 4, 5, "Hidden", null),
                    SyncMessage("9".repeat(64), input, "8".repeat(64), 0, 1, 4, 7, "Sibling", null),
                ),
            )
            assertTrue(reopened.apply(pair, concurrent))
            assertFalse(reopened.apply(pair, concurrent))
            assertEquals(setOf("Hello", "Sibling"), db.syncHistoryDao().messages(id).map { it.text }.toSet())
        }
    }

    @Test fun toolsAndVerifiedMediaRemainPortableAndNeverBecomeLiveWork() = runBlocking {
        exercise { db, store ->
            val incoming = historyWithMedia(staged())
            assertTrue(store.canReceiveFull(pair, root))
            assertTrue(store.apply(pair, incoming))
            val id = store.full(pair).keys.single()
            assertNull(db.chatDao().getLiveRun(id))
            val exported = store.exportRoot(pair, root)!!
            assertEquals(incoming.messages, exported.messages)
            assertEquals(1, exported.blobs.size)
            val owned = File(exported.blobs.single().path)
            assertNotEquals(owned.path, incoming.blobs.single().path)
            assertArrayEquals(bytes, owned.readBytes())
            val rows = db.syncHistoryDao().messages(id)
            val call = rows.single { it.id.startsWith("tool_") }
            val final = rows.single { it.text == "Answer" }
            val segment = Json.decodeFromString<List<MessageSegment>>(final.toolCallJson!!).single()
            assertEquals(call.id, segment.toolRoundId)
            assertNull(rows.single { it.id.startsWith("result_") }.consumedAtPass)
            assertFalse(exported.messages.any { it.detail?.contains(context.filesDir.path) == true })
            File(incoming.blobs.single().path).delete()
            assertFalse(store.apply(pair, incoming))
            assertEquals(owned.path, store.exportRoot(pair, root)!!.blobs.single().path)
            assertEquals(4, db.syncHistoryDao().messageCount(id))
        }
    }

    @Test fun automaticHistoryIncludesOnlyActiveConversationsOfThisPair() = runBlocking {
        exercise { db, store ->
            val text = history()
            val rich = text.copy(full = true, messages = listOf(text.messages.single().copy(
                detail = """{"tokenCount":42}""",
            )))
            store.apply(pair, text)
            val id = store.shared(pair).keys.single()
            assertFalse(store.canReceiveFull(pair, root))
            assertTrue(runCatching { store.apply(pair, rich) }.isFailure)
            assertEquals(text, store.exportRoot(pair, root))
            assertEquals(0, store.includeSharedHistory("9".repeat(64)))
            assertEquals(1, store.includeSharedHistory(pair))
            assertEquals(0, store.includeSharedHistory(pair))
            assertEquals(root, store.full(pair)[id])
            assertTrue(store.canReceiveFull(pair, root))
            assertTrue(store.apply(pair, rich))
            assertFalse(store.apply(pair, text))
            assertEquals(42, db.syncHistoryDao().messages(id).single().tokenCount)
            assertEquals(rich, store.exportRoot(pair, root))
            store.unshare(pair, id)
            assertEquals(0, store.includeSharedHistory(pair))
            assertFalse(store.canReceiveFull(pair, root))
        }
    }

    @Test fun importedImagePreviewsAndToolMediaShareWithoutAllowingOtherPrivateFiles() = runBlocking {
        exercise { db, store ->
            store.apply(pair, history())
            val id = store.shared(pair).keys.single()
            store.unshare(pair, id)
            val parent = db.syncHistoryDao().messages(id).single()
            val previews = List(14) { n ->
                File(context.filesDir, "img_${java.util.UUID.randomUUID()}.img").apply { writeBytes(byteArrayOf(n.toByte())) }
            }
            val tools = List(14) { n ->
                File(context.filesDir, "tool-media/test/$n.jpg").apply {
                    parentFile!!.mkdirs()
                    writeBytes(byteArrayOf(42, n.toByte()))
                }
            }
            db.chatDao().insertMessage(MessageEntity(
                "imported", id, parent.id, "", participant = Participant.USER, timestamp = 6,
                runId = parent.runId, runSequence = 1, images = (previews + tools).map { it.path },
            ))
            val shared = store.share(pair, id)
            val tree = checkNotNull(store.exportRoot(pair, shared))
            assertEquals(28, tree.blobs.size)
            assertEquals(28, TreeContent.parse(tree.messages.single { it.sequence == 1L }).images.size)
            assertFalse(tree.messages.any { it.detail?.contains(context.filesDir.path) == true })
            for (name in listOf("img_secret.img", previews.first().name + ".bak", "private", "img_" + "-".repeat(36) + ".img")) {
                val other = File(context.filesDir, name).apply { writeBytes(bytes) }
                assertTrue(runCatching { LocalMedia(context).index(other.path) }.isFailure)
            }
        }
    }

    @Test fun alteredBytesExternalPathsAndSensitiveFieldsFailClosed() = runBlocking {
        exercise { db, store ->
            val staged = staged()
            File(staged.path).writeText("altered")
            assertTrue(runCatching { store.apply(pair, historyWithMedia(staged)) }.isFailure)
            val external = File(context.filesDir, "private").apply { writeBytes(bytes) }
            assertTrue(runCatching { store.apply(pair, historyWithMedia(staged.copy(path = external.path))) }.isFailure)
            for (detail in listOf(
                """{"images":["file:///private"]}""",
                """{"segments":[{"type":"tool","signature":"forbidden"}]}""",
                """{"segments":[{"type":"tool","toolState":"running"}]}""",
            )) {
                val bad = history().copy(full = true, messages = listOf(history().messages.first().copy(detail = detail)))
                assertTrue(runCatching { store.apply(pair, bad) }.isFailure)
            }
            assertArrayEquals(bytes, external.readBytes())
            assertTrue(db.chatDao().getAllConversationIds().isEmpty())
        }
    }

    @Test fun desktopInlineRoundPreservesVisibleCallAndSelectsResultWithContinuation() = runBlocking {
        exercise { db, store ->
            val sibling = "0".repeat(64)
            val detail = """{"kind":"result","segments":[{"type":"tool","toolResult":"ok"}]}"""
            val source = history().copy(full = true, messages = listOf(
                history().messages.single(),
                SyncMessage(tool, input, run, 1, 1, 4, 2, "", null,
                    """{"segments":[{"type":"tool","toolName":"lookup"}]}"""),
                SyncMessage(sibling, tool, run, 2, 0, 4, 3, "", null, detail),
                SyncMessage(result, tool, run, 3, 0, 4, 3, "", null, detail),
                SyncMessage(answer, result, run, 4, 1, 4, 4, "Answer", null),
            ).sortedBy { it.id })
            assertTrue(store.apply(pair, source))
            val id = store.full(pair).keys.single()
            val rows = db.syncHistoryDao().messages(id)
            val visible = rows.single { it.id.startsWith(SYNC_INLINE_TOOL_PREFIX) }
            val selections = Json.decodeFromString<Map<String, String>>(
                db.chatDao().getConversation(id)!!.selectedBranchesJson!!,
            )
            assertEquals(rows.single { it.text == "Answer" }.parentId, selections[visible.id])
            assertEquals(source, store.exportRoot(pair, root))
        }
    }

    @Test fun localToolRowsExportHistoryWithoutProtocolStateTargetsOrCredentials() = runBlocking {
        exercise { db, store ->
            store.apply(pair, history())
            val id = store.shared(pair).keys.single()
            val parent = db.syncHistoryDao().messages(id).single()
            db.chatDao().insertRun(RunEntity(
                "r", id, parent.runId, RunStatus.COMPLETED, null, 6, 7, endedAt = 7,
                endReason = RunEndReason.MODEL_COMPLETED,
            ))
            val segments = """[{"type":"tool","toolName":"lookup","toolArgs":"password=abc",
                "toolResult":"file:///private/x","toolResultText":"https://example.org",
                "signature":"opaque","toolTarget":"/data/local/tmp"}]"""
            db.chatDao().insertMessage(MessageEntity(
                "tool_1", id, parent.id, "", participant = Participant.MODEL, timestamp = 6,
                runId = "r", runSequence = 0, toolCallJson = segments,
            ))
            assertNull(store.exportRoot(pair, root))
            store.share(pair, id, full = true)
            val exported = store.exportRoot(pair, root)!!.messages.single { it.role == 1 }
            val body = TreeContent.parse(exported)
            assertEquals("tool", body.kind)
            val segment = body.segments.single()
            assertEquals("password=abc", segment.toolArgs)
            assertEquals("file:///private/x", segment.toolResult)
            assertEquals("https://example.org", segment.toolResultText)
            assertNull(segment.signature)
            assertNull(segment.toolTarget)
            assertEquals(segments, db.chatDao().getMessage("tool_1")!!.toolCallJson)
        }
    }

    @Test fun legacyTracePreservesPublishedIdsUntilTheNextRealEdit() = runBlocking {
        exercise { db, store ->
            val shared = historyWithMedia(staged())
            val legacy = shared.copy(messages = shared.messages.map { row ->
                when (row.id) {
                    tool -> row.copy(detail = row.detail!!.replace(
                        "\"toolResult\":\"OK\"",
                        "\"toolArgs\":\"{}\",\"toolResult\":\"[redacted]\"",
                    ))
                    result -> row.copy(text = "[redacted]")
                    answer -> row.copy(detail = row.detail!!.replace("Thinking", "[redacted]"))
                    else -> row
                }
            })
            assertTrue(store.apply(pair, legacy))
            val sync = db.syncHistoryDao()
            // 2.3.8 retained the original Room rows alongside unversioned filtered projections.
            sync.rememberDetails(sync.details(root).map {
                it.copy(fingerprint = it.fingerprint.removePrefix("raw:"))
            })
            val id = store.full(pair).keys.single()
            val rows = sync.messages(id)
            val dao = db.chatDao()
            val call = dao.getMessage(rows.single { it.id.startsWith("tool_") }.id)!!
            val resultRow = dao.getMessage(rows.single { it.id.startsWith("result_") }.id)!!
            val answerRow = dao.getMessage(rows.single { it.text == "Answer" }.id)!!
            val segment = Json.decodeFromString<List<MessageSegment>>(call.toolCallJson!!).single()
            fun rawCall(value: String) = call.copy(toolCallJson = Json.encodeToString(listOf(
                segment.copy(toolArgs = "password=$value", toolResult = "/private/output"),
            )))
            dao.upsertMessage(rawCall("first"))
            dao.upsertMessage(resultRow.copy(text = "/private/output"))
            dao.upsertMessage(answerRow.copy(thoughts = "Look at /private/output"))

            repeat(2) {
                val reopened = RoomSyncStore(db, context)
                val snapshot = checkNotNull(reopened.exportRoot(pair, root))
                assertEquals(legacy.messages.toSet(), snapshot.messages.toSet())
                assertEquals(legacy.runs, snapshot.runs)
                assertEquals(hash, snapshot.blobs.single().hash)
                assertFalse(reopened.apply(pair, legacy))
            }
            dao.upsertMessage(rawCall("second"))
            val revised = checkNotNull(store.exportRoot(pair, root))
            assertNotEquals(run, revised.runs.single().id)
            val trace = revised.messages.map(TreeContent::parse)
            assertEquals("password=second", trace.single { it.kind == "tool" }.segments.single().toolArgs)
            assertEquals("/private/output", revised.messages.single { TreeContent.parse(it).kind == "result" }.text)
            assertEquals("Look at /private/output", trace.single { it.thoughts != null }.thoughts)
            assertEquals(hash, revised.blobs.single().hash)
        }
    }

    @Test fun newTraceRetainsCitationsAndLiteralPlaceholdersAreEditable() = runBlocking {
        exercise { db, store ->
            val citation = """{"url":"https://example.org/help","title":"Manual"}"""
            val body = TreeContent(thoughts = "Read /demo/readme", segments = listOf(
                MessageSegment(type = "citation", content = citation),
                MessageSegment(type = "tool", toolName = "lookup", toolArgs = "{}"),
            ))
            val first = history().copy(full = true, messages = listOf(
                history().messages.single().copy(detail = body.encoded()),
            ))
            assertTrue(store.apply(pair, first))
            assertEquals(first.messages, store.exportRoot(pair, root)!!.messages)
            val id = store.full(pair).keys.single()
            val row = db.chatDao().getMessage(db.syncHistoryDao().messages(id).single().id)!!
            val edited = body.segments.map { if (it.type == "tool") it.copy(toolArgs = "password=changed") else it }
            db.chatDao().upsertMessage(row.copy(toolCallJson = Json.encodeToString(edited)))
            val revision = store.exportRoot(pair, root)!!.messages.single()
            assertNotEquals(input, revision.id)
            assertEquals(edited, TreeContent.parse(revision).segments)
        }
    }

    @Test fun textOnlyDriftOnSharedAttachmentReissuesInsteadOfBlocking() = runBlocking {
        exercise { db, store ->
            assertTrue(store.apply(pair, historyWithMedia(staged())))
            val id = store.full(pair).keys.single()
            val original = checkNotNull(store.exportRoot(pair, root))
            val resultRow = db.syncHistoryDao().messages(id).single { it.id.startsWith("result_") }
            val resultEntity = checkNotNull(db.chatDao().getMessage(resultRow.id))
            val updatedSegments = Json.decodeFromString<List<MessageSegment>>(resultEntity.toolCallJson!!).map {
                it.copy(toolResult = "C:\\Users\\demo\\shot.png agora-media:0123456789abcdef")
            }
            db.chatDao().upsertMessage(resultEntity.copy(
                toolCallJson = kotlinx.serialization.json.Json.encodeToString(
                    kotlinx.serialization.builtins.ListSerializer(MessageSegment.serializer()),
                    updatedSegments,
                ),
            ))
            var failure: String? = null
            val revised = checkNotNull(store.exportRoot(pair, root) { failure = it })
            assertNull(failure)
            val reissued = revised.messages.single { it.detail?.contains("shot.png") == true }
            assertTrue(reissued.detail!!.contains(MEDIA_PREFIX + hash))
            assertTrue(reissued.detail!!.contains("agora-media:0123456789abcdef"))
            assertTrue(revised.messages.map { it.id }.intersect(original.messages.map { it.id }.toSet()).isEmpty())
            assertEquals(listOf(hash), revised.blobs.map { it.hash })
        }
    }

    @Test fun failedCommitDoesNotLeaveNewManagedFiles() = runBlocking {
        exercise { db, store ->
            val dir = File(context.filesDir, "images")
            val initial = dir.list().orEmpty().toSet()
            db.openHelper.writableDatabase.execSQL("""
                CREATE TRIGGER reject_sync BEFORE INSERT ON sync_facts
                BEGIN SELECT RAISE(ABORT, 'simulated failure'); END
            """)
            assertTrue(runCatching { store.apply(pair, historyWithMedia(staged())) }.isFailure)
            assertEquals(initial, dir.list().orEmpty().toSet())
            assertTrue(store.shared(pair).isEmpty())
        }
    }
}
