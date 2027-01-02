package com.newoether.agora.remote

import java.net.InetAddress
import java.util.Base64
import okhttp3.HttpUrl

/** The scanner only fills an unsaved draft. An address is binary, never a link or a DNS query. */
internal object FiloPairingCode {
    private const val PREFIX = "agora-filo-v1."
    private val token = Regex("[a-fA-F0-9]{64}")
    private val decoder = Base64.getUrlDecoder()
    private val encoder = Base64.getUrlEncoder().withoutPadding()

    fun parse(text: String): RemoteConnection? {
        if (text.startsWith("agora-filo-v2.") && text.length <= 512) {
            val parts = text.removePrefix("agora-filo-v2.").split('.', limit = 5)
            if (parts.size != 4 || !com.newoether.agora.util.Tailcat.valid(parts[0]) ||
                !token.matches(parts[1]) || (parts[2].toLongOrNull() ?: return null) -
                    System.currentTimeMillis() / 1000 !in 1L..90L) return null
            val name = (decode(parts[3]) ?: return null).toString(Charsets.UTF_8)
            if (name.length > 64 || name.any { !it.isLetterOrDigit() && it !in "-_." }) return null
            return RemoteConnection(name, parts[0], parts[1])
        }
        if (text.length > 512 || !text.startsWith(PREFIX)) return null
        val parts = text.removePrefix(PREFIX).split('.', limit = 5)
        if (parts.size != 4 || !token.matches(parts[2])) return null
        val port = parts[1].toIntOrNull() ?: return null
        if (port !in 1..65535 || port.toString() != parts[1]) return null
        val bytes = decode(parts[0]) ?: return null
        if (bytes.size != 4 && bytes.size != 16) return null
        val ip = InetAddress.getByAddress(bytes)
        if (ip.address.size != bytes.size || ip.isAnyLocalAddress || ip.isLoopbackAddress ||
            ip.isMulticastAddress || ip.isLinkLocalAddress) return null
        if (bytes.size == 4 && (bytes.first().toInt() and 255) !in 1..223) return null
        val name = (decode(parts[3]) ?: return null).toString(Charsets.UTF_8)
        if (name.length > 64 || name.any { !it.isLetterOrDigit() && it !in "-_." }) return null
        val address = HttpUrl.Builder().scheme("http").host(ip.hostAddress ?: return null).port(port).build()
        return RemoteConnection(name, address.toString(), parts[2])
    }

    private fun decode(part: String) = try {
        decoder.decode(part).takeIf { encoder.encodeToString(it) == part }
    } catch (_: IllegalArgumentException) {
        null
    }
}
