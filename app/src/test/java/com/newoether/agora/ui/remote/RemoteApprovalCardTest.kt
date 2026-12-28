package com.newoether.agora.ui.remote

import com.newoether.agora.remote.RemoteQuestion
import com.newoether.agora.ui.chat.message.ToolDetailEditOperation
import com.newoether.agora.viewmodel.ShellActionDetail
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class RemoteApprovalCardTest {
    private fun prompt(
        raw: String, kind: String = "fileChange", name: String? = null, args: String = "{}",
    ) = RemoteQuestion(
        "opaque", "original", listOf(RemoteQuestion.Item("decision", kind, raw)), kind,
        cancelTurn = true, approvalTool = name?.let { RemoteQuestion.Tool(it, Json.parseToJsonElement(args).jsonObject) },
    )

    @Test fun writeUsesMainCardAndDoesNotChangeTheAnswer() {
        val request = Json.decodeFromString<RemoteQuestion>(
            """{"id":"r","turnId":"t","approval":"fileChange","approvalTool":{"name":"file_write","arguments":{"path":"test.kt","content":"  1\n\n","description":"Add header"}},"questions":[{"id":"decision","header":"office","question":"edit\ntest.kt"}]}"""
        )
        val item = request.approvalCard("OpenCode CLI", "chat").pending
        assertEquals("office", item.server)
        assertEquals("Add header", item.description)
        assertEquals("chat", item.conversationId)
        assertEquals(ShellActionDetail.Write("test.kt", "  1\n\n"), item.detail)
        assertTrue(item.singleUse)
        val reply = request.reply(mapOf(1L to listOf(request.decision(true))))
        assertEquals("r", reply.requestId)
        assertEquals("t", reply.turnId)
        assertEquals(mapOf("decision" to listOf("allow-once")), reply.answers)
    }

    @Test fun nativeClaudeAndOpenCodeEditsUseExactReplacementAndPreserveFlags() {
        val batch = """{"file_path":"src/a","edits":[{"old_string":" a ","new_string":"","replace_all":true},{"old_string":"b","new_string":"\nc"}]}"""
        val card = prompt("MultiEdit\n" + batch).approvalCard("Claude", "1")
        val edit = card.pending.detail as ShellActionDetail.Edit
        assertEquals("src/a", edit.path)
        assertEquals(listOf(" a ", "b"), edit.edits.map { it.oldString })
        assertEquals(listOf("", "\nc"), edit.edits.map { it.newString })
        assertTrue(edit.edits[0].replaceAll)
        assertTrue(card.pending.cancelTurn)
        val single = prompt("edit\nsrc/a", name = "file_edit",
            args = """{"path":"src/a","old_string":"x","new_string":"y","expected_sha256":"keep"}""")
        val open = single.approvalCard("OpenCode CLI", "2")
        assertEquals("y", (open.pending.detail as ShellActionDetail.Edit).edits.single().newString)
        assertTrue(open.additional.contains("keep"))
        val write = prompt("Write\n{\"file_path\":\"a\",\"content\":\"\"}").approvalCard("Claude", "2")
        assertEquals(ShellActionDetail.Write("a", ""), write.pending.detail)
    }

    @Test fun codexPatchKeepsAllFilesAndExtraScope() {
        val request = prompt("""{"itemId":"i","reason":"scope","changes":[{"path":"a","kind":{"type":"add"},"diff":"abc\n"},{"path":"b","kind":{"type":"update","move_path":"c"},"diff":"@@ -1 +1 @@\n-before\n+after\n"}]}""")
        val result = request.approvalCard("Codex", "id")
        assertEquals(listOf(ToolDetailEditOperation.ADD, ToolDetailEditOperation.MOVE), result.patch!!.files.map { it.operation })
        assertTrue(result.additional.contains("scope"))
        assertFalse(result.additional.contains("itemId"))
        val add = prompt("""{"itemId":"i","changes":[{"path":"a","kind":"add","diff":"abc\n"}]}""")
        assertEquals(ShellActionDetail.Write("a", "abc\n"), add.approvalCard("Codex", "id").pending.detail)
    }

    @Test fun commandsKeepPermissionContextAndUnknownDataStaysLiteral() {
        val command = prompt("""{"itemId":"i","command":"echo ok","reason":"verify","cwd":"/here","additionalPermissions":{"network":true}}""", "commandExecution")
            .approvalCard("Codex", "t")
        assertEquals("echo ok", command.pending.summary)
        assertTrue(command.additional.contains("network"))
        assertTrue(command.additional.contains("/here"))
        for ((raw, kind) in listOf(
            "Write\n{\"path\":\"x\",\"content\":\"abc\"}" to "commandExecution",
            "Edit\n{\"path\":\"x\",\"old_string\":\"old\"}" to "fileChange",
            "edit\npath" to "fileChange",
            """{"changes":[{"kind":"future"}]}""" to "fileChange",
            "not json" to "commandExecution",
        )) {
            val card = prompt(raw, kind).approvalCard("native", "1")
            assertNull(card.pending.detail)
            assertNull(card.patch)
            assertEquals(raw, card.pending.summary)
        }
    }
}
