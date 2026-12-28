package com.newoether.agora.ui.remote

import com.newoether.agora.remote.RemoteQuestion
import com.newoether.agora.tool.parseFileEditArgs
import com.newoether.agora.tool.parseFileMultiEditArgs
import com.newoether.agora.ui.chat.interaction.UserInteraction
import com.newoether.agora.ui.chat.message.ToolDetailBody
import com.newoether.agora.ui.chat.message.ToolDetailEditOperation
import com.newoether.agora.ui.chat.message.remoteFileChanges
import com.newoether.agora.ui.chat.message.remoteObject
import com.newoether.agora.ui.chat.message.remoteString
import com.newoether.agora.viewmodel.ShellActionDetail
import com.newoether.agora.viewmodel.ShellConfirmationController.PendingShellCommand
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** Project only this request. History, the last tool and message positions
 * cannot identify the operation the user is about to approve. */
internal fun RemoteQuestion.approvalCard(source: String, conversation: String): UserInteraction.ShellCommand {
    val item = questions.single()
    val raw = item.question
    val preview = runCatching { preview(raw) }.getOrNull()
    val pending = PendingShellCommand(
        id = 1L, conversationId = conversation, deferred = CompletableDeferred(),
        server = item.header.takeIf { it.isNotBlank() && it != approval } ?: source,
        summary = preview?.command ?: raw, description = preview?.description.orEmpty(),
        detail = preview?.file, singleUse = true, cancelTurn = cancelTurn,
    )
    return UserInteraction.ShellCommand(pending, preview?.patch, preview?.additional.orEmpty())
}

private data class Preview(
    val file: ShellActionDetail? = null,
    val patch: ToolDetailBody.Edit? = null,
    val command: String? = null,
    val description: String = "",
    val additional: String = "",
)

private fun RemoteQuestion.preview(raw: String): Preview? {
    approvalTool?.let { tool ->
        val args = tool.arguments
        return when (approval) {
            "fileChange" -> filePreview(tool.name, args)
            "commandExecution" -> if (tool.name == "shell_exec") commandPreview(args) else null
            else -> null
        }
    }
    // Original Claude CLI/Desktop hooks carry a tool name followed by the
    // complete native JSON input. Never parse executable text as a file tool.
    if (approval == "fileChange") {
        val name = raw.substringBefore('\n').trimEnd('\r')
        if (name in setOf("Write", "Edit", "MultiEdit", "file_write", "file_edit", "file_multi_edit")) {
            val args = raw.substringAfter('\n', "").remoteObject() ?: return null
            return filePreview(name, args)
        }
        val native = raw.remoteObject() ?: return null
        val changes = native["changes"] as? JsonArray ?: return null
        val patch = remoteFileChanges(changes) ?: return null
        val additional = native.remaining("itemId", "changes")
        val file = patch.files.singleOrNull()
        if (file?.operation == ToolDetailEditOperation.ADD) {
            val add = changes.single() as JsonObject
            return Preview(
                file = ShellActionDetail.Write(add.remoteString("path") ?: return null, add.remoteString("diff") ?: return null),
                additional = additional,
            )
        }
        return Preview(patch = patch, additional = additional)
    }
    if (approval != "commandExecution") return null
    // Only interpret a native envelope. A command itself can contain JSON.
    val native = raw.remoteObject() ?: return null
    if (native.remoteString("itemId").isNullOrBlank()) return null
    return commandPreview(JsonObject(native - "itemId"))
}

private fun commandPreview(args: JsonObject): Preview? {
    val command = args.remoteString("command")?.takeIf(String::isNotBlank) ?: return null
    return Preview(
        command = command, description = args.remoteString("description").orEmpty(),
        additional = args.remaining("command", "description"),
    )
}

private fun filePreview(name: String, args: JsonObject): Preview? {
    val path = (args.remoteString("path") ?: args.remoteString("file_path"))?.takeIf(String::isNotBlank) ?: return null
    if ("file_path" in args && "path" in args) return null
    val description = args.remoteString("description").orEmpty()
    val fields = JsonObject(args - setOf("description", "file_path", "path"))
    if (name == "Write" || name == "file_write") {
        val content = args.remoteString("content") ?: return null
        return Preview(ShellActionDetail.Write(path, content), description = description, additional = fields.remaining("content"))
    }
    if (name !in setOf("Edit", "MultiEdit", "file_edit", "file_multi_edit")) return null
    val batch = args["edits"] as? JsonArray
    if (batch == null && (name in setOf("MultiEdit", "file_multi_edit") || "edits" in args)) return null
    val editKeys = setOf("old_string", "new_string", "replace_all")
    for (value in batch ?: listOf(args)) {
        val edit = value as? JsonObject ?: return null
        if (batch != null && edit.keys.any { it !in editKeys }) return null
        if (edit.remoteString("old_string").isNullOrEmpty() || edit.remoteString("new_string") == null) return null
        if ("replace_all" in edit && (edit["replace_all"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == null) return null
    }
    val edits = if (batch != null) parseFileMultiEditArgs(args) else parseFileEditArgs(args)
    return Preview(
        ShellActionDetail.Edit(path, edits.getOrNull() ?: return null), description = description,
        additional = if (batch != null) fields.remaining("edits") else fields.remaining(*editKeys.toTypedArray()),
    )
}

// Preserve additional permissions, working directory, checksums, etc.
private fun JsonObject.remaining(vararg names: String): String =
    JsonObject(this - names.toSet()).takeIf { it.isNotEmpty() }?.toString().orEmpty()
