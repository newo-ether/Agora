package com.newoether.agora.data

import com.newoether.agora.data.repository.decodeStoredSelections
import com.newoether.agora.data.repository.encodeStoredSelections
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.local.RunEntity
import com.newoether.agora.model.Participant
import com.newoether.agora.model.RunEndReason
import com.newoether.agora.model.RunStatus
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.io.FileInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ArchiveInteropTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun exchangeConversationGraphs() = runBlocking(Dispatchers.IO) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val lab = System.getenv("AGORA_ARCHIVE_LAB_DIR")?.let(::File)
        val directory = lab ?: temp.root
        context.deleteDatabase(ChatDatabase.DB_NAME)
        val db = ChatDatabase.build(context)
        try {
            val dao = db.chatDao()
            val settings = mockk<SettingsManager> { every { conversations.values } returns flowOf(emptyMap()) }
            val exporter = DataExporter(context, settings, mockk(), mockk())
            suspend fun export(name: String) {
                val file = File(directory, "$name.agora")
                check(!file.exists())
                exporter.export(Uri.fromFile(file), setOf(DataExporter.ExportCategory.CONVERSATIONS), false)
                assertTrue(file.length() > 0L)
            }

            suspend fun restore(name: String, version: Int, answer: String) {
                val file = File(directory, "$name.agora")
                val strategy = DataImporter.ImportStrategy.REPLACE
                val media = NativeConversationMediaRestorer.RestoredMedia(emptyMap(), emptyMap(), emptyMap(), emptyList())
                val importer = NativeConversationGraphImporter(
                    database = db, chatDao = dao, importJson = Json { ignoreUnknownKeys = true },
                    mediaRestorer = NativeConversationMediaRestorer(context, Json), scheduleMaintenance = {},
                )
                NativeBackupArchive.open(FileInputStream(file).channel).use { zip ->
                    NativeConversationGraphSource.open(zip, version, temp.root).use { source ->
                        val headers = source.open().use { importer.readConversationGraphHeaders(it, strategy, media) { id -> id } }
                        importer.importConversationGraph(source, strategy, headers, media, version, null to emptySet())
                    }
                }
                val rows = dao.getMessagesByIds(listOf("u", "m")).associateBy { it.id }
                assertEquals("question", rows.getValue("u").text)
                assertEquals(answer, rows.getValue("m").text)
                assertEquals("u", rows.getValue("m").parentId)
                assertEquals("m", decodeStoredSelections(dao.getConversation("c")!!.selectedBranchesJson)["u"])
                assertTrue(dao.getRunsForConversationSnapshot("c").single().status.isTerminal)
            }

            if (lab != null && File(directory, "desktop-return.agora").exists()) {
                restore("desktop-return", 6, "Android ✓")
            } else {
                dao.upsertConversation(ChatEntity("c", "Android", lastUpdated = 2, dataChangedAt = 2,
                    selectedBranchesJson = encodeStoredSelections(mapOf(null to "u", "u" to "m")),
                    selectedRunBranchesJson = encodeStoredSelections(mapOf(null to "r"))))
                dao.insertRun(RunEntity("r", "c", null, RunStatus.COMPLETED, null, 1, 2,
                    endedAt = 2, endReason = RunEndReason.MODEL_COMPLETED))
                dao.insertMessage(MessageEntity("u", "c", text = "question", participant = Participant.USER,
                    timestamp = 1, runId = "r", runSequence = 0, consumedAtPass = 0))
                dao.insertMessage(MessageEntity("m", "c", "u", "Android ✓", participant = Participant.MODEL,
                    timestamp = 2, runId = "r", runSequence = 1, modelName = "model"))
                export("android")
                if (lab == null) {
                    restore("android", 6, "Android ✓")
                } else {
                    restore("desktop", 6, "partial answer")
                    export("android-return")
                    restore("legacy", 4, "legacy")
                    export("android-legacy")
                }
            }
        } finally {
            db.close()
            context.deleteDatabase(ChatDatabase.DB_NAME)
        }
    }
}
