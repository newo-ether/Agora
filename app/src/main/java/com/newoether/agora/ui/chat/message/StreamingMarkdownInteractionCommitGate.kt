package com.newoether.agora.ui.chat.message

/**
 * Latest-value commit gate used while an embedded code block owns a horizontal gesture.
 *
 * Parsing continues and conflates normally, but Compose keeps the currently measured tree until
 * every active interaction ends. The newest completed snapshot is then committed exactly once.
 */
internal class StreamingInteractionCommitGate<T : Any> {
    private val activeOwners = mutableSetOf<Any>()
    private var pending: T? = null

    fun offer(value: T): T? {
        if (activeOwners.isNotEmpty()) {
            pending = value
            return null
        }
        return value
    }

    fun setActive(owner: Any, active: Boolean): T? {
        if (active) {
            activeOwners += owner
            return null
        }
        activeOwners -= owner
        if (activeOwners.isNotEmpty()) return null
        return pending.also { pending = null }
    }
}

internal data class PreparedMarkdownResult(
    val revision: Long,
    val snapshot: StreamingMarkdownSnapshot,
    val preparedSource: String,
)

/** Main-thread owner. Background parsing may finish after another offer or while scrolling. */
internal class StreamingMarkdownPublication {
    private val gate = StreamingInteractionCommitGate<PreparedMarkdownResult>()
    private var revision = 0L

    fun begin(): Long = ++revision

    fun isCurrent(result: PreparedMarkdownResult): Boolean = revision == result.revision

    fun offer(result: PreparedMarkdownResult): PreparedMarkdownResult? =
        if (isCurrent(result)) gate.offer(result) else null

    fun setActive(owner: Any, active: Boolean): PreparedMarkdownResult? =
        gate.setActive(owner, active)?.takeIf(::isCurrent)
}
