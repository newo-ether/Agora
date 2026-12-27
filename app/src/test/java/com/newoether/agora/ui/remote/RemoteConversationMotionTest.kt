package com.newoether.agora.ui.remote

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.Participant
import com.newoether.agora.remote.*
import io.mockk.every
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "en-w400dp-h800dp-mdpi")
internal class RemoteConversationMotionTest : RemoteConversationFixture() {
    private fun history(name: String): List<RemoteMessageGroup> {
        val row = ChatMessage(id = name, text = "Message $name", participant = Participant.USER)
        every { vm.observeMessage(any(), name) } returns flowOf(row)
        every { vm.cachedMessage(any(), name) } returns row
        return listOf(RemoteMessageGroup(row, emptyList()))
    }

    private fun change(next: RemoteState, millis: Long) {
        compose.runOnIdle { state = next; Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
    }

    @Test fun claudeSendScrollsThroughAnIntermediatePositionWhenTheConfirmedInputAppears() {
        val source = RemoteSource.CLAUDE_DESKTOP
        val caps = RemoteCapabilities(history = true, live = true, idleSend = true)
        val adapter = RemoteAdapter(source.id, source.family, source.origin, "connected",
            nativeScopeId = "scope", capabilities = caps)
        val session = RemoteSession("parent", "Task", "", 0,
            access = RemoteSessionAccess("scope", "canonical", "binding", caps))
        val old = (1..18).flatMap { history("prompt-$it") }
        val sent = history("sent")
        state = state.copy(devices = state.devices.map { it.copy(adapters = listOf(adapter), multiAdapter = true) },
            adapterSelections = mapOf("device" to adapter.id), session = session, draftSessionId = null,
            hydrationEnabled = true, messageGroups = old, runtime = RemoteRuntime("idle"))
        show()
        compose.mainClock.advanceTimeBy(1000)
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(6)
        compose.mainClock.autoAdvance = false
        val axis = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        val start = axis.value()
        scrolls.requestAbsoluteBottomAfter(state.owner!!, "sent")
        change(state.copy(messageGroups = old + sent), 96)
        val mid = axis.value()
        change(state, 1200)
        org.junit.Assert.assertTrue("scroll $start -> $mid -> ${axis.value()}", start < mid && mid < axis.value())
        assertEquals(null, scrolls.request.value)
        compose.onNodeWithText("Message sent", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun regenerateFadesWhileScrollingToTheSelectedQuestionThenReleasesTheOldPath() {
        val rows = (1..18).flatMap { history("prompt-$it") }
        val question = rows[11].stub
        val old = ChatMessage(id = "answer", participant = Participant.MODEL, text = "Old reply",
            parentId = question.id)
        every { vm.observeMessage(any(), old.id) } returns flowOf(old)
        every { vm.cachedMessage(any(), old.id) } returns old
        val visible = rows.take(12) + RemoteMessageGroup(old, emptyList()) + rows.drop(12)
        state = state.copy(session = RemoteSession("parent", "Task", "", 0), draftSessionId = null,
            hydrationEnabled = true, messageGroups = visible, runtime = RemoteRuntime("idle"))
        show()
        compose.mainClock.advanceTimeBy(1000)
        compose.mainClock.autoAdvance = false
        val axis = compose.onNode(hasScrollToIndexAction()).fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange]
        val start = axis.value()
        val request = requireNotNull(replacements.begin(state.owner!!, old.id, targetUserMessageId = question.id))
        change(state, 96)
        val mid = axis.value()
        assertEquals(false, replacements.request.value?.fadeFinished)
        change(state, 1000)
        val settled = requireNotNull(replacements.request.value)
        assertEquals(true, settled.fadeFinished)
        assertEquals(true, settled.scrollSucceeded)
        org.junit.Assert.assertTrue("scroll $start -> $mid -> ${axis.value()}", start > mid && mid > axis.value())
        replacements.markCommitted(request.id)
        change(state.copy(messageGroups = rows.take(12)), 240)
        assertEquals(null, replacements.request.value)
        compose.onNodeWithText("Message prompt-12", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun provisionalGrantAndRapidSiblingSwitchUseOneContinuousCover() {
        val ring = SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)
        val caps = RemoteCapabilities(history = true, live = true)
        val opened = mutableListOf<String?>()
        every { feedback.confirm() } answers { opened.add(state.session?.id); Unit }
        val rootRows = history("root")
        val firstRows = history("first")
        val lastRows = history("last")
        fun session(id: String, parent: RemoteSession? = null) =
            RemoteSession(id, id, "", 0, parentId = parent?.id, returnTo = parent)
        fun grant(session: RemoteSession) = session.copy(
            access = RemoteSessionAccess("scope", "canonical-" + session.id, "access", caps))
        val parent = grant(session("parent"))
        val first = session("one", parent)
        val last = session("two", parent)
        fun screen(source: RemoteSource): RemoteState {
            val adapter = RemoteAdapter(source.id, source.family, source.origin, "connected",
                nativeScopeId = "scope", capabilities = caps)
            return state.copy(devices = state.devices.map { it.copy(adapters = listOf(adapter), multiAdapter = true) },
                adapterSelections = mapOf("device" to adapter.id), session = parent, draftSessionId = null,
                messageGroups = rootRows, hydrationEnabled = true, runtime = RemoteRuntime("idle"))
        }
        state = screen(RemoteSource.AGORA)
        show()
        compose.mainClock.advanceTimeBy(1000)
        compose.mainClock.autoAdvance = false
        // The view is shared even on sources that typically return only root sessions.
        for (source in RemoteSource.entries) {
            val root = screen(source)
            change(root, 900)
            val cover = compose.onNode(ring)
            cover.assertDoesNotExist()
            compose.onNodeWithText("Message root", useUnmergedTree = true).assertIsDisplayed()
            opened.clear()
            change(root.copy(session = first, loading = true, hydrationEnabled = false,
                runtime = null, messageGroups = emptyList()), 80)
            val identity = cover.assertWidthIsEqualTo(48.dp).fetchSemanticsNode().id
            compose.onNodeWithText("Message root", useUnmergedTree = true).assertExists()
            change(root.copy(session = grant(first), messageGroups = firstRows), 48)
            assertEquals(source.id, identity, cover.fetchSemanticsNode().id)
            compose.onNodeWithText("Message first", useUnmergedTree = true).assertDoesNotExist()
            change(root.copy(session = grant(last), messageGroups = lastRows), 128)
            assertEquals(source.id, identity, cover.fetchSemanticsNode().id)
            compose.onNodeWithText("Message last", useUnmergedTree = true).assertExists()
            change(state, 650)
            cover.assertDoesNotExist()
            compose.onNodeWithText("Message last", useUnmergedTree = true).assertIsDisplayed()
            change(root, 80)
            cover.assertExists()
            change(root, 850)
            cover.assertDoesNotExist()
            compose.onNodeWithText("Message root", useUnmergedTree = true).assertIsDisplayed()
            assertEquals(source.id, listOf("two", "parent"), opened)
        }
    }
}
