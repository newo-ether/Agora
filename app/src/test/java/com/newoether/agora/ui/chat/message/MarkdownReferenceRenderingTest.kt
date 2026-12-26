package com.newoether.agora.ui.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.model.ReferenceLinkHandlerImpl
import com.mikepenz.markdown.model.State
import com.newoether.agora.remote.RemoteArtifact
import com.newoether.agora.remote.RemoteMessage
import com.newoether.agora.remote.withInlineArtifacts
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.MarkdownParser
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarkdownReferenceRenderingTest {
    // Queue UI continuations on the test scheduler when Markdown parsing returns from Default.
    // An unconfined continuation can otherwise remeasure the lazy list on the parser thread.
    @get:Rule val compose = createComposeRule()
    private enum class Mode { MESSAGE, PREPARED, LAZY }
    private val content = mutableStateOf("")
    private val streaming = mutableStateOf(false)
    private val opened = mutableListOf<String>()
    private var lazyState: LazyListState? = null
    private val definitions = (1..48).joinToString("\n") { "[Z$it]: https://example.com/$it" }

    @Test fun remoteHtmlOpensThroughReadOnlySystemIntentOnTap() {
        val ref = com.newoether.agora.model.RemoteFileReference("m", "rev", 0, "page.html", "text/html")
        var reads = 0
        val started = mutableListOf<android.content.Intent>()
        val context = object : android.content.ContextWrapper(org.robolectric.RuntimeEnvironment.getApplication()) {
            override fun startActivity(intent: android.content.Intent) { started += intent }
        }
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(androidx.compose.ui.platform.LocalContext provides context,
                    LocalRemoteFileLoader provides { _, directory, _ ->
                    reads++
                    directory.mkdirs()
                    java.io.File(directory, "page.html").apply { writeText("<p>Test</p>") }
                }) {
                    RemoteFileCards(listOf(ref))
                }
            }
        }
        assertEquals(0, reads)
        // AndroidX FileProvider compares slash-separated canonical paths. Robolectric's
        // Windows files have backslashes, so check the actual root and stub URI encoding.
        val expected = java.io.File(context.cacheDir, "shared/remote/page.html")
        io.mockk.mockkStatic(androidx.core.content.FileProvider::class)
        try {
            io.mockk.every {
                androidx.core.content.FileProvider.getUriForFile(any(), "${context.packageName}.fileprovider", expected)
            } returns android.net.Uri.parse("content://${context.packageName}.fileprovider/shared/remote/page.html")
            compose.onNodeWithText("page.html").performClick()
            compose.waitForIdle()
            assertEquals(1, reads)
            assertTrue(expected.isFile)
        } finally {
            io.mockk.unmockkStatic(androidx.core.content.FileProvider::class)
        }
        val intent = started.single()
        assertEquals(android.content.Intent.ACTION_VIEW, intent.action)
        assertEquals("text/html", intent.type)
        assertEquals("content", intent.data?.scheme)
        assertTrue(intent.flags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test fun remoteVisualizationIsLoadedAtItsMarkdownPositionWhileOrdinaryHtmlStaysAnAttachment() {
        val source = RemoteMessage("m", "t", null, "assistant",
            "[chart.html](<C:/outputs/chart.html>)\n\n[report](report.html)", null,
            artifacts = listOf(RemoteArtifact("chart.html", "text/html"), RemoteArtifact("report.html", "text/html")))
        val display = source.withInlineArtifacts()
        assertNull(display.artifacts.last().inlineLink)
        val vis = com.newoether.agora.model.RemoteFileReference("m", "rev", 0, "chart.html", "text/html",
            requireNotNull(display.artifacts.first().inlineLink))
        val loads = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                val assets = rememberChatMarkdownAssets(textColor = MaterialTheme.colorScheme.onSurface)
                CompositionLocalProvider(LocalRemoteFileLoader provides { ref, _, _ ->
                    loads.add(ref.name)
                    kotlinx.coroutines.awaitCancellation()
                }) {
                    MarkdownMediaGalleryHost(listOf(vis)) {
                        StreamingMarkdownMessage(display.text, false, assets.renderContext)
                    }
                }
            }
        }
        compose.waitUntil(10_000) { loads.isNotEmpty() }
        compose.waitForIdle()
        assertEquals(listOf("chart.html"), loads)
    }

    @Test fun remoteVisualizationKeepsFollowingRowAnchoredWhileLoadingAndReusesPreviewControls() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val ref = com.newoether.agora.model.RemoteFileReference("m", "rev", 0, "chart.html", "text/html", "vis")
        val available = kotlinx.coroutines.CompletableDeferred<Unit>()
        val list = LazyListState()
        val mounted = mutableStateOf(true)
        var reads = 0
        val full = context.getString(com.newoether.agora.R.string.html_preview_fullscreen)
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalRemotePlayback provides rememberRemotePlayback("session"),
                    LocalRemoteFileLoader provides { _, directory, _ ->
                    reads++
                    available.await()
                    directory.mkdirs()
                    java.io.File(directory, "chart.html").apply {
                        writeText("<audio src='data:audio/mpeg;base64,AQID'></audio>")
                    }
                }) {
                    LazyColumn(state = list, modifier = Modifier.size(360.dp, 550.dp)) {
                        item(key = "answer") { if (mounted.value) RemoteFileCards(listOf(ref)) }
                        item(key = "following") { androidx.compose.material3.Text("Following message") }
                        item { Box(Modifier.size(360.dp, 450.dp)) }
                    }
                }
            }
        }
        compose.onNodeWithText("Visualize").assertIsDisplayed()
        compose.runOnIdle { list.requestScrollToItem(0, 24) }
        fun anchor() = compose.onNodeWithText("Following message").fetchSemanticsNode().boundsInRoot.top
        val before = anchor()
        available.complete(Unit)
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription(full).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(before, anchor(), 0.1f)
        compose.runOnIdle {
            list.requestScrollToItem(0)
            mounted.value = false
        }
        compose.onNodeWithText("Visualize").assertDoesNotExist()
        compose.runOnIdle { mounted.value = true }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription(full).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, reads)
        compose.onNodeWithContentDescription(full).performClick()
        compose.onNodeWithContentDescription(context.getString(com.newoether.agora.R.string.provider_close)).performClick()
        compose.onNodeWithContentDescription(context.getString(com.newoether.agora.R.string.more)).performClick()
        compose.onNodeWithText("visualize-1.mp3").assertIsDisplayed()
    }

    @Test fun remoteDesktopVideoLinkShowsDownloadProgressInPlace() {
        val name = "received-" + "a".repeat(64) + ".mp4"
        val path = "C:/Users/example/AppData/Local/AgoraDesktop/markdown-media/$name"
        val message = RemoteMessage("m", "turn", null, "assistant", "[直接打开这条视频]($path)", null,
            artifacts = listOf(RemoteArtifact(name, "video/mp4", path))).withInlineArtifacts()
        assertFalse(message.text.contains("C:/"))
        val file = com.newoether.agora.model.RemoteFileReference("m", "rev", 0, name, "video/mp4",
            message.artifacts.single().inlineLink)
        compose.setContent {
            MaterialTheme {
                val assets = rememberChatMarkdownAssets(textColor = MaterialTheme.colorScheme.onSurface)
                CompositionLocalProvider(LocalRemoteFileLoader provides { ref, _, progress ->
                    check(ref == file)
                    if (progress == null) null else {
                        progress(50, 100)
                        kotlinx.coroutines.awaitCancellation()
                    }
                }) {
                    MarkdownMediaGalleryHost(listOf(file)) {
                        StreamingMarkdownMessage(message.text, false, assets.renderContext)
                    }
                }
            }
        }
        awaitText(name)
        compose.onNodeWithText(name).performClick()
        compose.onNodeWithText("50%", substring = true).assertIsDisplayed()
    }

    @Test fun remoteDocumentShowsProgressAfterClick() {
        val file = com.newoether.agora.model.RemoteFileReference("m", "rev", 0, "book.pdf", "application/pdf")
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalRemoteFileLoader provides { _, _, progress ->
                    checkNotNull(progress)(123, 400)
                    kotlinx.coroutines.awaitCancellation()
                }) { RemoteFileCards(listOf(file)) }
            }
        }
        compose.onNodeWithText("book.pdf").performClick()
        compose.onNodeWithText("30%", substring = true).assertIsDisplayed()
    }

    @Test fun remoteAudioAndVideoEmbedsUseTheirOwnCardsInPlace() {
        val files = listOf("notes.mp3" to "audio/mpeg", "orbit.mp4" to "video/mp4").mapIndexed { index, (name, mime) ->
            com.newoether.agora.model.RemoteFileReference("m", "rev", index, name, mime, "C:/outputs/$name")
        }
        val message = RemoteMessage("m", "turn", null, "assistant",
            "![audio](C:/outputs/notes.mp3)\n\n![video](C:/outputs/orbit.mp4)\n\n[Open MP4](C:/outputs/orbit.mp4)", null,
            artifacts = files.map { RemoteArtifact(it.name, it.mime, it.inlineLink) }).withInlineArtifacts()
        assertFalse("Open MP4" in message.text)
        compose.setContent {
            MaterialTheme {
                val assets = rememberChatMarkdownAssets(textColor = MaterialTheme.colorScheme.onSurface)
                CompositionLocalProvider(LocalRemoteFileLoader provides { _, _, progress ->
                    check(progress == null)
                    null
                }) {
                    MarkdownMediaGalleryHost(files) {
                        StreamingMarkdownMessage(message.text, false, assets.renderContext)
                    }
                }
            }
        }
        awaitText("orbit.mp4")
        for (file in files) {
            val label = compose.onNodeWithText(file.name, useUnmergedTree = true)
            label.assertExists().assertIsDisplayed()
            label.assert(hasAnyAncestor(hasClickAction()))
        }
    }

    @Test fun taskMarkersAreReadOnlyCheckboxesInStreamingAndFinalLists() {
        content.value = "- [x] **Done**\n- [ ] Next\n  - [X] Nested\n- Plain `[x]`"
        streaming.value = true
        host()
        awaitText("Nested")
        fun checkMarkers() {
            val boxes = compose.onAllNodes(isToggleable(), useUnmergedTree = true)
            boxes.assertCountEquals(3)
            boxes[0].assertIsOn().assertHasNoClickAction()
            boxes[1].assertIsOff().assertHasNoClickAction()
            boxes[2].assertIsOn().assertHasNoClickAction()
            // Inline code may have its own span and padding. Only that literal may survive.
            val text = texts().joinToString("") { it.text }
            assertTrue(text, "Plain" in text)
            assertEquals(text, 1, text.windowed(3).count { it == "[x]" })
        }
        checkMarkers()
        compose.runOnIdle { streaming.value = false }
        compose.waitForIdle()
        checkMarkers()
    }

    @Test fun streamingDefinitionsResolveStableTextAndKeepHeightThroughTerminalization() {
        content.value = "Answer [Z1].\n\n"
        streaming.value = true
        host()
        awaitText("Answer")
        val baseline = height()
        compose.runOnIdle { content.value += "[Z1]: https://example.com/" }
        awaitLink("https://example.com/")
        compose.runOnIdle { content.value = "Answer [Z1].\n\n$definitions\n" }
        awaitLink("https://example.com/1")
        assertEquals(baseline, height(), 0.1f)
        clickReference("https://example.com/1")
        compose.runOnIdle { streaming.value = false }
        compose.waitForIdle()
        assertEquals(baseline, height(), 0.1f)
        awaitLink("https://example.com/1")
        assertNoDefinitionText()
    }

    @Test fun terminalizationAndBlockReplacementShareLazyRemeasure() {
        val list = LazyListState()
        val visible = mutableStateOf(true)
        content.value = "Starting answer"
        streaming.value = true
        compose.setContent {
            MaterialTheme {
                val assets = rememberChatMarkdownAssets(MaterialTheme.colorScheme.onSurface)
                LazyColumn(state = list, modifier = Modifier.size(360.dp, 600.dp)) {
                    if (visible.value) {
                        item(key = "answer") {
                            StreamingMarkdownMessage(
                                content.value,
                                streaming.value,
                                assets.renderContext,
                                modifier = Modifier.onSizeChanged { list.requestScrollToItem(0) },
                            )
                        }
                    }
                    item(key = "following") { androidx.compose.material3.Text("Following message") }
                }
            }
        }
        awaitText("Starting answer")
        repeat(8) { iteration ->
            compose.runOnIdle {
                content.value += "\n\nBlock $iteration.\n\n> Quoted $iteration.\n\n- First\n- Second\n\nTail $iteration"
                list.requestScrollToItem(0)
            }
            awaitText("Tail $iteration")
        }
        compose.runOnIdle { list.requestScrollToItem(0) }
        compose.waitForIdle()
        compose.runOnIdle {
            content.value += " terminal.\n\nFinal answer."
            streaming.value = false
            list.requestScrollToItem(0)
        }
        awaitText("Final answer.")
        compose.runOnIdle {
            visible.value = false
            content.value = ""
            list.requestScrollToItem(0)
        }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(1, list.layoutInfo.totalItemsCount) }
        compose.onNodeWithText("Following message").assertIsDisplayed()
    }

    @Test fun historicalMessageKeepsParagraphSpacingWith48Definitions() = verifyStatic(Mode.MESSAGE)
    @Test fun preparedMessageUsesDefinitionsWithoutRenderingTheirRows() = verifyStatic(Mode.PREPARED)
    @Test fun virtualizedDetailSkipsDefinitionItemsAndKeepsParagraphSpacing() = verifyStatic(Mode.LAZY)

    @Test fun duplicateDefinitionUsesFirstDestinationAndInlineLinkCannotReplaceIt() {
        content.value = "Answer [Z1] and [inline](https://inline.example).\n\n" +
            "[Z1]: https://first.example\n[Z1]: https://second.example\n"
        host()
        awaitLink("https://first.example")
        clickReference("https://first.example")
        assertNoDefinitionText()
    }

    @Test fun nestedQuoteAndListDefinitionsStayInvisibleAndResolveBodyReferences() {
        content.value = "Answer [Z1].\n\n> Quoted.\n>\n> [Z1]: https://example.com/quote\n\n" +
            "- Listed.\n\n  [Z2]: https://example.com/list\n"
        host()
        awaitLink("https://example.com/quote")
        assertNoDefinitionText()
        assertTrue(texts().any { "Quoted." in it.text })
        assertTrue(texts().any { "Listed." in it.text })
    }

    @Test fun definitionLookingTextInFenceRemainsVisibleCodeAndDoesNotDefineLink() {
        content.value = "Answer [Z1].\n\n```\n[Z1]: https://example.com/code\n```"
        host()
        awaitText("https://example.com/code")
        assertTrue(texts().any { "[Z1]: https://example.com/code" in it.text })
        assertTrue(texts().all { it.getLinkAnnotations(0, it.length).isEmpty() })
    }

    private fun verifyStatic(mode: Mode) {
        val body = "Answer [Z1].\n\nSecond paragraph."
        content.value = body
        host(mode)
        awaitText("Second paragraph.")
        val baseline = height()
        val secondTop = compose.onNodeWithText("Second paragraph.", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.top
        val items = lazyState?.layoutInfo?.totalItemsCount
        compose.runOnIdle { content.value = "$body\n\n$definitions\n" }
        awaitLink("https://example.com/1")
        assertEquals(baseline, height(), 0.1f)
        assertEquals(secondTop, compose.onNodeWithText("Second paragraph.", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.top, 0.1f)
        if (mode == Mode.LAZY) assertEquals(items, lazyState?.layoutInfo?.totalItemsCount)
        clickReference("https://example.com/1")
        assertNoDefinitionText()
    }

    private fun host(mode: Mode = Mode.MESSAGE) {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalUriHandler provides object : UriHandler {
                    override fun openUri(uri: String) { opened += uri }
                }) {
                    val text = content.value
                    val prepared = remember(text, mode) {
                        if (mode == Mode.PREPARED) mapOf(text to State.Success(
                            node = MarkdownParser(GFMFlavourDescriptor()).buildMarkdownTreeFromString(text),
                            content = text, linksLookedUp = false,
                            referenceLinkHandler = ReferenceLinkHandlerImpl(),
                        )) else emptyMap()
                    }
                    val assets = rememberChatMarkdownAssets(
                        textColor = MaterialTheme.colorScheme.onSurface, preparedMarkdown = prepared,
                    )
                    Box(Modifier.width(360.dp).testTag("message")) {
                        if (mode == Mode.LAZY) {
                            val list = rememberLazyListState().also { lazyState = it }
                            LazyMarkdownTextContent(text, assets.renderContext, list,
                                modifier = Modifier.width(360.dp).heightIn(max = 600.dp))
                        } else {
                            StreamingMarkdownMessage(text, streaming.value, assets.renderContext)
                        }
                    }
                }
            }
        }
    }

    private fun texts(): List<AnnotatedString> = compose.onAllNodes(
        SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true,
    ).fetchSemanticsNodes().flatMap { it.config[SemanticsProperties.Text] }

    private fun awaitText(fragment: String) = compose.waitUntil(10_000) {
        texts().any { fragment in it.text }
    }

    private fun awaitLink(url: String) = compose.waitUntil(10_000) {
        texts().any { text -> text.getLinkAnnotations(0, text.length).any { (it.item as? LinkAnnotation.Url)?.url == url } }
    }

    private fun height(): Float {
        compose.waitForIdle()
        return compose.onNodeWithTag("message").fetchSemanticsNode().boundsInRoot.height
    }

    private fun clickReference(url: String) {
        val node = compose.onNodeWithText("Answer", substring = true, useUnmergedTree = true)
        val annotated = node.fetchSemanticsNode().config[SemanticsProperties.Text].first()
        val reference = annotated.getLinkAnnotations(0, annotated.length)
            .first { (it.item as? LinkAnnotation.Url)?.url == url }
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val point = layouts.single().getBoundingBox(reference.start).center
        node.performTouchInput { click(point) }
        compose.runOnIdle { assertEquals(url, opened.lastOrNull()) }
    }

    private fun assertNoDefinitionText() {
        assertFalse(texts().any { "]: https://" in it.text })
    }
}
