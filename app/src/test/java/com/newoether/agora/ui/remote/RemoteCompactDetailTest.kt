package com.newoether.agora.ui.remote

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import com.newoether.agora.R
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.remote.*
import io.mockk.every
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "en-w400dp-h800dp-mdpi")
internal class RemoteCompactDetailTest : RemoteConversationFixture() {
    private val payload = MutableStateFlow<ChatMessage?>(null)

    private var grant: RemoteMessageActions? = null

    private fun frame(status: String, detail: String?) {
        val busy = status == "running"
        val runtime = if (busy) RemoteRuntime("active", "turn", compacting = true) else RemoteRuntime("idle")
        val caps = RemoteCapabilities(history = true, live = true, idleSend = true,
            controls = RemoteControls(messageActions = true))
        val adapter = RemoteAdapter("agora-desktop", "agora", "desktop", "connected",
            nativeScopeId = "scope", capabilities = caps)
        val session = RemoteSession("chat", "Chat", "", 0,
            access = RemoteSessionAccess("scope", "canonical", "binding", caps))
        val nodes = listOf(RemoteMessageNode("compact_c", "turn", null, "assistant", 2, status + detail, 0,
            compaction = status, hasCompactDetail = detail != null, actions = grant))
        val groups = projectRemoteTopology(nodes, runtime)
        payload.value = groups.single().stub.copy(text = detail.orEmpty())
        state = state.copy(devices = state.devices.map { it.copy(adapters = listOf(adapter), multiAdapter = true) },
            adapterSelections = mapOf("device" to adapter.id), session = session, draftSessionId = null,
            hydrationEnabled = true, runtime = runtime, nodes = nodes, messageGroups = groups)
    }

    private fun open(status: String, detail: String?) {
        frame(status, detail)
        every { vm.observeMessage(any(), any()) } returns payload
        every { vm.cachedMessage(any(), any()) } answers { payload.value }
        show()
        // The compact spinner is intentionally perpetual until a terminal frame.
        compose.mainClock.autoAdvance = status != "running"
        settle()
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(1100)
        compose.waitForIdle()
    }

    private fun awaitBody(label: String) {
        // Markdown is prepared off the test clock. Give the result a frame
        // without waiting for the in-progress animation itself to finish.
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.mainClock.advanceTimeBy(64)
            compose.onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun update(status: String, detail: String) {
        compose.runOnIdle { frame(status, detail); Snapshot.sendApplyNotifications() }
        settle()
    }

    @Test fun tappingThePillShowsTheSameSheetFromPlaceholderToTerminalSummary() {
        open("running", null)
        compose.onNodeWithText(text(R.string.context_compacting)).assertHasClickAction().performClick()
        settle()
        compose.onNodeWithText(text(R.string.context_compact_streaming)).assertExists()
        update("running", "First summary")
        awaitBody("First summary")
        update("completed", "Final summary")
        awaitBody("Final summary")
        compose.onNodeWithText("First summary", substring = true).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.recompact)).assertDoesNotExist()
    }

    @Test fun realStreamingSheetKeepsReadingPositionThroughMultipleUpdatesAndCompletion() {
        val base = (1..48).joinToString("\n\n") { "Paragraph $it." }
        open("running", base)
        compose.onNodeWithText(text(R.string.context_compacting)).performClick()
        settle()
        awaitBody("Paragraph 48.")
        val viewport = compose.onNode(hasScrollAction() and
            hasAnyDescendant(hasText("Paragraph 1.", substring = true)) and
            !SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
        fun axis() = viewport.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        settle()
        assertTrue(axis().maxValue() > 600f)
        // The first upward gesture expands SmoothBottomSheet. Only then does
        // the document consume scroll, just like a drag on the phone.
        viewport.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 800f) }
        settle()
        val delta = 320f - axis().value()
        viewport.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, delta) }
        settle()
        val offset = axis().value()
        assertTrue("offset=$offset max=${axis().maxValue()} delta=$delta", offset > 200f && offset < axis().maxValue())
        val extra = StringBuilder(base)
        repeat(3) { index ->
            val label = "More details $index."
            extra.append("\n\n").append(label)
            update(if (index == 2) "completed" else "running", extra.toString())
            awaitBody(label)
            settle()
            assertEquals(offset, axis().value(), 1f)
        }
    }

    @Test fun pillOpensAStoppedSummaryWithoutLocalMutationControls() {
        open("stopped", "Partial summary")
        compose.onNodeWithText(text(R.string.context_compact_stopped)).assertIsDisplayed().performClick()
        settle()
        awaitBody("Partial summary")
        compose.onNodeWithText(text(R.string.recompact)).assertDoesNotExist()
    }

    private fun menu() {
        compose.onNodeWithContentDescription(text(R.string.more)).performClick()
        settle()
    }

    @Test fun runningMenuDisplaysBothDisabledActionsWithoutOpeningDetails() {
        open("running", null)
        menu()
        compose.onNodeWithText(text(R.string.recompact)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.delete)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.context_compact_streaming)).assertDoesNotExist()
    }

    @Test fun stoppedMarkerWithoutBodyCanRecompactAndDeleteOnlyAfterConfirmation() {
        val native = RemoteMessageActions("compact_c", "revision", regenerate = true, delete = true)
        grant = native
        open("stopped", null)
        val calls = mutableListOf<String>()
        every { vm.messageAction(state.accessOwner!!, state.messageGroups.single().stub.id, native, any(), null, any()) } answers {
            calls += arg<String>(3)
            true
        }
        menu()
        compose.onNodeWithText(text(R.string.recompact)).assertIsEnabled().performClick()
        settle()
        assertEquals(listOf("regenerate"), calls)
        menu()
        compose.onNodeWithText(text(R.string.delete)).assertIsEnabled().performClick()
        settle()
        compose.onNodeWithText(text(R.string.delete_compact_message_confirm)).assertIsDisplayed()
        assertEquals(listOf("regenerate"), calls)
        compose.onNodeWithText(text(R.string.delete)).performClick()
        settle()
        assertEquals(listOf("regenerate", "delete"), calls)
    }

    @Test fun menuClosesWhenTheSameMarkerGetsANewRevision() {
        grant = RemoteMessageActions("compact_c", "old", delete = true)
        open("completed", "First")
        menu()
        compose.onNodeWithText(text(R.string.recompact)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.delete)).assertIsEnabled()
        grant = grant!!.copy(revision = "new")
        update("completed", "Second")
        compose.onNodeWithText(text(R.string.delete)).assertDoesNotExist()
    }

    @Test fun oldDesktopMarkerHasAnExplicitEmptyState() {
        open("completed", null)
        compose.onNodeWithText(text(R.string.context_compact)).performClick()
        settle()
        awaitBody(text(R.string.remote_compact_detail_unavailable))
    }
}
