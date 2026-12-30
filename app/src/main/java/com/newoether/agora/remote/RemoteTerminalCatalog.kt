package com.newoether.agora.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

// The tab is shared. Everything below the list still belongs to a single authenticated source.
internal val RemoteAdapter.isOpenCodeTerminal: Boolean
    get() = source == RemoteSource.OPENCODE || source == RemoteSource.OPENCODE_ADMIN

// Discovery authenticates the full tuple. Family and display tab alone are ambiguous:
// deepseek-desktop and deepseek-service are history catalogs, even when grouped with the CLI.
internal val RemoteAdapter.isCliCatalog: Boolean
    get() = verifiedSource?.origin == "cli"

// Early providers for these two IDs listed the entire library, also with origin=cli and live=true.
// Only the authenticated source descriptor can attest to server-side owner filtering.
internal val RemoteAdapter.isTerminalRoster: Boolean
    get() = when (verifiedSource) {
        RemoteSource.DEEPSEEK, RemoteSource.OPENCODE -> capabilities.liveTerminalCatalog
        else -> isCliCatalog
    }

internal val RemoteAdapter.canListTerminals: Boolean
    get() = isCliCatalog && status == RemoteDeviceStatus.CONNECTED && capabilities.history

/** Do not reinterpret an old history page as a live roster after discovery, even in the same scope. */
internal fun RemoteAdapter.sameTerminalCatalog(previous: RemoteAdapter?): Boolean =
    previous != null && previous.id == id && previous.nativeScopeId == nativeScopeId &&
        previous.canListTerminals == canListTerminals && previous.isTerminalRoster == isTerminalRoster

internal data class TerminalRoute(val device: String, val source: String, val scope: String)

internal data class TerminalSection(val route: TerminalRoute, val sessions: List<RemoteSession>)

private fun RemoteAdapter.route(device: String) = TerminalRoute(device, id, nativeScopeId)

internal val RemoteState.terminalSources: List<RemoteAdapter>
    get() = if (!selectedAdapter.isOpenCodeTerminal) emptyList()
    else devices.firstOrNull { it.id == deviceId && it.multiAdapter }?.adapters.orEmpty()
        .filter { it.isOpenCodeTerminal }

private fun RemoteState.presentSection(): TerminalSection? = otherTerminals?.takeIf { section ->
    section.route.device == deviceId && section.route.source != selectedAdapter.id &&
        terminalSources.any { it.route(section.route.device) == section.route && it.canListTerminals }
}

private const val NATIVE_NEW_CHAT = "New Chat"
private val titleSpaces = Regex("[\\s\\p{Z}]+")

private fun RemoteSession.hasCatalogTitle(labels: Set<String>): Boolean {
    val candidate = title.catalogTitle()
    return candidate.isNotEmpty() && candidate != id.catalogTitle() &&
        !candidate.equals(NATIVE_NEW_CHAT, ignoreCase = true) && candidate.lowercase() !in labels
}

private fun Set<String>.normalizedLabels() = mapTo(hashSetOf()) { it.catalogTitle().lowercase() }

/** Only presentation receives the localized fallback. Keep the server title for rename and identity. */
internal fun RemoteSession.catalogDisplayTitle(untitled: String, localizedNewChat: Set<String>): String =
    if (hasCatalogTitle(localizedNewChat.normalizedLabels())) title else untitled

/** CLI membership comes from the native owner roster, including idle terminals with no messages.
 * Child agents stay under their parent. History catalogs retain their existing title filter. */
internal fun RemoteState.catalogSessions(localizedNewChat: Set<String> = emptySet()): List<RemoteSession> {
    val labels = localizedNewChat.normalizedLabels()
    val selected = selectedAdapter
    val routes = terminalSources.associateBy { it.route(deviceId.orEmpty()) }
    return routedSessions().filter { row ->
        if (!row.parentId.isNullOrBlank()) return@filter false
        val source = if (row.terminalRoute == null) selected else routes[row.terminalRoute] ?: return@filter false
        if (source.isCliCatalog && (!source.canListTerminals ||
            row.access != null && !row.access.matchesScope(source.nativeScopeId))) return@filter false
        source.isTerminalRoster || row.hasCatalogTitle(labels)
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
    if (!target.canListTerminals || row.access != null && !row.access.matchesScope(route.scope)) return null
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
            if (!source.canListTerminals || source.nativeScopeId.isBlank())
                return@async TerminalRead(source, RemoteSessionPage(emptyList(), null), null)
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
