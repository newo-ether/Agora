package com.newoether.agora.ui.remote

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.Participant
import com.newoether.agora.remote.*
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        val owner = requireNotNull(state.owner)
        val pending = RemoteAttempt("client", "Message sent", RemoteDelivery.ACCEPTED)
        state = state.copy(drafts = mapOf(owner to pending.text))
        show()
        compose.mainClock.advanceTimeBy(1000)
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(6)
        compose.mainClock.autoAdvance = false
        val axis = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        val start = axis.value()
        change(state.copy(attempts = mapOf(owner to pending)), 32)
        fun composerText() = compose.onNode(hasSetTextAction()).fetchSemanticsNode()
            .config[SemanticsProperties.EditableText].text
        assertEquals(pending.text, composerText())
        scrolls.requestAbsoluteBottomAfter(owner, "sent")
        change(state.copy(messageGroups = old + sent, drafts = emptyMap(),
            attempts = mapOf(owner to pending.copy(delivery = RemoteDelivery.DELIVERED))), 96)
        assertEquals("", composerText())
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

    @Test fun nonemptyDraftKeepsSendEnabledWhileResubscribing() {
        state = state.copy(draftSessionId = null, hydrationEnabled = true, messageGroups = history("earlier"),
            runtime = RemoteRuntime("active", activeTurnId = "working"))
        show()
        compose.mainClock.advanceTimeBy(1000)
        compose.mainClock.autoAdvance = false
        change(state.copy(runtime = null, hydrationEnabled = false, resuming = state.pauseControls()), 32)
        compose.onNodeWithContentDescription(text(R.string.action)).assertIsEnabled().performClick()
        io.mockk.verify(exactly = 1) { vm.send(state.owner, null) }
    }

    @Test fun stopRemainsActionableWhileWaitingForTheResumedSubscription() {
        state = state.copy(draftSessionId = null, hydrationEnabled = true, messageGroups = history("earlier"),
            runtime = RemoteRuntime("active", activeTurnId = "working"), drafts = emptyMap())
        val turn = requireNotNull(state.runningTurn)
        show()
        compose.mainClock.advanceTimeBy(1000)
        compose.mainClock.autoAdvance = false
        change(state.copy(runtime = null, hydrationEnabled = false, resuming = state.pauseControls()), 500)
        compose.onNodeWithContentDescription(text(R.string.action)).assertIsEnabled().performClick()
        io.mockk.verify(exactly = 1) { vm.stop(turn) }
        io.mockk.verify(exactly = 0) { vm.send(any(), any()) }
    }

    @Test fun queueReleasesBusyAndRestoresStopBeforeAnyNativeUserMessage() {
        val owner = requireNotNull(state.owner)
        val pending = RemoteAttempt("client", "First input", RemoteDelivery.ACCEPTED)
        state = state.copy(draftSessionId = null, hydrationEnabled = true, messageGroups = history("earlier"),
            runtime = RemoteRuntime("active", activeTurnId = "working"),
            drafts = mapOf(owner to pending.text), attempts = mapOf(owner to pending))
        show()
        compose.mainClock.advanceTimeBy(1000)
        fun inputText() = compose.onNode(hasSetTextAction()).fetchSemanticsNode()
            .config[SemanticsProperties.EditableText].text
        assertEquals(pending.text, inputText())
        compose.mainClock.autoAdvance = false
        val queued = RemoteQueuedMessage("queued", pending.clientId, pending.text)
        change(state.copy(queued = listOf(queued), drafts = emptyMap(),
            attempts = mapOf(owner to pending.copy(delivery = RemoteDelivery.QUEUED))), 96)
        assertEquals("", inputText())
        change(state, 600)
        compose.onNodeWithText(pending.text).assertIsDisplayed()
        compose.onNodeWithContentDescription(text(R.string.action)).assertIsEnabled().performClick()
        io.mockk.verify(exactly = 1) { vm.stop(state.runningTurn) }
        io.mockk.verify(exactly = 0) { vm.send(any(), any()) }
        // Later projection of the queued input is allowed to scroll, but never to clear again.
        compose.onNode(hasSetTextAction()).performTextInput(pending.text)
        change(state.copy(queued = emptyList(),
            attempts = mapOf(owner to pending.copy(delivery = RemoteDelivery.DELIVERED))), 600)
        assertEquals(pending.text, inputText())
    }

    @Test fun onlyTheWithdrawableDesktopQueueRowHasTheOrdinaryRemoveButton() {
        val caps = RemoteCapabilities(history = true, live = true, activeSend = "native-steer", stop = true)
        val adapter = RemoteAdapter("agora-desktop", "agora", "desktop", "connected",
            nativeScopeId = "scope", capabilities = caps)
        val session = RemoteSession("root", "Task", "", 0,
            access = RemoteSessionAccess("scope", "root", "binding", caps))
        val pending = RemoteQueuedMessage("one", "c1", "Queued first", removable = true)
        val legacy = RemoteQueuedMessage("two", "c2", "Queued second")
        state = state.copy(devices = state.devices.map { it.copy(adapters = listOf(adapter), multiAdapter = true) },
            adapterSelections = mapOf("device" to adapter.id), session = session, draftSessionId = null,
            hydrationEnabled = true, queued = listOf(pending, legacy), runtime = RemoteRuntime("active", "turn"))
        val owner = requireNotNull(state.accessOwner)
        show()
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithContentDescription(text(R.string.remove)).assertIsEnabled().performClick()
        io.mockk.verify(exactly = 1) { vm.removeQueued(owner, "one") }
        io.mockk.verify(exactly = 0) { vm.stop(any()) }
        change(state.copy(queued = listOf(legacy)), 400)
        compose.onNodeWithContentDescription(text(R.string.remove)).assertDoesNotExist()
    }

    @Test fun agoraQueueAnimatesFromTheComposerAndDoesNotCrossOwners() {
        val source = RemoteSource.AGORA
        val caps = RemoteCapabilities(history = true, live = true, idleSend = true)
        val adapter = RemoteAdapter(source.id, source.family, source.origin, "connected",
            nativeScopeId = "scope", capabilities = caps)
        val parent = RemoteSession("root", "Task", "", 0,
            access = RemoteSessionAccess("scope", "root", "binding", caps))
        val first = RemoteQueuedMessage("one", "c1", "Queued first", attachmentCount = 3)
        val second = RemoteQueuedMessage("two", "c2", "Queued second")
        state = state.copy(devices = state.devices.map { it.copy(adapters = listOf(adapter), multiAdapter = true) },
            adapterSelections = mapOf("device" to adapter.id), session = parent, draftSessionId = null,
            hydrationEnabled = true, runtime = RemoteRuntime("active", activeTurnId = "working"),
            messageGroups = history("question"))
        show()
        compose.mainClock.advanceTimeBy(1000)
        compose.mainClock.autoAdvance = false
        fun fieldTop() = compose.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot.top
        fun height(row: RemoteQueuedMessage) = compose.onNode(hasScrollAction() and hasAnyDescendant(hasText(row.text)))
            .fetchSemanticsNode().boundsInRoot.height
        val top = fieldTop()
        change(state.copy(queued = listOf(first)), 96)
        assertTrue(height(first) in 1f..43f)
        assertEquals(top, fieldTop(), 1f)
        change(state, 320)
        assertEquals(44f, height(first), 1f)
        val row = compose.onNodeWithText(first.text)
        val identity = row.fetchSemanticsNode().id
        compose.onNodeWithText("3").assertIsDisplayed()
        // A metadata correction with the same ID must not restart the transition.
        change(state.copy(queued = listOf(first.copy(attachmentCount = 2))), 48)
        assertEquals(identity, row.fetchSemanticsNode().id)
        compose.onNodeWithText("2").assertIsDisplayed()
        change(state.copy(queued = listOf(first, second)), 96)
        assertTrue(height(second) in 45f..87f)
        assertEquals(top, fieldTop(), 1f)
        change(state, 320)
        assertEquals(88f, height(second), 1f)
        assertEquals(top, fieldTop(), 1f)
        change(state.copy(queued = listOf(second)), 96)
        assertTrue(height(second) in 45f..87f)
        assertEquals(top, fieldTop(), 1f)
        change(state, 320)
        assertEquals(44f, height(second), 1f)
        row.assertDoesNotExist()
        change(state.copy(queued = emptyList()), 64)
        assertTrue(height(second) in 1f..43f)
        assertEquals(top, fieldTop(), 1f)
        change(state, 320)
        compose.onNodeWithText(second.text).assertDoesNotExist()
        assertEquals(top, fieldTop(), 1f)
        change(state.copy(queued = listOf(first)), 300)
        change(state.copy(session = parent.copy(id = "child", parentId = parent.id, returnTo = parent,
            access = RemoteSessionAccess("scope", "child", "other", caps)), queued = emptyList()), 32)
        row.assertDoesNotExist()
    }

    @Test fun desktopUserArrowCoversEvenAnImmediateNativeReply() {
        val source = RemoteSource.AGORA
        val caps = RemoteCapabilities(history = true, live = true, controls = RemoteControls(messageActions = true))
        val adapter = RemoteAdapter(source.id, source.family, source.origin, "connected",
            nativeScopeId = "scope", capabilities = caps)
        val session = RemoteSession("root", "Chat", "", 0,
            access = RemoteSessionAccess("scope", "canonical", "binding", caps))
        fun input(id: String, index: Int): RemoteMessageGroup {
            val row = history(id).single().stub
            val grant = RemoteMessageActions(id, "rev-$id", edit = true, branchCount = 2, branchIndex = index)
            return RemoteMessageGroup(row, listOf(RemoteMessageNode(id, id, null, "user", 1, "rev-$id",
                row.text.length, nativeId = id, actions = grant)))
        }
        val old = input("old", 0)
        val next = input("selected", 1)
        val prefix = history("earlier")
        val suffix = (1..18).flatMap { history("later-$it") }
        state = state.copy(devices = state.devices.map { it.copy(adapters = listOf(adapter), multiAdapter = true) },
            adapterSelections = mapOf("device" to adapter.id), session = session, draftSessionId = null,
            hydrationEnabled = true, runtime = RemoteRuntime("idle"), messageGroups = prefix + old, nodes = old.nodes)
        val client = mockk<FiloClient>()
        val scope = MainScope()
        val controls = RemoteControl(scope, vmState, { client }, { _, _ -> true }, { false }, { 1L }, { null })
        val grant = requireNotNull(old.actionGrant())
        coEvery { client.messageAction("root", grant, "next", null) } returns
            RemoteMessageActionReceipt(true, targetMessageId = "selected")
        every { vm.messageAction(state.accessOwner!!, "old", grant, "next", null, any()) } answers {
            controls.messageAction(firstArg(), secondArg(), thirdArg(), arg(3), null, refresh = {
                vmState.value = vmState.value.copy(messageGroups = prefix + next + suffix, nodes = next.nodes)
            }, open = { error("Unexpected navigation") }, done = arg(5))
        }
        try {
            show(withNavigation = true, switches = controls.branches)
            compose.mainClock.advanceTimeBy(1000)
            compose.mainClock.autoAdvance = false
            val cover = compose.onNode(SemanticsMatcher.expectValue(
                SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate))
            cover.assertDoesNotExist()
            compose.onNode(hasAnySibling(hasText("1 / 2")) and hasClickAction() and isEnabled()).performClick()
            compose.mainClock.advanceTimeBy(128)
            val identity = cover.assertIsDisplayed().assertWidthIsEqualTo(48.dp).fetchSemanticsNode().id
            coVerify(exactly = 0) { client.messageAction(any(), any(), any(), any()) }
            compose.mainClock.advanceTimeBy(176)
            assertEquals(identity, cover.fetchSemanticsNode().id)
            coVerify(exactly = 1) { client.messageAction("root", grant, "next", null) }
            compose.mainClock.advanceTimeBy(900)
            cover.assertDoesNotExist()
            compose.onNodeWithText("2 / 2").assertIsDisplayed()
            val top = compose.onNodeWithText("Message selected", useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
            assertTrue("User branch top: $top", top in 140f..200f)
            assertEquals(null, controls.branches.request.value)
        } finally { scope.cancel() }
    }

    @Test fun agoraChildShowsTerminalActionsAndSwitchesSiblingsUnderOneCover() =
        checkSiblingCover(childSession = true)

    @Test fun desktopPreviousWaitsForTheBodyAndReturnsToTheQuestionWithoutAReceiptAnchor() =
        checkSiblingCover(childSession = false)

    private fun checkSiblingCover(childSession: Boolean) {
        val direction = if (childSession) "next" else "previous"
        val index = if (childSession) 0 else 1
        val source = RemoteSource.AGORA
        val caps = RemoteCapabilities(history = true, live = true, idleSend = true,
            controls = RemoteControls(messageActions = true))
        val adapter = RemoteAdapter(source.id, source.family, source.origin, "connected",
            nativeScopeId = "scope", capabilities = caps)
        val parent = RemoteSession("root", "Task", "", 0)
        val child = RemoteSession("child", "Agent", "", 0, parentId = parent.id, returnTo = parent,
            access = RemoteSessionAccess("scope", "canonical", "binding", caps))
        val question = history("prefix") + history("question")
        fun answer(id: String, index: Int): RemoteMessageGroup {
            val grant = RemoteMessageActions(id, "rev-$id", regenerate = true, fork = true,
                delete = true, branchCount = 2, branchIndex = index)
            val row = ChatMessage(id = id, text = "Reply $id", participant = Participant.MODEL,
                parentId = "question", runId = id)
            every { vm.observeMessage(any(), id) } returns flowOf(row)
            every { vm.cachedMessage(any(), id) } returns row
            return RemoteMessageGroup(row, listOf(RemoteMessageNode(id, id, null, "assistant", 2, "rev-$id",
                row.text.length, nativeId = id, actions = grant)))
        }
        val old = answer("first", index)
        val loaded = answer("second", 1 - index)
        val sibling = loaded.copy(stub = loaded.stub.copy(text = ""))
        val payload = MutableStateFlow<ChatMessage?>(null)
        every { vm.observeMessage(any(), "second") } returns payload
        every { vm.cachedMessage(any(), "second") } answers { payload.value }
        val descendants = (1..18).flatMap { history("descendant-$it") }
        state = state.copy(devices = state.devices.map { it.copy(adapters = listOf(adapter), multiAdapter = true) },
            adapterSelections = mapOf("device" to adapter.id), draftSessionId = null,
            session = if (childSession) child else parent.copy(access = child.access),
            hydrationEnabled = true, runtime = RemoteRuntime("idle"), messageGroups = question + old, nodes = old.nodes)
        val access = requireNotNull(state.accessOwner)
        val actions = mutableListOf<String>()
        every { vm.messageAction(access, "first", old.actionGrant()!!, any(), null, any()) } answers {
            val action = arg<String>(3)
            actions += action
            if (action == direction) branches.begin(state.owner!!)
            true
        }
        show()
        compose.mainClock.advanceTimeBy(1000)
        val fork = compose.onNodeWithContentDescription(text(R.string.conversation_fork_from_here))
        fork.assertIsDisplayed().assertIsEnabled()
        // The icon immediately before fork in the shared action bar is regenerate.
        val buttons = fork.onParent().onChildren().filter(hasClickAction())
        val forkIndex = buttons.fetchSemanticsNodes().indexOfFirst { it.id == fork.fetchSemanticsNode().id }
        buttons[forkIndex - 1].performClick()
        assertEquals(listOf("regenerate"), actions)
        compose.mainClock.autoAdvance = false
        val ring = SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)
        val cover = compose.onNode(ring)
        cover.assertDoesNotExist()
        compose.onNode(hasAnySibling(hasText("${index + 1} / 2")) and hasClickAction() and isEnabled()).performClick()
        assertEquals(listOf("regenerate", direction), actions)
        val request = requireNotNull(branches.request.value)
        change(state, 80)
        val identity = cover.assertWidthIsEqualTo(48.dp).fetchSemanticsNode().id
        runBlocking {
            val opaque = async(start = CoroutineStart.UNDISPATCHED) { branches.awaitCover(request.id) }
            assertEquals(false, opaque.isCompleted)
            change(state, 240)
            assertEquals(true, opaque.await())
        }
        assertEquals(identity, cover.fetchSemanticsNode().id)
        val next = state.copy(messageGroups = question + sibling + descendants, nodes = sibling.nodes)
        branches.expect(request.id, "second".takeIf { childSession })
        runBlocking {
            branches.awaitSelection(MutableStateFlow(next), request, state, "first", old.actionGrant()!!, direction)
        }
        assertEquals("second", branches.request.value?.targetMessageId)
        // A measured skeleton must not release the cover while the payload is in flight.
        change(next, 560)
        assertEquals(identity, cover.fetchSemanticsNode().id)
        payload.value = loaded.stub
        change(state, 820)
        cover.assertDoesNotExist()
        assertEquals(null, branches.request.value)
        compose.onNodeWithText("${2 - index} / 2").assertIsDisplayed()
        val questionTop = compose.onNodeWithText("Message question", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        assertTrue("Question top: $questionTop", questionTop in 140f..200f)
        compose.onNodeWithText("Reply second", useUnmergedTree = true).assertIsDisplayed()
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
