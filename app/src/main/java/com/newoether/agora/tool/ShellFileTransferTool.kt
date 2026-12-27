package com.newoether.agora.tool

import com.newoether.agora.api.ToolDefinition
import com.newoether.agora.api.ToolFunction
import com.newoether.agora.api.ToolParameters
import com.newoether.agora.api.ToolProperty
import com.newoether.agora.data.ShellDeviceConfig
import com.newoether.agora.sandbox.SandboxManager
import com.newoether.agora.util.ShellClient
import com.newoether.agora.viewmodel.GenerationContext
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonPrimitive

internal fun fileTransferDefinition(): ToolDefinition = ToolDefinition(function = ToolFunction(
    name = "file_transfer",
    description = "Copy one file (up to 1GiB) between Local Sandbox and Conch servers, or on the same server (SSH unsupported). " +
        "Keeps source, verifies SHA-256 without loading contents into context, and returns actual paths, byte count, and hashes.",
    parameters = ToolParameters(
        properties = mapOf(
            "source_server" to ToolProperty("string", "Source server name (see shell_list)."),
            "source_path" to ToolProperty("string", "Absolute source file path."),
            "destination_server" to ToolProperty("string", "Destination server name (see shell_list)."),
            "destination_path" to ToolProperty("string", "Absolute destination file path (parent directory must exist)."),
            "overwrite" to ToolProperty("boolean", "Optional (default false): atomically replace an existing regular destination file."),
        ),
        required = listOf("source_server", "source_path", "destination_server", "destination_path"),
    ),
))

internal suspend fun executeShellFileTransfer(
    arguments: String,
    ctx: GenerationContext,
    sandbox: SandboxManager?,
    confirm: suspend (ShellDeviceConfig?, String) -> Boolean,
    onProgress: (Float) -> Unit = {},
): String {
    val args = parseToolArgs(arguments)
    val sourceName = arg(args, "source_server")
    val destinationName = arg(args, "destination_server")
    val sourcePath = arg(args, "source_path")
    val destinationPath = arg(args, "destination_path")
    if (listOf(sourceName, destinationName, sourcePath, destinationPath).any { it.isBlank() }) {
        return jsonError("file_transfer", "source_server, source_path, destination_server and destination_path are required")
    }
    if (!ctx.shellEnabled) return jsonError("file_transfer", "Shell tools are disabled")
    val rawOverwrite = args["overwrite"]
    if (rawOverwrite != null && (rawOverwrite !is JsonPrimitive || rawOverwrite.isString ||
            rawOverwrite.content !in setOf("true", "false"))) {
        return jsonError("file_transfer", "overwrite must be a boolean")
    }
    val devices = ctx.enabledShellDevices
    fun device(name: String): ShellDeviceConfig? = devices.singleOrNull { it.name.equals(name, true) }
    fun endpoint(name: String): FileTransferEndpoint {
        if (name.equals("Local Sandbox", true)) {
            check(ctx.sandboxEnabled && sandbox != null) { "Local Sandbox is disabled or unavailable" }
            return FileTransferEndpoint("Local Sandbox", sandbox = sandbox)
        }
        val remote = device(name) ?: error("Unknown or ambiguous server: $name; use shell_list")
        check(remote.type != "ssh") { "file_transfer supports Local Sandbox and Conch; SSH server $name is unsupported" }
        return FileTransferEndpoint(remote.name, client = ShellClient(remote.serverUrl.trimEnd('/'), remote.apiKey, remote.conchPublicKey))
    }
    return try {
        val source = endpoint(sourceName)
        val destination = endpoint(destinationName)
        if (!confirm(device(destinationName), "copy $sourceName:$sourcePath to $destinationName:$destinationPath")) {
            return jsonError("file_transfer", "denied_by_user: the user declined this file transfer")
        }
        // Both credentials must still be authorized after the destination prompt.
        val current = ctx.enabledShellDevices
        check(listOfNotNull(device(sourceName), device(destinationName)).all { it in current }) {
            "Shell device was disabled or changed"
        }
        transferShellFile(source, sourcePath, destination, destinationPath, boolArg(args, "overwrite"), onProgress)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        jsonError("file_transfer", failure.message ?: "File transfer failed")
    }
}
