package com.newoether.agora.remote

/** The ledger is owned by the service's main dispatcher. A missed heartbeat cannot clear
 * a pending decision. Only a complete read, revocation or removal is authoritative. */
internal class RemoteAlertLedger(
    private val publish: (target: String, event: String, source: String, approval: Boolean) -> Boolean,
    private val cancel: (String) -> Unit,
    posted: Map<String, String> = emptyMap(),
) {
    private val sent = posted.toMutableMap()
    private val showing = posted.keys.toMutableSet()

    fun visible(target: String?) {
        if (target != null && showing.remove(target)) cancel(target)
    }

    fun retainDevices(addresses: Collection<String>) {
        val devices = addresses.map(::remoteAlertHash).toSet()
        forget { it.removePrefix(REMOTE_TARGET).substringBefore('/') !in devices }
    }

    fun apply(address: String, feed: RemoteInteractionFeed, visibleTarget: String?) {
        val prefix = REMOTE_TARGET + remoteAlertHash(address) + "/"
        val partial = mutableSetOf<String>()
        val current = mutableSetOf<String>()
        for (source in feed.sources) {
            if (RemoteSource.find(source.id) == null) continue
            if (source.partial) partial += source.id
            for (item in source.pending) {
                val target = alertTarget(address, source.id, source.nativeScopeId, item.sessionId)
                current += target
                val changed = sent[target] != item.eventId
                if (changed && showing.remove(target)) cancel(target)
                if (target == visibleTarget) {
                    visible(target)
                } else if (changed && publish(target, item.eventId, source.id, item.approval)) {
                    sent[target] = item.eventId
                    showing += target
                }
            }
        }
        forget { it.startsWith(prefix) && it.removePrefix(prefix).substringBefore('/') !in partial && it !in current }
    }

    private fun forget(matches: (String) -> Boolean) {
        for (key in sent.keys.filter(matches)) {
            sent.remove(key)
            if (showing.remove(key)) cancel(key)
        }
    }
}
