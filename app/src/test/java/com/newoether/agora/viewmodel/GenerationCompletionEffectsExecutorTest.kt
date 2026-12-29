package com.newoether.agora.viewmodel

import com.newoether.agora.model.MessageStatus
import java.io.Closeable
import org.junit.Assert.assertEquals
import org.junit.Test

class GenerationCompletionEffectsExecutorTest {
    @Test
    fun `headless success preserves cleanup and background notification order`() {
        val events = mutableListOf<String>()
        val executor = executor(events, appInForeground = false)

        executor.execute(
            request(foregroundLease = Closeable { events += "release:model" }),
            callbacks(events, hasQueuedSends = { events += "queue"; false }),
        )

        assertEquals(
            listOf(
                "index:model:answer",
                "clear",
                "loading:false",
                "release:model",
                "queue",
                "foreground",
                "notify:conversation:SUCCESS:answer",
            ),
            events,
        )
    }

    @Test
    fun `foreground policy covers visibility errors compact and pending guidance`() {
        val events = mutableListOf<String>()
        val executor = executor(events, appInForeground = true)
        val callbacks = callbacks(events)
        listOf(
            request(conversationVisible = true),
            request(MessageStatus.ERROR, "Error: visible", conversationVisible = true),
            request(conversationVisible = false),
            request(MessageStatus.ERROR, "Error: provider detail", conversationVisible = false),
            request(isContextCompact = true, conversationVisible = false),
            request(
                MessageStatus.ERROR,
                "Error: compact detail",
                isContextCompact = true,
                conversationVisible = false,
            ),
            request(conversationVisible = false, hasPendingContinuation = true),
        ).forEach { executor.execute(it, callbacks) }
        executor.execute(
            request(conversationVisible = false),
            callbacks(events, hasQueuedSends = { true }),
        )

        assertEquals(
            listOf(
                "notify:conversation:SUCCESS:answer",
                "notify:conversation:ERROR:Error: provider detail",
                "notify:conversation:ERROR:Error: compact detail",
            ),
            events.filter { it.startsWith("notify:") },
        )
        assertEquals(0, events.count { it == "foreground" })
    }

    @Test
    fun `index failure cannot prevent terminal cleanup`() {
        val events = mutableListOf<String>()
        val executor = executor(events, appInForeground = false)
        val callbacks = GenerationCompletionEffectsCallbacks(
            onMessagePersisted = { _, _ ->
                events += "index"
                throw IllegalStateException("index failure")
            },
            onStreamClear = { events += "clear" },
            onLoadingChange = { events += "loading:$it" },
            hasQueuedSends = { events += "queue"; true },
        )

        executor.execute(
            request(foregroundLease = Closeable { events += "release:model" }, conversationVisible = false),
            callbacks,
        )

        assertEquals(listOf("index", "clear", "loading:false", "release:model", "queue"), events)
    }

    @Test
    fun `voice call drops the finished reply notification but keeps failures`() {
        val events = mutableListOf<String>()
        val executor = executor(events, appInForeground = false, voiceCallActive = true)

        executor.execute(request(conversationVisible = false), callbacks(events))
        executor.execute(
            request(
                status = MessageStatus.ERROR,
                notificationText = "Error: detail",
                conversationVisible = false,
            ),
            callbacks(events),
        )

        assertEquals(
            listOf("notify:conversation:ERROR:Error: detail"),
            events.filter { it.startsWith("notify:") },
        )
    }

    private fun executor(
        events: MutableList<String>,
        appInForeground: Boolean,
        voiceCallActive: Boolean = false,
    ) = GenerationCompletionEffectsExecutor(
        isAppInForeground = { events += "foreground"; appInForeground },
        notify = { text, conversationId, status ->
            events += "notify:$conversationId:$status:$text"
        },
        isVoiceCallActive = { voiceCallActive },
    )

    private fun request(
        status: MessageStatus = MessageStatus.SUCCESS,
        notificationText: String = "answer",
        foregroundLease: Closeable = Closeable {},
        isContextCompact: Boolean = false,
        conversationVisible: Boolean? = null,
        hasPendingContinuation: Boolean = false,
    ) = GenerationCompletionEffectsRequest(
        terminalPersisted = true,
        status = status,
        text = "answer",
        notificationText = notificationText,
        conversationId = "conversation",
        modelMessageId = "model",
        foregroundLease = foregroundLease,
        isContextCompact = isContextCompact,
        conversationVisible = conversationVisible,
        hasPendingContinuation = hasPendingContinuation,
    )

    private fun callbacks(
        events: MutableList<String>,
        hasQueuedSends: () -> Boolean = { false },
    ) = GenerationCompletionEffectsCallbacks(
        onMessagePersisted = { id, text -> events += "index:$id:$text" },
        onStreamClear = { events += "clear" },
        onLoadingChange = { events += "loading:$it" },
        hasQueuedSends = hasQueuedSends,
    )

    @Test fun failingStreamCleanupStillReleasesForegroundOwnershipAndPropagatesTheFailure() {
        val events = mutableListOf<String>()
        val failure = IllegalStateException("view gone")
        val result = runCatching {
            executor(events, appInForeground = false).execute(
                request(foregroundLease = Closeable { events += "release:model" }),
                callbacks(events).copy(onStreamClear = { throw failure }),
            )
        }
        assertEquals(failure, result.exceptionOrNull())
        assertEquals(listOf("index:model:answer", "release:model"), events)
    }
}
