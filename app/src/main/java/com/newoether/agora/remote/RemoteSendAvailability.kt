package com.newoether.agora.remote

internal data class RemoteSendAvailability(
    val submitting: Boolean, val showStop: Boolean, val actionable: Boolean, val voiceCanSend: Boolean,
)

internal fun RemoteState.sendAvailability(
    active: Boolean, attempt: RemoteAttempt?, shownBusyAttempt: String?, hasDraft: Boolean,
): RemoteSendAvailability {
    // A direct receipt may beat the first busy frame. A queued receipt always releases immediately.
    val submitting = when (attempt?.delivery) {
        RemoteDelivery.SUBMITTING, RemoteDelivery.ACCEPTED -> true
        RemoteDelivery.DELIVERED -> shownBusyAttempt != attempt.clientId
        else -> false
    }
    val running = runtime?.isRunning == true || runningTurn != null
    val showStop = (running || queued.isNotEmpty()) && !isStopping && !hasDraft
    val available = active && !isStopping && !controlling && !controlPending && !submitting
    val send = available && (!settingsPending || canQueueBehindSettings) && canSubmit
    val actionable = if (showStop) available && running && canStop else send && hasDraft
    return RemoteSendAvailability(submitting, showStop, actionable, send)
}
