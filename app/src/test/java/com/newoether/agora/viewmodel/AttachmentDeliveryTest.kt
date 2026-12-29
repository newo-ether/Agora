package com.newoether.agora.viewmodel

import android.app.Application
import com.newoether.agora.data.AttachmentModes
import com.newoether.agora.model.AttachmentImportState
import com.newoether.agora.model.AttachmentStorage
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.util.AttachmentFiles
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

internal class AttachmentDeliveryTest : ComposerControllerTestFixture() {
    private val ready = AttachmentPolicy(AttachmentModes(), enabled = true, available = true)

    @Test fun mixedDefaultsAndCapabilityChangesDoNotRewriteExistingItems() {
        val image = attachment("photo")
        val video = attachment("movie").copy(type = "video")
        val pdf = attachment("pdf").copy(type = "pdf", pageCount = 800)
        assertFalse(ready.admit(image).storage.isLocalSandbox)
        assertTrue(ready.admit(video).storage.isLocalSandbox)
        val link = ready.admit(pdf)
        assertTrue(link.storage.isLocalSandbox)
        assertFalse(link.asProcessing().shouldPreparePdfPreview())
        assertTrue(link.asProcessing().shouldStartProcessingJob())
        val off = ready.copy(enabled = false, available = false)
        assertFalse(off.admit(pdf).storage.isLocalSandbox)
        assertFalse(off.admit(pdf).asProcessing().shouldPreparePdfPreview())
        assertTrue(off.conflict(link))
        assertTrue(ready.copy(tools = false).conflict(link))
        assertTrue(ready.copy(vision = false).conflict(image))
        assertFalse(ready.copy(vision = false).conflict(link))
        assertTrue(ready.copy(available = false).admit(video).storage.isLocalSandbox)
        assertFalse(video.copy(type = "file", mimeType = "application/zip").canEmbed())
    }

    @Test fun pdfLinkOnlyBuildsCoverAndCanBeReplacedBySpecificPages() = runTest {
        val raw = temporaryFolder.newFile("doc.pdf").apply { writeText("PDF") }
        val app = mockk<Application>()
        every { app.filesDir } returns temporaryFolder.root
        val rendered = mutableListOf<Set<Int>?>()
        val persistence = MemoryDraftPersistence(emptyMap())
        val home = temporaryFolder.newFolder("pdf-home")
        val controller = ConversationComposerController(
            scope = backgroundScope,
            drafts = ComposerDraftController(persistence = persistence, releaseAttachments = repository()::deleteUnreferencedDraftAttachmentFiles),
            processor = AttachmentImportProcessor(
                app = app, readPdfPageCount = { 1200 },
                renderAllPdfPages = { _, _, _, _ -> error("No eager rendering") },
                renderPdf = { _, pages, _ ->
                    rendered += pages
                    pages.orEmpty().map { temporaryFolder.newFile().path }
                },
                measureArtifact = { com.newoether.agora.model.ImageArtifact(it, "image/png", 100, 100, 100) },
            ),
            sandboxHomeDir = { home }, policy = { ready },
        )
        controller.load("owner")
        try {
            assertTrue(controller.importAttachment("owner", SelectedAttachment(
                localId = "doc", type = "pdf", uri = raw.path, fileName = raw.name, mimeType = "application/pdf",
            )))
            controller.awaitProcessing("owner")
            assertEquals(listOf(setOf(0)), rendered)
            assertNull(persistence.attachment("owner").originalPages)
            assertFalse(controller.changeDelivery("owner", "doc", false, setOf(1200)))
            assertFalse(controller.changeDelivery("owner", "doc", false, emptySet()))
            assertTrue(controller.changeDelivery("owner", "doc", false, setOf(22, 1100)))
            controller.awaitProcessing("owner")
            assertEquals(listOf(setOf(0), setOf(22, 1100)), rendered)
            val inline = persistence.attachment("owner")
            assertEquals(setOf(22, 1100), inline.originalPages)
            assertEquals(2, MessagePayloadBuilder().buildComposerPayload(listOf(inline)).allImages.size)
            assertTrue(controller.changeDelivery("owner", "doc", true))
            controller.awaitProcessing("owner")
            val linked = persistence.attachment("owner")
            assertTrue(linked.storage.isLocalSandbox)
            assertEquals(setOf(0), rendered.last())
            assertEquals(inline.originalPages, linked.originalPages)
            assertTrue(controller.changeDelivery("owner", "doc", false, linked.originalPages))
            controller.awaitProcessing("owner")
            assertEquals(setOf(22, 1100), rendered.last())
        } finally {
            controller.release("owner")
        }
    }

    @Test fun sandboxRoundTripUsesImmutableDraftBytesAndBlocksWhileFrozen() = runTest {
        val app = mockk<Application>()
        every { app.filesDir } returns temporaryFolder.root
        val raw = temporaryFolder.newFile("original.txt").apply { writeText("original") }
        val home = temporaryFolder.newFolder("home")
        val persistence = MemoryDraftPersistence(emptyMap())
        var mode = ready
        val controller = ConversationComposerController(
            scope = backgroundScope,
            drafts = ComposerDraftController(persistence = persistence, releaseAttachments = repository()::deleteUnreferencedDraftAttachmentFiles),
            processor = AttachmentImportProcessor(app = app, readText = { file, _ -> File(file).readText() }),
            sandboxHomeDir = { home }, policy = { mode },
        )
        val id = "delivery"
        val owner = "owner"
        controller.load(owner)
        try {
            assertTrue(controller.importAttachment(owner, SelectedAttachment(
                localId = id, type = "file", uri = raw.path, fileName = raw.name, mimeType = "text/plain",
            )))
            controller.awaitProcessing(owner)
            val link = persistence.attachment(owner)
            assertEquals(AttachmentImportState.READY, link.importState)
            assertTrue(link.storage.isLocalSandbox)
            assertTrue(link.draftOriginal in AttachmentFiles.ownedPaths(listOf(link)))
            File(link.localPath!!).writeText("external change")
            mode = ready.copy(enabled = false, available = false)
            assertNull(controller.freezeSubmission(owner, 1L, "", listOf(id)))
            assertTrue(controller.changeDelivery(owner, id, false))
            controller.awaitProcessing(owner)
            val inline = persistence.attachment(owner)
            assertEquals("original", inline.preparedText)
            assertNull(inline.sandboxPath)
            assertFalse(controller.changeDelivery(owner, id, true))
            mode = ready
            assertNotNull(controller.freezeSubmission(owner, 2L, "", listOf(id)))
            assertFalse(controller.changeDelivery(owner, id, true))
            controller.releaseSubmission(owner, 2L)
            assertTrue(controller.changeDelivery(owner, id, true))
            controller.awaitProcessing(owner)
            assertEquals("original", File(persistence.attachment(owner).localPath!!).readText())
        } finally {
            controller.release(owner)
        }
    }
}
