package com.newoether.agora.viewmodel

/** Capture at the original tap. A later receipt must never target the then-current editor. */
internal class SendEditBinding {
    private class Registration(val owner: String, val capture: () -> (() -> Unit)?)
    private var active: Registration? = null

    fun bind(owner: String, capture: () -> (() -> Unit)?): () -> Unit {
        val registration = Registration(owner, capture)
        active = registration
        return { if (active === registration) active = null }
    }

    fun capture(owner: String): (() -> Unit)? {
        val current = active?.takeIf { it.owner == owner } ?: return null
        val cancel = current.capture() ?: return null
        return { if (active === current) cancel() }
    }
}
