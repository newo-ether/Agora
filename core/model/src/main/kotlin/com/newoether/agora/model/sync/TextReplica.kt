package com.newoether.agora.model.sync

// Portable committed text only. No account, tool, local media, selection or execution state.
data class SyncRun(
    val id: String, val parentId: String?, val status: Int, val startedAt: Long, val endedAt: Long,
)

data class SyncMessage(
    val id: String, val parentId: String?, val runId: String, val sequence: Long, val role: Int,
    val status: Int, val timestamp: Long, val text: String, val model: String?,
)

data class SyncChat(
    val root: String, val title: String, val runs: List<SyncRun>, val messages: List<SyncMessage>,
)
