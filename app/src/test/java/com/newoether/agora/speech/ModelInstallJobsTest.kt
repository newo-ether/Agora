package com.newoether.agora.speech

import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelInstallJobsTest {
    @Test
    fun cancelledWriterCannotOverwriteOrUnregisterItsSuccessor() = runBlocking {
        withTimeout(5000) {
            val jobs = ModelInstallJobs(this)
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val second = CompletableDeferred<Unit>()
            val events = mutableListOf<String>()
            jobs.start("id") {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        withTimeout(2000) { release.await() }
                        events += "first stopped"
                    }
                }
            }
            started.await()
            jobs.cancel("id")
            jobs.start("id") {
                events += "second started"
                second.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    events += "second stopped"
                }
            }
            assertFalse(second.isCompleted)
            release.complete(Unit)
            second.await()
            val deleting = async(start = CoroutineStart.UNDISPATCHED) {
                jobs.delete("id") { events += "deleted" }
            }
            deleting.await()
            assertEquals(listOf("first stopped", "second started", "second stopped", "deleted"), events)
        }
    }

    @Test
    fun sameSizeFileMustMatchCurrentRevisionDigest() = runBlocking {
        val file = Files.createTempFile("model", ".bin").toFile()
        try {
            file.writeText("new")
            val digest = sha256(file)
            assertTrue(verifiedModelFile(file, 3L, digest))
            file.writeText("old")
            assertFalse(verifiedModelFile(file, 3L, digest))
            assertFalse(file.exists())
        } finally {
            file.delete()
        }
    }
}
