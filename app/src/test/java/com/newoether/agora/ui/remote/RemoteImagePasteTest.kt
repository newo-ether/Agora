package com.newoether.agora.ui.remote

import android.content.ClipDescription
import android.content.ClipData
import android.net.Uri
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputContentInfo
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class RemoteImagePasteTest {
    @Test fun clipboardKeepsTextAndRejectsFilePaths() {
        val uri = Uri.parse("content://keyboard/image/2")
        val clip = ClipData("photo", arrayOf("image/png"), ClipData.Item(uri))
        clip.addItem(ClipData.Item("text"))
        clip.addItem(ClipData.Item(Uri.parse("file:///not-a-grant.jpg")))
        val resolver = RuntimeEnvironment.getApplication().contentResolver
        assertEquals(listOf(uri), (0 until clip.itemCount).mapNotNull {
            clip.getItemAt(it).imageUri(resolver, clip.description.hasMimeType("image/*"))
        })
        assertEquals("text", clip.getItemAt(1).text)
    }

    @Test fun keyboardConnectedBeforeCapabilitiesCanCommitImageWithoutRefocus() {
        val info = EditorInfo().apply { contentMimeTypes = arrayOf("*/*", "text/plain") }
        val base = BaseInputConnection(View(RuntimeEnvironment.getApplication()), true)
        var ready = false
        val received = mutableListOf<Uri>()
        val input = remoteImageConnection(base, info, { ready }) { received += it; Job().apply { complete() } }
        assertTrue(info.contentMimeTypes.orEmpty().toList().containsAll(listOf("image/*", "image/png", "text/plain")))
        val uri = Uri.parse("content://keyboard/image/1")
        val photo = InputContentInfo(uri, ClipDescription("picture", arrayOf("image/png")), null)
        assertFalse(input.commitContent(photo, 0, null))
        ready = true
        assertTrue(input.commitContent(photo, 0, null))
        assertTrue(input.commitText("text", 1))
        assertEquals("text", base.editable.toString())
        ready = false
        assertFalse(input.commitContent(photo, 0, null))
        assertEquals(listOf(uri), received)
    }
}
