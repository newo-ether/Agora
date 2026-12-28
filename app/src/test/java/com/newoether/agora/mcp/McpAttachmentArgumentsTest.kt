package com.newoether.agora.mcp

import com.newoether.agora.model.RunEffectIdentity
import com.newoether.agora.tool.ToolImageStore
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.Base64
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class McpAttachmentArgumentsTest {
    private val directory = Files.createTempDirectory("mcp-attachments").toFile()
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 9)
    private val run = RunEffectIdentity("conversation", 1L, "run", 0, "effect")
    private val files = mutableMapOf<String, File>()
    private val lookups = mutableListOf<Set<String>>()
    private val lookup: McpImageAttachmentLookup = { identity, ids ->
        assertEquals(run, identity)
        lookups += ids
        files.filterKeys(ids::contains)
    }

    @After
    fun deleteFiles() {
        directory.deleteRecursively()
    }

    @Test
    fun `arguments without references pass through untouched and never resolve`() = runTest {
        val plain = parse("""{"prompt":"x","nested":{"list":[1,{"a":"b"}]},"label":"img_"}""")
        assertSame(plain, substituteMcpAttachments(plain, { fail("identity must not be read"); null }, lookup))
        assertTrue(lookups.isEmpty())
    }

    @Test
    fun `nested markers become exact stored bytes in each requested encoding`() = runTest {
        files["img_a"] = write("a.img", png)
        files["img_b"] = write("b.img", jpeg)
        val resolved = resolve(
            """{"image":${marker("img_a", "base64")},"masks":[${marker("img_b")},""" +
                """{"inner":${marker("img_a", "data_uri")}}],"keep":{"encoding":"base64"}}""",
        )
        assertEquals(base64(png), resolved["image"]!!.jsonPrimitive.content)
        val masks = resolved["masks"]!!.jsonArray
        assertEquals("data:image/jpeg;base64," + base64(jpeg), masks[0].jsonPrimitive.content)
        assertEquals(
            "data:image/png;base64," + base64(png),
            masks[1].jsonObject["inner"]!!.jsonPrimitive.content,
        )
        assertEquals(parse("""{"encoding":"base64"}"""), resolved["keep"])
        // Every candidate is resolved by one lookup of the calling Run's path.
        assertEquals(listOf(setOf("img_a", "img_b")), lookups)
    }

    @Test
    fun `bare attachment ids become data URLs and other strings stay untouched`() = runTest {
        files["img_a"] = write("a.img", png)
        val resolved = resolve(
            """{"images":["img_a","img_unknown"],"label":"img_a is mine","note":"img_","n":1}""",
        )
        val images = resolved["images"]!!.jsonArray
        assertEquals("data:image/png;base64," + base64(png), images[0].jsonPrimitive.content)
        // Not an image on this path, so it is not a reference and goes to the server as written.
        assertEquals("img_unknown", images[1].jsonPrimitive.content)
        assertEquals("img_a is mine", resolved["label"]!!.jsonPrimitive.content)
        assertEquals("img_", resolved["note"]!!.jsonPrimitive.content)
        assertEquals(listOf(setOf("img_a", "img_unknown")), lookups)

        val unresolved = parse("""{"image":"img_unknown"}""")
        assertSame(unresolved, substituteMcpAttachments(unresolved, { run }, lookup))
        // Without a tool Run a bare string cannot be a reference, so the call is not refused.
        val orphan = parse("""{"image":"img_a"}""")
        assertSame(orphan, substituteMcpAttachments(orphan, { null }, lookup))
        assertSame(orphan, substituteMcpAttachments(orphan, { run }, null))
    }

    @Test
    fun `malformed markers are rejected before any lookup`() = runTest {
        for (bad in listOf(
            """{"${MCP_ATTACHMENT_MARKER}":"img_a","path":"/data/secret"}""",
            """{"${MCP_ATTACHMENT_MARKER}":7}""",
            """{"${MCP_ATTACHMENT_MARKER}":" "}""",
            """{"${MCP_ATTACHMENT_MARKER}":"img_a","encoding":"url"}""",
            """{"${MCP_ATTACHMENT_MARKER}":"img_a","encoding":null}""",
        )) {
            rejected("""{"image":$bad}""")
        }
        assertTrue(lookups.isEmpty())
    }

    @Test
    fun `unknown ids missing runs failing lookups and non-images are rejected`() = runTest {
        rejected("""{"image":${marker("img_missing")}}""")
        files["img_a"] = write("a.img", png)
        val reference = parse("""{"image":${marker("img_a")}}""")
        assertRejected { substituteMcpAttachments(reference, { null }, lookup) }
        assertRejected { substituteMcpAttachments(reference, { run }, null) }
        assertRejected {
            substituteMcpAttachments(reference, { run }) { _, _ -> throw IllegalStateException("context changed") }
        }
        files["img_text"] = write("text.img", "not an image".toByteArray())
        rejected("""{"image":${marker("img_text")}}""")
        files["img_empty"] = write("empty.img", ByteArray(0))
        rejected("""{"image":${marker("img_empty")}}""")
        files["img_gone"] = File(directory, "gone.img")
        rejected("""{"image":${marker("img_gone")}}""")
    }

    @Test
    fun `size and count bounds hold`() = runTest {
        val large = File(directory, "large.img")
        RandomAccessFile(large, "rw").use { it.setLength(ToolImageStore.MAX_IMAGE_BYTES + 1) }
        files["img_large"] = large
        rejected("""{"image":${marker("img_large")}}""")

        val ids = (0..MAX_MCP_ATTACHMENTS_PER_CALL).map { "img_$it" }
        ids.forEach { files[it] = write("$it.img", png) }
        lookups.clear()
        rejected("""{"images":[${ids.joinToString(",") { marker(it) }}]}""")
        rejected("""{"images":[${ids.joinToString(",") { "\"$it\"" }}]}""")
        assertTrue(lookups.isEmpty())
        resolve("""{"images":[${ids.drop(1).joinToString(",") { marker(it) }}]}""")
    }

    @Test
    fun `magic bytes decide the MIME type`() {
        assertEquals("image/png", sniffImageMime(png))
        assertEquals("image/jpeg", sniffImageMime(jpeg))
        assertEquals("image/gif", sniffImageMime("GIF89a".toByteArray()))
        assertEquals("image/webp", sniffImageMime("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray()))
        assertNull(sniffImageMime("RIFF\u0000\u0000\u0000\u0000WAVE".toByteArray()))
        assertNull(sniffImageMime(byteArrayOf(0x89.toByte(), 0x50)))
    }

    private suspend fun resolve(raw: String): JsonObject = substituteMcpAttachments(parse(raw), { run }, lookup)

    private suspend fun rejected(raw: String) = assertRejected { resolve(raw) }

    private suspend fun assertRejected(block: suspend () -> Unit) {
        try {
            block()
            fail("expected an attachment rejection")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().isNotBlank())
        }
    }

    private fun marker(id: String, encoding: String? = null): String {
        val suffix = encoding?.let { ",\"encoding\":\"$it\"" }.orEmpty()
        return "{\"$MCP_ATTACHMENT_MARKER\":\"$id\"$suffix}"
    }

    private fun write(name: String, bytes: ByteArray) = File(directory, name).apply { writeBytes(bytes) }

    private fun base64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

    private fun parse(raw: String) = Json.parseToJsonElement(raw).jsonObject
}
