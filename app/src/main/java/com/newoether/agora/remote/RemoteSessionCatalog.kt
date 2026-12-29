package com.newoether.agora.remote

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * The last catalog one device+adapter pair served; returning to a tab repaints from it and a
 * background refresh replaces it silently.
 */
internal data class SessionCatalogCache(val sessions: List<RemoteSession>, val cursor: String?, val scope: String)

/** Keeps the last catalog per device+adapter so a tab switch repaints without a skeleton flash. */
internal class SessionCatalogCaches {
    private val entries = mutableMapOf<Pair<String, String>, SessionCatalogCache>()

    fun forgetDevice(deviceId: String) {
        entries.keys.removeAll { it.first == deviceId }
    }

    /** Null once the selected source is gone from the device or marked unavailable. */
    fun get(deviceId: String, selected: RemoteAdapter, devices: List<RemoteDevice>): SessionCatalogCache? {
        val device = devices.firstOrNull { it.id == deviceId } ?: return null
        if (device.multiAdapter &&
            (device.adapters.none { it.id == selected.id } || selected.state == "unavailable")) return null
        return entries[deviceId to selected.id]?.takeIf { it.scope == selected.nativeScopeId }
    }

    fun put(deviceId: String?, adapter: RemoteAdapter, sessions: List<RemoteSession>, cursor: String?) {
        if (deviceId == null) return
        entries[deviceId to adapter.id] = SessionCatalogCache(sessions, cursor, adapter.nativeScopeId)
    }
}

/** A successful catalog page is authoritative for membership, including native archives. */
internal fun List<RemoteSession>.replaceCatalogPage(cursor: String?, page: RemoteSessionPage): List<RemoteSession> {
    val first = indexOfFirst { it.listCursor == cursor }
    if (first < 0) return this
    val before = take(first).filter { row -> page.sessions.none { it.id == row.id } }
    val after = drop(first).filter { it.listCursor != cursor && page.sessions.none { row -> row.id == it.id } }
    return before + page.sessions + after
}

/** Refresh the already admitted catalog range without publishing a shortened first page. */
internal suspend fun FiloClient.refreshSessionCatalog(previous: List<RemoteSession>): RemoteSessionPage {
    val pageCount = previous.map { it.listCursor }.distinct().size.coerceAtLeast(1)
    val rows = mutableListOf<RemoteSession>()
    val statuses = mutableListOf<RemoteSessionStatus>()
    val visited = mutableSetOf<String?>()
    var cursor: String? = null
    repeat(pageCount) {
        check(visited.add(cursor)) { "Filo session cursor did not advance" }
        val page = sessions(cursor)
        require(page.nextCursor == null || page.nextCursor !in visited) { "Filo session cursor did not advance" }
        rows += page.sessions
        statuses += page.statuses
        cursor = page.nextCursor
        if (cursor == null) return RemoteSessionPage(rows.distinctBy { it.id }, null, statuses)
    }
    return RemoteSessionPage(rows.distinctBy { it.id }, cursor, statuses)
}

/** Empty server pages and duplicate rows carry no list anchor. Advance under one cancellable
 * read so a cycle cannot trap a screen whose previous pages were all hidden. */
internal suspend fun FiloClient.nextSessionPage(cursor: String, previous: List<RemoteSession>): RemoteSessionPage {
    val known = previous.mapTo(hashSetOf()) { it.id }
    val visited = previous.mapNotNullTo(hashSetOf()) { it.listCursor }
    var current = cursor
    while (true) {
        currentCoroutineContext().ensureActive()
        require(visited.add(current)) { "Filo session cursor did not advance" }
        val page = sessions(current)
        val next = page.nextCursor ?: return page
        require(next !in visited) { "Filo session cursor did not advance" }
        if (page.sessions.any { it.id !in known }) return page
        current = next
    }
}
