package com.newoether.agora.api

/** A single admitted HTTPS host. Recheck consent before opening later passes or retrying. */
class ProviderUserCa(val host: String, private val isCurrent: () -> Boolean) {
    fun permits(https: Boolean, targetHost: String): Boolean =
        https && host == targetHost && isCurrent()
}
