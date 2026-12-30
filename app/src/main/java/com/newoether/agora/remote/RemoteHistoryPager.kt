package com.newoether.agora.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One paging job for the active catalog or conversation. Head and older pages share a publication lock. */
internal class RemoteHistoryPager(
    private val viewModelScope: CoroutineScope,
    private val mutableState: MutableStateFlow<RemoteState>,
    private val clientFor: (RemoteState) -> FiloClient?,
    private val generation: () -> Long,
    private val historyMutation: Mutex,
    private val hydration: RemoteMessageHydration,
    private val submission: RemoteSubmission,
    private val sessionCaches: SessionCatalogCaches,
    private val report: (Exception) -> RemoteFailure?,
) {
    private val epoch get() = generation()
    private var paging: Job? = null

    fun cancel() { paging?.cancel() }

    suspend fun fillOpeningHistory(owner: String) {
        if (mutableState.value.owner != owner || mutableState.value.historyCursor == null || mutableState.value.error) return
        loadMore()
        paging?.join()
    }
    fun loadMore() {
        if (paging?.isActive == true || mutableState.value.loading) return
        val snapshot = mutableState.value
        if (!snapshot.selectedAdapter.legacy && snapshot.session != null && !snapshot.verifiedSessionAccess) return
        val client = clientFor(snapshot) ?: return
        val cursor = (if (snapshot.session != null) snapshot.historyCursor else snapshot.sessionCursor) ?: return
        val generation = epoch
        mutableState.value = mutableState.value.copy(loadingMore = true)
        paging = viewModelScope.launch {
            try {
                if (snapshot.session != null) {
                    prependPage(client, snapshot.session.id, generation, cursor)
                } else {
                    val page = client.nextSessionPage(cursor, snapshot.sessions)
                    if (generation == epoch) {
                        val sessions = (mutableState.value.sessions + page.sessions).distinctBy { it.id }
                        mutableState.value = mutableState.value.copy(
                            sessions = sessions,
                            sessionStatuses = mutableState.value.mergeListedSessionStatuses(page),
                            sessionCursor = page.nextCursor, failure = null,
                        )
                        sessionCaches.put(snapshot.deviceId, snapshot.selectedAdapter, sessions, page.nextCursor)
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (generation == epoch) mutableState.value = mutableState.value.copy(failure = report(error))
            } finally {
                if (generation == epoch) mutableState.value = mutableState.value.copy(loadingMore = false)
            }
        }
    }
    suspend fun cachePage(owner: String, page: RemoteConversationPage, live: Boolean): RemoteConversationPage {
        require(page.nodes.map { it.id } == page.messages.map { it.id }) { "Filo page metadata is missing" }
        hydration.accept(owner, page, emptyList(), live)
        return page.topologyOnly(codex = mutableState.value.selectedAdapter.family == "codex")
    }
    private suspend fun prependPage(client: FiloClient, session: String, generation: Long, cursor: String) {
        val owner = mutableState.value.owner ?: return
        val payload = mutableState.value.takeIf { it.owner == owner }?.payloadOwner ?: throw CancellationException()
        val page = loadHistoryBatch(cursor, batch = !mutableState.value.selectedAdapter.legacy) { key ->
            val raw = client.conversation(session, key)
            if (generation != epoch) throw CancellationException()
            cachePage(payload, raw, live = false)
        }
        historyMutation.withLock {
            if (generation != epoch || mutableState.value.historyCursor != cursor) return
            val nodes = admitRemoteNodes(mutableState.value.nodes, page.nodes, older = true)
            val groups = mutableState.value.projectRemoteSnapshot(nodes, mutableState.value.runtime)
            hydration.accept(payload, page, groups, live = false)
            if (generation != epoch) return
            submission.publishPage(mutableState.value.copy(nodes = nodes, messageGroups = groups,
                historyCursor = page.nextCursor, failure = null), page.inputReceipts)
        }
    }
    fun searchHistory(query: String): kotlinx.coroutines.flow.Flow<List<com.newoether.agora.ui.chat.ConversationSearchMatch>> {
        val snapshot = mutableState.value
        val owner = snapshot.owner ?: return kotlinx.coroutines.flow.flowOf(emptyList())
        val client = clientFor(snapshot) ?: return kotlinx.coroutines.flow.flowOf(emptyList())
        val session = snapshot.session ?: return kotlinx.coroutines.flow.flowOf(emptyList())
        val generation = epoch
        val payload = snapshot.payloadOwner ?: return kotlinx.coroutines.flow.flowOf(emptyList())
        return remoteHistorySearch(mutableState, owner, query,
            loadMessages = { ids -> hydration.loadMessages(payload, ids) },
            loadEarlier = { cursor ->
                if (generation != epoch) throw CancellationException()
                prependPage(client, session.id, generation, cursor)
            },
            failed = { report(it) },
            isCurrent = { generation == epoch },
            isCached = { group -> hydration.cachedMessage(payload, group) != null },
        )
    }
}
