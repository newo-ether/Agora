package com.newoether.agora.remote

import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.ToolExecutionStates
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Use the same projection for the timeline preview and the revision-pinned full sheet. */
internal fun MessageSegment.withRemoteToolContent(activity: RemoteActivity): MessageSegment {
    val native = remoteToolSource == RemoteSource.AGORA.id
    val running = activity.state == ToolExecutionStates.RUNNING
    val state = activity.state ?: ToolExecutionStates.SUCCEEDED.takeIf { !activity.imagePath.isNullOrBlank() }
    val common = copy(
        toolArgs = activity.arguments,
        toolState = state,
        toolResult = activity.result.takeUnless { running },
        toolProgress = activity.result.takeIf { running },
    )
    if (!native) return common
    val structured = activity.structuredResult?.takeIf { it.isNotBlank() }
        ?: if (!running && toolName in shellJobs) legacyJobEnvelope(activity.result) else null
    return common.copy(
        toolDisplayName = activity.displayName,
        toolTarget = activity.target,
        toolState = activity.displayState?.takeIf { it in nativeDisplayStates } ?: state,
        toolResultText = activity.resultText,
        toolStructuredResult = structured,
        toolProgressFraction = activity.progressFraction?.takeIf { running && it in 0f..1f },
    )
}

private val nativeDisplayStates = setOf("calling", "empty", "background_running", "timed_out")
private val shellJobs = setOf("shell_exec", "shell_job_get", "shell_job_wait", "shell_job_stop")

// Earlier desktop bridges sent only the model-facing job report. Only unpack
// a complete, recognizable header. Never interpret keys from the command output.
private fun legacyJobEnvelope(text: String?): String? {
    if (text == null || !text.startsWith("server: ")) return null
    val prefix = text.take(4096).replace("\r\n", "\n")
    val header = prefix.substringBefore("\n\n")
    if (header.length == prefix.length && text.length > 4096) return null
    val fields = linkedMapOf<String, String>()
    for (line in header.trimEnd().lineSequence()) {
        val key = line.substringBefore(": ")
        if (key !in setOf("server", "job_id", "description", "exit_code", "state") ||
            !line.contains(": ") || fields.put(key, line.substringAfter(": ")) != null) return null
    }
    val code = fields["exit_code"]?.toIntOrNull() ?: return null
    if (fields["server"].isNullOrBlank() || fields["job_id"].isNullOrBlank() ||
        fields["state"] !in setOf("succeeded", "failed", "stopped", "timed_out", "interrupted")) return null
    return buildJsonObject {
        fields.forEach { (key, value) -> if (key != "exit_code") put(key, value) }
        put("exit_code", code)
        put("output", text.replace("\r\n", "\n").substringAfter("\n\n", ""))
    }.toString()
}
