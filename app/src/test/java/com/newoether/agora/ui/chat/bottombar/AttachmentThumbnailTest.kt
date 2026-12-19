package com.newoether.agora.ui.chat.bottombar

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil.size.Size
import com.newoether.agora.data.AttachmentModes
import com.newoether.agora.model.AttachmentStorage
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.viewmodel.AttachmentPolicy
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w360dp-h800dp-mdpi")
class AttachmentThumbnailTest {
    @get:Rule val compose = createComposeRule()

    @Test fun composerUsesABoundedDecodeWithoutChangingTheSource() = runBlocking {
        val source = "file:///test/photo-8192.jpg"
        val request = previewRequest(ApplicationProvider.getApplicationContext(), source, 192)
        assertEquals(source, request.data)
        assertEquals(Size(192, 192), request.sizeResolver.size())
    }

    @Test fun cancelSlidesDownBeforeClose() = checkExit("Cancel")

    @Test fun removeWaitsForSlideDownBeforeDetachingThumbnail() = checkExit("Remove")

    @Test fun successfulApplySlidesDownBeforeClose() = checkExit("Apply")

    private fun checkExit(action: String) {
        val policy = AttachmentPolicy(AttachmentModes(), true, true)
        val owner = DeliveryOwner("draft", mockk(), policy)
        val item = SelectedAttachment(uri = "note", type = "file", mimeType = "text/plain", draftOriginal = "note")
        coEvery { owner.controller.changeDelivery("draft", item.localId, true, any(), any(), any()) } returns true
        val events = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                DeliverySheet(owner, item, policy, { events += it }, { events += "closed" })
            }
        }
        if (action == "Apply") compose.onNodeWithText("Sandbox Link").performClick()
        val title = compose.onNodeWithText("Send As")
        val top = title.getUnclippedBoundsInRoot().top
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText(action).performClick()
        compose.mainClock.advanceTimeBy(96)
        val during = title.getUnclippedBoundsInRoot().top
        assertTrue("Expected movement from $top down to $during", during > top)
        compose.runOnIdle { assertTrue(events.isEmpty()) }
        compose.mainClock.advanceTimeBy(1200)
        compose.runOnIdle {
            val expected = if (action == "Remove") listOf("closed", item.localId) else listOf("closed")
            assertEquals(expected, events)
        }
    }

    @Test fun pdfLinkNoticeOnlyAppliesToWholeDocument() {
        val policy = AttachmentPolicy(AttachmentModes(), enabled = true, available = true)
        val owner = DeliveryOwner("draft", mockk(), policy)
        val item = SelectedAttachment(uri = "doc", type = "pdf", pageCount = 7, draftOriginal = "doc",
            storage = AttachmentStorage.LOCAL_SANDBOX_PENDING)
        compose.setContent { MaterialTheme { DeliverySheet(owner, item, policy, {}, {}) } }
        val notice = compose.onNodeWithText("entire PDF", substring = true)
        notice.assertIsDisplayed()
        val title = compose.onNodeWithText("Send As")
        val start = title.getUnclippedBoundsInRoot().top
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Embed Pages").performClick()
        val tops = sampleTitleTops(title)
        assertTrue("Expected continuous expansion $start -> $tops", start > tops[10] && tops[10] > tops.last())
        notice.assertDoesNotExist()
        compose.onNodeWithText("selected pages as images", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Sandbox Link").performClick()
        val shrinking = sampleTitleTops(title)
        assertTrue("Expected continuous collapse $shrinking", tops.last() < shrinking[10] && shrinking[10] < start)
        assertEquals(start, shrinking.last())
        compose.mainClock.autoAdvance = true
        notice.assertIsDisplayed()
    }

    // Advance Android measurement and placement along with the animation clock on each frame.
    private fun sampleTitleTops(title: SemanticsNodeInteraction) = List(32) {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        title.getUnclippedBoundsInRoot().top
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "en-w440dp-h800dp-mdpi")
    fun descriptionAloneResizesTheSheetGradually() {
        val policy = AttachmentPolicy(AttachmentModes(), true, true)
        val owner = DeliveryOwner("draft", mockk(), policy)
        val item = SelectedAttachment(uri = "note", type = "file", mimeType = "text/plain",
            draftOriginal = "note", storage = AttachmentStorage.LOCAL_SANDBOX_PENDING)
        compose.setContent { MaterialTheme { DeliverySheet(owner, item, policy, {}, {}) } }
        val title = compose.onNodeWithText("Send As")
        val start = title.getUnclippedBoundsInRoot().top
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Embed Text").performClick()
        val tops = sampleTitleTops(title)
        assertTrue("Expected text-only resize $start -> $tops", start < tops[10] && tops[10] < tops.last())
    }

    @Test fun disabledSandboxRequiresExplicitSwitchFromOldLink() {
        val policy = AttachmentPolicy(AttachmentModes(), enabled = false, available = false)
        val owner = DeliveryOwner("draft", mockk(), policy)
        val item = SelectedAttachment(uri = "note", type = "file", mimeType = "text/plain",
            draftOriginal = "note", storage = AttachmentStorage.LOCAL_SANDBOX_PENDING)
        compose.setContent { MaterialTheme { DeliverySheet(owner, item, policy, {}, {}) } }
        compose.onNodeWithText("Sandbox Link").assertDoesNotExist()
        compose.onNodeWithText("Apply").assertIsNotEnabled()
        compose.onNodeWithText("Embed Text").assertIsNotSelected().performClick()
        compose.onNodeWithText("Embed Text").assertIsSelected()
        compose.onNodeWithText("Apply").assertIsEnabled()
        compose.onNodeWithText("Link unavailable", substring = true).assertDoesNotExist()
    }

    @Test fun compactThumbnailPreviewsOnTapAndEditsOnLongPress() {
        val owner = DeliveryOwner("draft", mockk(), AttachmentPolicy(AttachmentModes(), true, true))
        val file = SelectedAttachment(uri = "note", type = "file", fileName = "a.txt",
            mimeType = "text/plain", preparedText = "hello", draftOriginal = "note")
        val previews = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                AttachmentPreviewRow(listOf(file), editable = true, onRemove = {}, onRetry = {},
                    onAllMediaClick = null, onFileContentClick = { _, text -> previews += text },
                    onPdfPagesClick = null, delivery = owner)
            }
        }
        val tile = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
        tile.assertWidthIsEqualTo(64.dp).assertHeightIsEqualTo(64.dp)
        compose.onAllNodes(hasClickAction()).assertCountEquals(2)
        tile.performTouchInput { click() }
        compose.onNodeWithText("Send As").assertDoesNotExist()
        tile.performTouchInput { longClick() }
        compose.onNodeWithText("Send As").assertIsDisplayed()
        val link = compose.onNodeWithText("Sandbox Link")
        val inline = compose.onNodeWithText("Embed Text")
        inline.assertIsSelected()
        assertEquals(link.getUnclippedBoundsInRoot().top, inline.getUnclippedBoundsInRoot().top)
        link.performClick()
        link.assertIsSelected()
        val pathHint = compose.onNodeWithText("file path", substring = true)
        pathHint.assertIsDisplayed()
        inline.performClick()
        inline.assertIsSelected()
        pathHint.assertDoesNotExist()
        compose.onNodeWithText("extracted text", substring = true).assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf("hello"), previews) }
    }
}
