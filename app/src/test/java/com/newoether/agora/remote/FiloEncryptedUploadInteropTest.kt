package com.newoether.agora.remote

import com.newoether.agora.model.SelectedAttachment
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class FiloEncryptedUploadInteropTest {
    @get:Rule val temporary = TemporaryFolder()
    @Test fun originalBytesReachTheSelectedGoStoreBeforeOneNativeSend() = runBlocking {
        val route = System.getenv("AGORA_TEST_FILO_FILE")?.let { java.io.File(it) }
        val url = route?.readText() ?: System.getenv("FILO_ATTACHMENT_FIXTURE_URL")
        assumeTrue("Opt-in isolated Go Filo server", !url.isNullOrBlank())
        val file = temporary.newFile("original.bin")
        file.writeBytes(ByteArray(600_003) { it.toByte() })
        val client = FiloClient(url!!, "a".repeat(64))
        assertNotNull(client.connect())
        // TestEncryptedAttachmentFixture checks the bytes received by Send, separately from Create.
        val created = client.create("Prepare for upload", UUID.randomUUID().toString(),
            settings = RemoteSettings(model = "fixture-model"))
        assertTrue(created.id.isNotBlank())
        if (route != null && url.startsWith("tc")) {
            val expiry = System.currentTimeMillis() / 1000 + 60
            val code = "agora-filo-v2.$url.${"a".repeat(64)}.$expiry."
            val draft = checkNotNull(FiloPairingCode.parse(code))
            assertTrue(draft.address == url)
            val rejected = FiloClient(draft.address, "b".repeat(64))
            assertTrue(runCatching { rejected.connect() }.isFailure)
            val reopened = FiloClient(draft.address, draft.token)
            reopened.connect()
            val message = reopened.conversation(created.id).messages.single()
            assertEquals("user", message.role)
            assertEquals("private body 0", message.text)
        }
        val uploaded = client.upload(SelectedAttachment(uri = file.toURI().toString(), type = "file",
            fileName = "original.bin", mimeType = "application/octet-stream", fileSize = file.length(), localPath = file.path))
        assertEquals(file.length(), uploaded.size)
        assertFalse(uploaded.path.isNullOrBlank())
        val clientId = UUID.randomUUID().toString()
        val receipt = client.sendReceipt(created.id, "Read the attached file", clientId, listOf(uploaded.id))
        assertEquals(clientId, receipt.clientId)
        assertTrue(receipt.turnId.isNotBlank())
        if (route != null) java.io.File(route.parentFile, "filo.path").writeText(
            com.newoether.agora.util.TailcatNative.path(url, 7435).toString()
        )
    }
}
