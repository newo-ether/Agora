package com.newoether.agora.ui.settings

import com.newoether.agora.data.embeddingInput
import com.newoether.agora.data.recommendedGgufs
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GgufDownloadTest {
    @Test fun chatCatalogPinsDistinctTextModelsAcrossSizes() {
        val chat = recommendedGgufs.filterNot { it.embedding }
        val ids = chat.map { it.modelId }
        assertTrue(ids.containsAll(listOf(
            "qwen3.5-0.8b", "qwen3.5-2b", "qwen3.5-4b", "gemma-4-e2b-it", "gemma-4-e4b-it",
            "minicpm5-1b", "minicpm5-2b",
        )))
        assertEquals(ids.size, ids.distinct().size)
        assertEquals(recommendedGgufs.size, recommendedGgufs.distinctBy { it.prefix }.size)
        for (item in chat) {
            assertTrue(item.size > 0L)
            assertTrue(item.file.endsWith(".gguf") && !item.file.contains("mmproj"))
            assertTrue(item.url.contains("/resolve/${item.revision}/"))
        }
    }

    @Test fun onlyTheLastVerifierCanClaimASharedDownload() = runBlocking {
        val dir = temp.newFolder()
        File(dir, model.sha256 + ".part").writeBytes(bytes)
        val first = GgufDownload(dir, model)
        val second = GgufDownload(dir, model)
        first.fetch { }
        second.fetch { }
        val imports = LocalChatModelImports()
        assertNull(first.claim(dir, imports))
        assertNotNull(second.claim(dir, imports))
        imports.close()
    }

    @get:Rule val temp = TemporaryFolder()
    private val bytes = "GGUF-example".toByteArray()
    private val model = recommendedGgufs.first().copy(
        size = bytes.size.toLong(),
        sha256 = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) },
    )

    @Test fun resumeOrRestartThenTransferOnlyVerifiedFiles() = runBlocking {
        for (range in listOf(true, false)) {
            val dir = temp.newFolder()
            val part = File(dir, model.sha256 + ".part")
            part.writeBytes(bytes.take(4).toByteArray())
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                assertEquals("bytes=4-", chain.request().header("Range"))
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(if (range) 206 else 200).message("OK")
                    .header("Content-Range", "bytes 4-11/12")
                    .body((if (range) bytes.drop(4).toByteArray() else bytes).toResponseBody()).build()
            }.build()
            val download = GgufDownload(dir, model, client)
            val imports = LocalChatModelImports()
            assertNull(download.claim(dir, imports))
            download.fetch { }
            val file = requireNotNull(download.claim(dir, imports))
            assertArrayEquals(bytes, file.readBytes())
            assertFalse(part.exists())
            imports.close()
            assertFalse(file.exists())
        }
    }

    @Test fun corruptPartNeverBecomesAModel() = runBlocking {
        val dir = temp.newFolder()
        val file = File(dir, model.sha256 + ".part")
        file.writeText("GGUF-damaged")
        val download = GgufDownload(dir, model)
        assertTrue(runCatching { download.fetch { } }.exceptionOrNull() is GgufIntegrityException)
        assertFalse(file.exists())
        assertNull(download.claim(dir, LocalChatModelImports()))
    }

    @Test fun recipesDoNotReinterpretManualImports() {
        val catalog = recommendedGgufs.filter { it.embedding }.associateBy { it.modelId }
        for (id in listOf("embeddinggemma-300m", "embeddinggemma-2")) {
            val gemma = catalog.getValue(id)
            assertEquals("task: search result | query: hi", embeddingInput(gemma.prefix, "hi", true))
            assertEquals("title: none | text: hi", embeddingInput(gemma.prefix, "hi", false))
        }
        assertEquals("embeddinggemma-2-Q8_0.gguf", catalog.getValue("embeddinggemma-2").file)
        val qwen = catalog.getValue("qwen3-embedding-0.6b")
        assertTrue(embeddingInput(qwen.prefix, "hi", true).endsWith("Query:hi"))
        assertEquals("hi", embeddingInput(qwen.prefix, "hi", false))
        assertEquals("hi", embeddingInput("manual.gguf", "hi", true))
        for (item in recommendedGgufs) {
            assertTrue(item.sha256.matches(Regex("[a-f0-9]{64}")))
            assertTrue(item.revision.matches(Regex("[a-f0-9]{40}")))
        }
    }
}
