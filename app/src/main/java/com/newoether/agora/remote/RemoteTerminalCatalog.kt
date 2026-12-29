package com.newoether.agora.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

// The tab is shared. Everything below the list still belongs to a single authenticated source.
internal val RemoteAdapter.isOpenCodeTerminal: Boolean
    get() = source == RemoteSource.OPENCODE || source == RemoteSource.OPENCODE_ADMIN

internal data class TerminalRoute(val device: String, val source: String, val scope: String)

internal data class TerminalSection(val route: TerminalRoute, val sessions: List<RemoteSession>)

private fun RemoteAdapter.route(device: String) = TerminalRoute(device, id, nativeScopeId)

internal val RemoteState.terminalSources: List<RemoteAdapter>
    get() = if (!selectedAdapter.isOpenCodeTerminal) emptyList()
    else devices.firstOrNull { it.id == deviceId && it.multiAdapter }?.adapters.orEmpty()
        .filter { it.isOpenCodeTerminal }

private fun RemoteState.presentSection(): TerminalSection? = otherTerminals?.takeIf { section ->
    section.route.device == deviceId && section.route.source != selectedAdapter.id &&
        terminalSources.any { it.route(section.route.device) == section.route && it.status == RemoteDeviceStatus.CONNECTED }
}

private const val NATIVE_NEW_CHAT = "New Chat"
private val titleSpaces = Regex("[\\s\\p{Z}]+")

/**
 * The shared browsing boundary for all sources, including cached pages and both terminal
 * routes. A native draft can have an ID for a title, or an explicit placeholder even when
 * the server has no draft flag. Keep the original rows for receipts, agents and direct links.
 */
internal fun RemoteState.catalogSessions(localizedNewChat: Set<String> = emptySet()): List<RemoteSession> {
    val labels = localizedNewChat.mapTo(hashSetOf()) { it.catalogTitle().lowercase() }
    return routedSessions().filter { session ->
        if (!session.parentId.isNullOrBlank()) return@filter false
        val title = session.title.catalogTitle()
        title.isNotEmpty() && title != session.id.catalogTitle() &&
            !title.equals(NATIVE_NEW_CHAT, ignoreCase = true) && title.lowercase() !in labels
    }
}

private fun String.catalogTitle(): String =
    titleSpaces.replace(filterNot { it.category == CharCategory.FORMAT }.trim(), " ")

private fun RemoteState.routedSessions(): List<RemoteSession> {
    val device = deviceId ?: return sessions
    if (!selectedAdapter.isOpenCodeTerminal) return sessions
    val source = selectedAdapter.route(device)
    val own = sessions.map { it.copy(terminalRoute = source) }
    val second = presentSection() ?: return own
    return (own + second.sessions.map { it.copy(terminalRoute = second.route) })
        .sortedWith(compareByDescending<RemoteSession> { it.updatedAt }.thenBy { it.terminalRoute?.source }.thenBy { it.id })
}

/** Project one row onto its genuine owning adapter before reading status or dispatching any action. */
internal fun RemoteState.forCatalogRow(row: RemoteSession): RemoteState? {
    val route = row.terminalRoute ?: return this
    if (deviceId != route.device || !selectedAdapter.isOpenCodeTerminal) return null
    val target = terminalSources.firstOrNull { it.route(route.device) == route } ?: return null
    if (row.access != null && row.access.nativeScopeId != route.scope) return null
    val projected = if (target.id == selectedAdapter.id) this else {
        val section = presentSection()?.takeIf { it.route == route } ?: return null
        copy(adapterSelections = adapterSelections + (route.device to target.id),
            sessions = section.sessions, sessionCursor = null, models = emptyList(), modelsLoading = false,
            cachedModelsOnly = false, otherTerminals = TerminalSection(selectedAdapter.route(route.device), sessions))
    }
    return projected.takeIf {
        projected.sessions.any { it.id == row.id && it.access?.binding == row.access?.binding &&
            it.access?.nativeScopeId == row.access?.nativeScopeId }
    }
}

private data class TerminalRead(val source: RemoteAdapter, val page: RemoteSessionPage?, val error: Exception?)

/** CLI catalogs contain only live terminals. A disconnected peer must not blank its sibling. */
internal suspend fun RemoteState.readTerminalSections(
    base: FiloClient, latest: () -> RemoteState,
): RemoteState? = coroutineScope {
    val device = deviceId ?: return@coroutineScope null
    val results = terminalSources.map { source ->
        async {
            if (source.status != RemoteDeviceStatus.CONNECTED || !source.capabilities.history ||
                source.nativeScopeId.isBlank()) return@async TerminalRead(source, RemoteSessionPage(emptyList(), null), null)
            try {
                val scoped = base.scoped(RemoteAccessPath(source.id, nativeScopeId = source.nativeScopeId))
                TerminalRead(source, scoped.liveTerminalPages(), null)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { TerminalRead(source, null, error) }
        }
    }.awaitAll()
    var next = latest()
    if (next.session != null || next.deviceId != device || next.selectedAdapter.id != selectedAdapter.id ||
        next.terminalSources != terminalSources) return@coroutineScope null
    val failure = results.firstOrNull { it.error != null }?.error
    if (failure != null && results.none { it.page != null && it.source.status == RemoteDeviceStatus.CONNECTED }) throw failure
    for ((source, page) in results) {
        if (page == null) continue
        val route = source.route(device)
        val projected = next.copy(adapterSelections = next.adapterSelections + (device to source.id))
        next = next.copy(sessionStatuses = projected.mergeListedSessionStatuses(page))
        next = if (selectedAdapter.id == source.id) next.copy(sessions = page.sessions, sessionCursor = null)
        else next.copy(otherTerminals = TerminalSection(route, page.sessions))
    }
    next.copy(loading = false, failure = null)
}

private suspend fun FiloClient.liveTerminalPages(): RemoteSessionPage {
    val visited = mutableSetOf<String?>()
    val rows = mutableListOf<RemoteSession>()
    val statuses = mutableListOf<RemoteSessionStatus>()
    var cursor: String? = null
    do {
        check(visited.size < 32 && visited.add(cursor)) { "Invalid live terminal cursor" }
        val page = sessions(cursor)
        rows += page.sessions
        statuses += page.statuses
        cursor = page.nextCursor
    } while (cursor != null)
    return RemoteSessionPage(rows.distinctBy { it.id }, null, statuses)
}

internal suspend fun watchTerminalSections(
    base: FiloClient, state: kotlinx.coroutines.flow.MutableStateFlow<RemoteState>,
    active: () -> Boolean, failure: (Exception) -> RemoteFailure?,
) {
    while (active()) {
        try {
            val next = state.value.readTerminalSections(base) { state.value }
            if (next != null && active()) state.value = next
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            if (active()) state.value = state.value.copy(loading = false, failure = failure(error))
        }
        kotlinx.coroutines.delay(3000)
    }
}
