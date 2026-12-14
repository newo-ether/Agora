package com.newoether.agora.tool

import com.newoether.agora.util.ShellClient
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class DirectFileTransferTest {
    @Test fun usesPullAfterVerifiedProbe() = checkRoute(true)
    @Test fun unavailableProbeRelaysBeforeBegin() = checkRoute(false)
    @Test fun lostPullNeverReplaysAsRelay() = checkRoute(true, failPull = true)

    private fun checkRoute(available: Boolean, failPull: Boolean = false) = runBlocking {
        val calls = mutableListOf<String>()
        val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        fun endpoint(name: String): FileTransferEndpoint {
            val client = mockk<ShellClient>()
            every { client.canDelegateTransfer } returns true
            every { client.sealTransferRead(any(), any()) } returns buildJsonObject { put("body", "sealed") }
            coEvery { client.encryptedPost(any(), any(), any()) } coAnswers {
                val action = firstArg<String>().substringAfterLast('/')
                calls += action
                val args = Json.parseToJsonElement(secondArg<String>()).jsonObject
                buildJsonObject {
                    put("ok", true)
                    when (action) {
                        "capabilities" -> {
                            put("direct", true)
                            put("chunk_bytes", TRANSFER_CHUNK_BYTES)
                            put("max_bytes", TRANSFER_MAX_BYTES)
                        }
                        "probe" -> if (available) put("direct", true) else error("unreachable")
                        "info", "commit" -> {
                            put("path", "/payload")
                            put("size", 3)
                            put("sha256", hash)
                            put("id", args["id"] ?: JsonNull)
                            put("state", "committed")
                        }
                        "read" -> {
                            put("data", "YWJj")
                            put("offset", 0)
                            put("size", 3)
                        }
                        "begin", "status" -> {
                            put("id", args.getValue("id"))
                            put("state", "writing")
                            put("offset", 0)
                        }
                        "pull" -> {
                            assertTrue("peer" in args && "data" !in args)
                            if (failPull) error("lost connection")
                            put("offset", 3)
                        }
                        "chunk" -> put("offset", 3)
                        "abort" -> Unit
                        else -> error(action)
                    }
                }.toString()
            }
            return FileTransferEndpoint(name, client = client)
        }
        val progress = mutableListOf<Float>()
        try {
            transferShellFile(endpoint("a"), "/payload", endpoint("b"), "/target", false) { progress += it }
            assertFalse(failPull)
            assertEquals(1f, progress.last())
        } catch (e: IllegalStateException) {
            if (!failPull) throw e
        }
        val expected = when {
            failPull -> listOf("begin", "pull", "status", "abort")
            available -> listOf("begin", "pull", "commit")
            else -> listOf("read", "begin", "chunk", "commit")
        }
        assertEquals(listOf("capabilities", "capabilities", "info", "probe") + expected, calls)
    }
}
