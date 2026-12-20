package com.newoether.agora.model.sync

// Path is private to the adapter. Only the hash and length are part of a signed manifest.
data class SyncBlob(val hash: String, val size: Long, val path: String)

data class SyncRun(
    val id: String, val parentId: String?, val status: Int, val startedAt: Long, val endedAt: Long,
)

data class SyncMessage(
    val id: String, val parentId: String?, val runId: String, val sequence: Long, val role: Int,
    val status: Int, val timestamp: Long, val text: String, val model: String?, val detail: String? = null,
)

data class SyncMember(
    val id: String, val parent: String?, val title: String, val runs: List<String>, val plan: String,
)

data class SyncChat(
    val root: String, val title: String, val runs: List<SyncRun>, val messages: List<SyncMessage>,
    val full: Boolean = false, val blobs: List<SyncBlob> = emptyList(),
    val members: List<SyncMember> = emptyList(), val snapshots: Map<String, String> = emptyMap(),
)
