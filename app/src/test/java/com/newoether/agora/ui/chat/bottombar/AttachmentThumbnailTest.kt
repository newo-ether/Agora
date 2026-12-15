package com.newoether.agora.ui.chat.bottombar

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.newoether.agora.data.AttachmentModes
import com.newoether.agora.model.AttachmentStorage
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.viewmodel.AttachmentPolicy
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w360dp-h800dp-mdpi")
class AttachmentThumbnailTest {
    @get:Rule val compose = createComposeRule()

    @Test fun pdfLinkNoticeOnlyAppliesToWholeDocument() {
        val policy = AttachmentPolicy(AttachmentModes(), enabled = true, available = true)
        val owner = DeliveryOwner("draft", mockk(), policy)
        val item = SelectedAttachment(uri = "doc", type = "pdf", pageCount = 7, draftOriginal = "doc",
            storage = AttachmentStorage.LOCAL_SANDBOX_PENDING)
        compose.setContent { MaterialTheme { DeliverySheet(owner, item, policy, {}, {}) } }
        val notice = compose.onNodeWithText("entire PDF", substring = true)
        notice.assertIsDisplayed()
        compose.onNodeWithText("Embed Pages").performClick()
        notice.assertDoesNotExist()
        compose.onNodeWithText("selected pages as images", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Sandbox Link").performClick()
        notice.assertIsDisplayed()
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
