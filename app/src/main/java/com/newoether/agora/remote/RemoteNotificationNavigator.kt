package com.newoether.agora.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** A notification is a hint. Recheck the paired device, native account and session at tap time.
 * No address or native session identifier from an external Activity intent is used for I/O. */
internal class RemoteNotificationNavigator(
    private val state: StateFlow<RemoteState>,
    private val clientFor: (String) -> FiloClient?,
    private val selection: () -> Long,
    private val admit: (String, FiloClient, RemoteDeviceStatus) -> Unit,
    private val selectDevice: (String) -> Unit,
    private val selectAdapter: (String) -> Unit,
    private val selectSession: (RemoteSession) -> Unit,
) {
    suspend fun open(target: String): Boolean {
        if (target == MONITOR_TARGET) return true
        if (!target.startsWith(REMOTE_TARGET)) return false
        return try {
            withTimeoutOrNull(30_000L) {
                val snapshot = state.first { !it.restoring }
                val epoch = selection()
                val route = target.removePrefix(REMOTE_TARGET).split('/')
                if (route.size != 4 || RemoteSource.find(route[1]) == null) {
                    // A pre-upgrade notification may only select an already listed session.
                    val old = snapshot.sessions.firstOrNull { REMOTE_TARGET + snapshot.sessionKey(it.id) == target }
                        ?: return@withTimeoutOrNull false
                    selectSession(old)
                    return@withTimeoutOrNull true
                }
                val (device, source, scope, session) = route
                val id = snapshot.devices.singleOrNull { remoteAlertHash(it.id) == device }?.id
                    ?: return@withTimeoutOrNull false
                val base = clientFor(id) ?: return@withTimeoutOrNull false
                val desktop = base.connect()
                val adapter = base.adapters.orEmpty().firstOrNull {
                    it.id == source && it.capabilities.history && it.nativeScopeId.isNotBlank() &&
                        remoteAlertHash(it.nativeScopeId) == scope
                } ?: return@withTimeoutOrNull false
                val row = resolve(base, adapter, session) ?: return@withTimeoutOrNull false
                if (epoch != selection() || clientFor(id) !== base) return@withTimeoutOrNull true
                admit(id, base, desktop)
                if (state.value.deviceId != id || state.value.addingDevice) selectDevice(id)
                if (state.value.selectedAdapter.id != source) selectAdapter(source)
                if (state.value.notificationTarget(row.id) != target) return@withTimeoutOrNull false
                if (state.value.session?.id != row.id) selectSession(row)
                true
            } ?: false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun resolve(base: FiloClient, source: RemoteAdapter, session: String): RemoteSession? {
        val client = base.scoped(RemoteAccessPath(source.id, nativeScopeId = source.nativeScopeId))
        val cursors = mutableSetOf<String?>()
        var cursor: String? = null
        while (cursors.add(cursor)) {
            val page = client.sessions(cursor)
            page.sessions.firstOrNull { remoteAlertHash(it.id) == session }?.let { row ->
                if (row.access?.nativeScopeId?.let { it != source.nativeScopeId } == true) return null
                return row
            }
            if (cursor == null) {
                // A live child can be absent from the top-level catalog. Use only an exact
                // fresh feed match. The normal first page still has to grant all control rights.
                val feed = try { base.interactions() } catch (_: FiloHttpException) { null }
                val pending = feed?.sources?.singleOrNull {
                    it.id == source.id && it.nativeScopeId == source.nativeScopeId
                }?.pending?.singleOrNull { remoteAlertHash(it.sessionId) == session }
                if (pending != null) return RemoteSession(pending.sessionId, "", "", 0)
            }
            cursor = page.nextCursor ?: break
        }
        return null
    }
}
