package com.newoether.agora.remote

import java.net.InetAddress
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class FiloPairingCodeTest {
    private val token = "0123456789abcdef".repeat(4)
    private val prefix = "agora-filo-v1."
    private val example = "${prefix}wKgBKg.7435.$token.V29ya3N0YXRpb24"

    @Test fun decodesDesktopWireFormatWithoutDisplayingTheCredential() {
        val draft = requireNotNull(FiloPairingCode.parse(example))
        assertEquals("Workstation", draft.name)
        assertEquals("http://192.168.1.42:7435/", draft.address)
        assertEquals(token, draft.token)
        assertFalse(draft.toString().contains(token))
        assertTrue(draft.viewedTurns.isEmpty())
    }

    private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    private fun code(ip: String, name: String = "测试机") =
        "$prefix${encode(InetAddress.getByName(ip).address)}.17435.$token.${encode(name.toByteArray())}"

    @Test fun acceptsUnicodeNamesAndUnambiguousIpv6() {
        val draft = requireNotNull(FiloPairingCode.parse(code("fd12::42")))
        assertEquals("http://[fd12::42]:17435/", draft.address)
        assertEquals("测试机", draft.name)
        assertEquals("", FiloPairingCode.parse(code("100.70.0.12", ""))?.name)
    }

    @Test fun rejectsOtherInvitationsAmbiguousEncodingsAndUnroutableAddresses() {
        listOf("0.0.0.0", "0.0.0.6", "127.0.1.1", "169.254.1.8", "224.0.0.1", "255.255.255.255",
            "::", "::1", "fe80::3", "ff02::1").forEach { assertNull(FiloPairingCode.parse(code(it))) }
        listOf("a\nb", "a\u202eb", "https://example.invalid", "a".repeat(65)).forEach {
            assertNull(FiloPairingCode.parse(code("192.168.0.1", it)))
        }
        listOf("", "0", "65536", "+42", "0034", "123:123").forEach {
            assertNull(FiloPairingCode.parse(example.replace("7435", it)))
        }
        listOf(
            "", example.replace(prefix, "agora-pair-v1."), example.replace("v1.", "v2."),
            example.replace("wKgBKg", "wKgBKh"), example.replace("wKgBKg", "abc"),
            example.replace(token, "x".repeat(64)), example.replace(token, token.drop(1)),
            "$example.extra", example + "x".repeat(513), example.substringBeforeLast('.'),
            example.substringBeforeLast('.') + ".%", example.substringBeforeLast('.') + "._w",
        ).forEach { assertNull(FiloPairingCode.parse(it)) }
    }
}
