package com.newoether.agora.util

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35], application = android.app.Application::class)
class TailcatTest {
    @Test fun addressNeverEntersHttp() {
        val route = "tc" + "x".repeat(152)
        assertFalse(Tailcat.valid("$route/"))
        assertFalse(Tailcat.valid("tc"))
        assertEquals("Tailcat", Tailcat.label(route))
        assertEquals("http://127.0.0.1:14216", Tailcat.endpoint(route, 14216))
        assertEquals("https://example.org", Tailcat.endpoint("https://example.org", 14216))
    }

    @Test fun authenticatedFileRead() = runBlocking {
        val directory = System.getenv("AGORA_CONCH_LAB")
        assumeTrue(!directory.isNullOrBlank())
        val lab = File(checkNotNull(directory))
        val (route, key) = File(lab, "conch").readLines()
        val client = ShellClient(route, key)
        assertTrue(client.fetchPublicKey())
        assertFalse(client.canDelegateTransfer)
        val file = File(lab, "sample")
        assertTrue(client.fileRead(file.absolutePath).content == file.readText())
        val nonce = ShellCrypto.generateNonce()
        val response = ConchNetwork.getTextResponse(
            "http://127.0.0.1:14216/public-key?challenge=$nonce", emptyMap(), client.transport
        )
        assertFalse(ConchHandshake.decode(response.body).verify("wrong", nonce))
        File(lab, "android.path").writeText(TailcatNative.path(route, 14216).toString())
    }
}
