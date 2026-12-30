package com.newoether.agora.remote

import com.newoether.agora.diagnostics.DeveloperDiagnostics
import com.newoether.agora.diagnostics.DiagnosticRequestContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import java.util.UUID

/** One timeline and one buffered notice stream for the lifetime of the Remote screen. */
internal class RemoteNoticeSink(
    private val selection: () -> Long,
    private val deviceCount: () -> Int,
) {
    private val channel = Channel<RemoteNotice>(Channel.BUFFERED)
    val notices = channel.receiveAsFlow()
    private val createdAt = System.nanoTime()
    private val diagnosticContext = DiagnosticRequestContext(
        requestId = UUID.randomUUID().toString(), provider = "Filo", model = "Codex", requestKind = "remote",
    )

    fun send(notice: RemoteNotice) {
        channel.trySend(notice)
    }

    fun close() {
        channel.close()
    }

    fun trace(stage: String, error: Exception? = null, notify: Boolean = true): RemoteFailure? {
        val failure = error?.let(::classifyRemoteFailure)
        if (failure != null && notify) {
            send(RemoteNotice(stage, failure, selection(), remoteErrorDetail(error), remoteErrorCode(error)))
        }
        val suffix = if (failure == null) "" else ".${failure.name}.${error.javaClass.simpleName}"
        // Preserve the existing privacy wrapper and diagnostic logging preferences.
        if (failure != null) runCatching {
            com.newoether.agora.util.DebugLog.w("AgoraRemote", "remote.$stage$suffix" +
                (if (error is FiloHttpException) " code=${error.status}" else "") +
                " cause=${error.cause?.javaClass?.simpleName.orEmpty()}")
        }
        DeveloperDiagnostics.recordHttpStage(diagnosticContext, "remote.$stage$suffix",
            (System.nanoTime() - createdAt) / 1_000_000,
            "addresses=${deviceCount()}" + if (error is FiloHttpException) " code=${error.status}" else "")
        return failure
    }
}
