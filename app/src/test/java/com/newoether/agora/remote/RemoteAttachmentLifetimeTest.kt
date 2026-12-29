package com.newoether.agora.remote

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import com.newoether.agora.model.SelectedAttachment
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class RemoteAttachmentLifetimeTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun cancellationAfterCopyBeforeMainDispatchDeletesOnlyTheUnpublishedCopy() = runBlocking {
        val uri = Uri.parse("content://test/file")
        val resolver = mockk<ContentResolver>()
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        every { context.cacheDir } returns files.root
        every { context.contentResolver } returns resolver
        every { resolver.getType(uri) } returns "text/plain"
        every { resolver.query(uri, any(), null, null, null) } returns null
        val bytes = "original".toByteArray()
        every { resolver.openInputStream(uri) } answers { bytes.inputStream() }
        val store = RemoteAttachmentStore(context)
        val retained = store.import(uri, "retained")
        val file = File(requireNotNull(retained.localPath))
        lateinit var copy: Job
        every { resolver.openInputStream(uri) } answers {
            object : ByteArrayInputStream(bytes) {
                override fun close() {
                    super.close()
                    copy.cancel()
                }
            }
        }
        copy = launch(start = CoroutineStart.LAZY) { store.import(uri, "cancelled"); fail("Lost cancellation") }
        copy.join()
        assertTrue(copy.isCancelled)
        assertEquals(listOf(file), file.parentFile!!.listFiles()!!.toList())
        assertArrayEquals(bytes, file.readBytes())
        store.remove(retained)
        assertFalse(file.exists())
    }

    @Test fun lateSuccessAndFailureNeverRepublishARemovedOwnerOrReadRemainingFiles() = runTest {
        for (succeeds in listOf(true, false)) {
            val owner = "device/chat"
            val state = MutableStateFlow(RemoteState(devices = listOf(RemoteDevice("device", "PC", "device"))))
            val store = mockk<RemoteAttachmentStore>(relaxed = true)
            val completion = CompletableDeferred<SelectedAttachment>()
            coEvery { store.import(any(), any()) } coAnswers { completion.await() }
            val drafts = RemoteAttachmentDrafts(store, backgroundScope, state) { _, _ -> fail("Stale failure") }
            val uris = listOf(Uri.parse("content://test/first"), Uri.parse("content://test/second"))
            val copy = requireNotNull(drafts.add(owner, uris))
            runCurrent()
            val imported = state.value.attachments.getValue(owner).first().copy(localPath = "copied")
            state.value = RemoteState()
            if (succeeds) completion.complete(imported) else completion.completeExceptionally(IOException("old"))
            copy.join()
            assertTrue(state.value.attachments.isEmpty())
            assertNull(drafts.add(owner, uris))
            coVerify(exactly = 1) { store.import(any(), any()) }
            verify(exactly = if (succeeds) 1 else 0) { store.remove(imported) }
        }
    }
}
