package com.newoether.agora.remote

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * The last history catalog one device+adapter pair served; returning to a tab repaints from it and a
 * background refresh replaces it silently.
 */
internal data class SessionCatalogCache(val sessions: List<RemoteSession>, val cursor: String?, val scope: String)

/** History can repaint immediately. Only the next live catalog can confirm a terminal still exists. */
internal class SessionCatalogCaches {
    private val entries = mutableMapOf<Pair<String, String>, SessionCatalogCache>()

    fun forgetDevice(deviceId: String) {
        entries.keys.removeAll { it.first == deviceId }
    }

    /** Null once the selected source is gone from the device or marked unavailable. */
    fun get(deviceId: String, selected: RemoteAdapter, devices: List<RemoteDevice>): SessionCatalogCache? {
        if (selected.isCliCatalog) return null
        val device = devices.firstOrNull { it.id == deviceId } ?: return null
        if (device.multiAdapter &&
            (device.adapters.none { it.id == selected.id } || selected.state == "unavailable")) return null
        return entries[deviceId to selected.id]?.takeIf { it.scope == selected.nativeScopeId }
    }

    fun put(deviceId: String?, adapter: RemoteAdapter, sessions: List<RemoteSession>, cursor: String?) {
        if (deviceId == null || adapter.isCliCatalog) return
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

/** Empty and duplicate-only pages have no row carrying their cursor. Count the same
 * admitted pages on refresh as on the initial scroll, then publish the range once. */
internal suspend fun FiloClient.refreshSessionCatalog(previous: List<RemoteSession>): RemoteSessionPage =
    readSessionPages(null, emptyList(), previous.map { it.listCursor }.distinct().size.coerceAtLeast(1))

internal suspend fun FiloClient.nextSessionPage(cursor: String, previous: List<RemoteSession>): RemoteSessionPage =
    readSessionPages(cursor, previous, 1)

private suspend fun FiloClient.readSessionPages(
    start: String?, previous: List<RemoteSession>, pageCount: Int,
): RemoteSessionPage {
    val known = previous.mapTo(hashSetOf()) { it.id }
    val visited = previous.mapTo(hashSetOf()) { it.listCursor }
    val rows = mutableListOf<RemoteSession>()
    val statuses = mutableListOf<RemoteSessionStatus>()
    var cursor = start
    var admitted = 0
    do {
        currentCoroutineContext().ensureActive()
        require(visited.add(cursor)) { "Filo session cursor did not advance" }
        val page = sessions(cursor)
        cursor = page.nextCursor
        require(cursor == null || cursor !in visited) { "Filo session cursor did not advance" }
        val before = rows.size
        page.sessions.filterTo(rows) { known.add(it.id) }
        if (rows.size > before) {
            admitted++
            statuses += page.statuses
        }
    } while (cursor != null && admitted < pageCount)
    return RemoteSessionPage(rows, cursor, statuses)
}
