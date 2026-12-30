package com.newoether.agora.viewmodel

import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.CitationPolicy
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.toMessageSegment
import com.newoether.agora.model.MessageSource
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.ModelConstants
import com.newoether.agora.model.Participant
import com.newoether.agora.speech.StreamingTtsChunker
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

class VoiceChatSpeechQueueTest {

    private fun answer(
        id: String,
        text: String,
        status: MessageStatus = MessageStatus.SUCCESS,
    ) = ChatMessage(id = id, text = text, participant = Participant.MODEL, status = status)

    private fun userRow(id: String, text: String) =
        ChatMessage(id = id, text = text, participant = Participant.USER, status = MessageStatus.SUCCESS)

    /** A subagent receipt carries prose but is never the main model's own answer. */
    private fun receipt(id: String, text: String) = ChatMessage(
        id = id,
        text = text,
        participant = Participant.MODEL,
        status = MessageStatus.SUCCESS,
        source = MessageSource(
            MessageSource.Kind.SUBAGENT,
            subagentResults = mapOf("child-1" to "result-1"),
            subagentResult = MessageSource.SubagentResult("子代理", "completed"),
        ),
    )

    private fun queue() = VoiceChatSpeechQueue(StreamingTtsChunker())

    private fun VoiceChatSpeechQueue.Update.spoken() = chunks.joinToString(" ")

    private val sourceUrl = "https://sre.google/" + "long-path/".repeat(20)
    private val citation = requireNotNull(
        CitationPolicy.create(provider = "openai", kind = "url", title = "Site Reliability", url = sourceUrl),
    ).toMessageSegment()

    @Test
    fun citationsDoNotFlushEveryDeltaOrSpeakSourceLabels() {
        val speech = queue()
        speech.beginSession(emptyList())
        val first = "这是第一句完整的回答。"
        val second = "他们从设计之初就假定，自己的系统一定会坏。"
        val third = "再看看[普通链接]($sourceUrl)的内容。"
        val note = ":contentReference[oaicite:3]{index=3}([sre.google]($sourceUrl))"
        val full = first + note + second + "\n\n" + third
        val chunks = mutableListOf<String>()
        for (length in first.length..full.length) {
            val text = full.take(length)
            val row = answer("m", text, MessageStatus.THINKING).copy(
                segments = buildLiveSegments(listOf(citation), text, ""),
            )
            chunks += speech.onUpdate(listOf(row), loading = true, idle = true).chunks
        }
        val done = answer("m", full).copy(segments = listOf(citation))
        chunks += speech.onUpdate(listOf(done), loading = false, idle = true).chunks
        assertEquals(listOf(first, second, "再看看普通链接的内容。"), chunks)
    }

    @Test
    fun delayedSourcesNeverSpeakDomainsOrSkipFollowingParagraphs() {
        val paragraphs = listOf(
            "极限分甚至是 DeepSeek 更高，76.23 对 68.60。",
            "但换到 Artificial Analysis 综合智能指数，还差整整 18 分。",
            "有意思的是，DeepSeek 自己在官方模型卡里都明确承认。",
            "所以说它在特定推理榜单上追平 Opus 5.5，有数据依据。",
        )
        val hosts = listOf("news.mydrivers.com", "artificialanalysis.ai", "huggingface.co")
        val citations = hosts.map {
            requireNotNull(CitationPolicy.create(provider = "openai", kind = "url", url = "https://$it/report"))
                .toMessageSegment()
        }
        val full = paragraphs.mapIndexed { i, body ->
            val host = hosts.getOrNull(i)
            if (host == null) body else "$body ([$host](https://$host/report))"
        }.joinToString("\n\n")
        for (step in listOf(1, 7, full.length)) {
            val speech = queue()
            speech.beginSession(emptyList())
            val chunks = mutableListOf<String>()
            for (length in step..full.length step step) {
                val text = full.take(length)
                chunks += speech.onUpdate(listOf(answer("m", text, MessageStatus.THINKING)), true, true).chunks
            }
            assertEquals("stream step=$step", paragraphs.take(3).joinToString(""),
                chunks.joinToString("").take(paragraphs.take(3).sumOf { it.length }))
            chunks += speech.onUpdate(listOf(answer("m", full).copy(segments = citations)), false, true).chunks
            assertEquals("final step=$step", paragraphs.joinToString(""), chunks.joinToString(""))
        }
    }

    @Test
    fun lateNamedCitationDoesNotMoveSpeechPastTheFollowingSentence() {
        val speech = queue()
        speech.beginSession(emptyList())
        val first = "前面是完整的描述。"
        val next = "但换到另一个指标，情况就不一样了。"
        val raw = "$first([Site Reliability]($sourceUrl))\n\n$next"
        val before = speech.onUpdate(listOf(answer("m", raw, MessageStatus.THINKING)), true, true)
        val after = speech.onUpdate(listOf(answer("m", raw).copy(segments = listOf(citation))), false, true)
        assertEquals(first + next, (before.chunks + after.chunks).joinToString(""))
    }

    @Test
    fun annotationArrivingMidParagraphDoesNotEatItsFirstWords() {
        val speech = queue()
        speech.beginSession(emptyList())
        val first = "这是第一段完整的回答。"
        val next = "但换到另一个指标，情况就不一样了。"
        val prefix = "$first ([sre.google]($sourceUrl))\n\n"
        val live = answer("m", prefix + next.take(4), MessageStatus.THINKING)
        val before = speech.onUpdate(listOf(live), true, true)
        val done = answer("m", prefix + next).copy(segments = listOf(citation))
        val after = speech.onUpdate(listOf(done), false, false)
        assertEquals(next, after.chunks.joinToString(""))
        assertEquals(listOf(first), before.chunks)
    }

    @Test
    fun sourceOnlyReplyDoesNotFlushAnEarlierIncompleteLabel() {
        val speech = queue()
        speech.beginSession(emptyList())
        val live = answer("m", "([sre.google]", MessageStatus.THINKING)
        assertTrue(speech.onUpdate(listOf(live), true, true).chunks.isEmpty())
        val done = answer("m", "([sre.google]($sourceUrl))").copy(segments = listOf(citation))
        assertTrue(speech.onUpdate(listOf(done), false, true).chunks.isEmpty())
    }

    @Test
    fun splitNestedTargetsAndAdjacentSourcesKeepTheFollowingText() {
        val speech = queue()
        speech.beginSession(emptyList())
        val body = "前面有一段回答。"
        val notes = "([www.sre.google](https://sre.google/topic_(A)))" +
            "([huggingface.co](https://huggingface.co/model))"
        val tail = "所以说这里紧接的是正文。"
        val full = body + notes + tail
        val chunks = full.indices.flatMap { i ->
            val row = answer("m", full.take(i + 1), MessageStatus.THINKING)
            speech.onUpdate(listOf(row), true, true).chunks
        }
        assertEquals(listOf(body, tail), chunks)
        assertTrue(speech.onUpdate(listOf(answer("m", full)), false, true).chunks.isEmpty())
    }

    @Test
    fun ordinaryParenthesizedLabelIsRestoredWhenTheReplySettlesWithoutMetadata() {
        val speech = queue()
        speech.beginSession(emptyList())
        val full = "你可以查看([操作手册]($sourceUrl))了解详情。"
        val live = speech.onUpdate(listOf(answer("m", full, MessageStatus.THINKING)), true, true)
        val done = speech.onUpdate(listOf(answer("m", full)), false, true)
        assertEquals("你可以查看(操作手册)了解详情。", (live.chunks + done.chunks).joinToString(""))
    }

    @Test
    fun lateInlineSourceBeforeSentenceBoundaryKeepsOnlyTheProse() {
        val speech = queue()
        speech.beginSession(emptyList())
        val prefix = "说明一下。([Site Reliability]($sourceUrl))然后"
        val before = speech.onUpdate(listOf(answer("m", prefix, MessageStatus.THINKING)), true, true)
        val done = answer("m", prefix + "是正文。").copy(segments = listOf(citation))
        val after = speech.onUpdate(listOf(done), false, false)
        assertEquals("说明一下。然后是正文。", (before.chunks + after.chunks).joinToString(""))
    }

    @Test
    fun inlineDescriptionStreamsPastItsTitleAndLateMetadataCannotSkipWords() {
        val speech = queue()
        speech.beginSession(emptyList())
        val start = "这里是第一段。([操作手册]($sourceUrl))第二段应该完整出现。"
        val last = "第三段也要完整出现。"
        val chunks = start.indices.flatMap { i ->
            speech.onUpdate(listOf(answer("m", start.take(i + 1), MessageStatus.THINKING)), true, true).chunks
        }
        assertEquals("这里是第一段。(操作手册)第二段应该完整出现。", chunks.joinToString(""))
        val done = answer("m", start + last).copy(segments = listOf(citation))
        assertEquals(last, speech.onUpdate(listOf(done), false, false).chunks.joinToString(""))
    }

    @Test
    fun stoppingInsideTheSourceTargetKeepsTheProseOnly() {
        val speech = queue()
        speech.beginSession(emptyList())
        val stopped = answer("m", "停在这里。([sre.google](https://sre.google/report", MessageStatus.STOPPED)
        assertEquals(listOf("停在这里。"), speech.onUpdate(listOf(stopped), false, true).chunks)
    }

    @Test
    fun onlyRealToolOrThoughtBoundariesFlushAnUnpunctuatedAnswer() {
        val prose = MessageSegment("answer", "这句话还没有标点")
        val row = answer("m", prose.content, MessageStatus.THINKING)
        assertFalse(speakableTailClosed(row.copy(segments = listOf(citation))))
        for (type in listOf("thought", "tool")) {
            val boundary = MessageSegment(type, "private")
            assertTrue(speakableTailClosed(row.copy(segments = listOf(prose, boundary, citation))))
            assertFalse(speakableTailClosed(row.copy(segments = listOf(boundary, prose, citation))))
        }
    }

    @Test
    fun citationMarkersCrossingHardLimitsNeverConsumeProse() {
        val marker = ":contentReference[oaicite:1]{index=1}"
        for (limit in 12..28) {
            val chunks = StreamingTtsChunker(firstChunkSoftMaxChars = limit, maxChunkChars = limit)
            val before = "前".repeat(11)
            val after = "后".repeat(22)
            val text = before + marker + after + "。"
            val spoken = (1..text.length).flatMap { chunks.onMarkdownUpdate(text.take(it)) } + chunks.flush()
            assertEquals("limit=$limit", before + after + "。", spoken.joinToString(""))
        }
    }

    @Test
    fun insertedUserAndToolRowsNeitherSpeakNorResetTheChunker() {
        val speech = queue()
        speech.beginTurn(lastAssistantId = null)
        val reply = answer("m1", "第一条回复在这里。", MessageStatus.THINKING)
        assertTrue(speech.onUpdate(listOf(reply), loading = true, idle = true).spoken().isNotEmpty())

        val withInsertions = listOf(
            reply,
            userRow("task-prompt", "定时任务提示"),
            ChatMessage(id = "tool_round1", text = "", participant = Participant.MODEL),
            ChatMessage(id = "result_round1", text = "工具输出内容", participant = Participant.USER),
        )
        val inert = speech.onUpdate(withInsertions, loading = true, idle = false)
        assertEquals(emptyList<String>(), inert.chunks)
        assertFalse(inert.finishInput)

        val grown = withInsertions.map {
            if (it.id == "m1") it.copy(text = "第一条回复在这里。第二条接上来了。") else it
        }
        val next = speech.onUpdate(grown, loading = true, idle = false)
        assertEquals("第二条接上来了。", next.spoken())
    }

    @Test
    fun readsTheNextAnswerOfTheSameRunWithoutUserInput() {
        val speech = queue()
        speech.beginSession(emptyList())
        val first = answer("m1", "第一条回复在这里。")
        val firstPass = speech.onUpdate(listOf(first), loading = true, idle = true)
        assertTrue(firstPass.spoken().isNotEmpty())
        assertFalse(firstPass.finishInput)

        // Still generating: the next row continues the open stream even on a busy line.
        val second = answer("m2", "第二条回复在这里。")
        val secondPass = speech.onUpdate(listOf(first, userRow("subagent", "子代理完成"), second), loading = true, idle = false)
        assertEquals("第二条回复在这里。", secondPass.spoken())
        assertFalse(secondPass.finishInput)

        val ended = speech.onUpdate(listOf(first, userRow("subagent", "子代理完成"), second), loading = false, idle = false)
        assertTrue(ended.finishInput)
        assertTrue(ended.cleanlyFinished)
    }

    @Test
    fun readsABackgroundAnswerOnlyOnceTheLineIsIdle() {
        val speech = queue()
        val old = answer("m0", "上一轮的旧回答。")
        speech.beginSession(listOf(old))

        val background = answer("m1", "后台任务的新回答。")
        val busy = speech.onUpdate(listOf(old, background), loading = false, idle = false)
        assertEquals(emptyList<String>(), busy.chunks)

        val quiet = speech.onUpdate(listOf(old, background), loading = false, idle = true)
        assertEquals("后台任务的新回答。", quiet.spoken())
        assertTrue(quiet.cleanlyFinished)
        assertEquals("m1", speech.watermarkId)
    }

    @Test
    fun neverRepeatsTextTheWatermarkAlreadyCovered() {
        val speech = queue()
        speech.beginSession(emptyList())
        val partial = answer("m1", "第一句已经念过了。", MessageStatus.THINKING)
        assertTrue(speech.onUpdate(listOf(partial), loading = true, idle = true).spoken().isNotEmpty())
        val marked = speech.watermarkChars
        assertTrue(marked > 0)

        val grown = answer("m1", "第一句已经念过了。第二句是新的。", MessageStatus.THINKING)
        val next = speech.onUpdate(listOf(grown), loading = true, idle = true)
        assertEquals("第二句是新的。", next.spoken())
        assertTrue(speech.watermarkChars > marked)

        val unchanged = speech.onUpdate(listOf(grown), loading = true, idle = true)
        assertEquals(emptyList<String>(), unchanged.chunks)
    }

    @Test
    fun neverSpeaksSubagentReceiptsToolsOrSummaries() {
        val speech = queue()
        speech.beginSession(emptyList())
        val foreign = listOf(
            receipt("m1", "子代理返回了一大段自然语言，这行不是主模型的回答。"),
            ChatMessage(id = "tool_round1", text = "工具调用参数说明", participant = Participant.MODEL),
            ChatMessage(id = "result_round1", text = "工具结果里也有自然语言。", participant = Participant.USER),
            ChatMessage(
                id = ModelConstants.COMPACT_MSG_PREFIX + "1",
                text = "压缩摘要正文。",
                participant = Participant.MODEL,
            ),
        )
        assertEquals(emptyList<String>(), speech.onUpdate(foreign, loading = true, idle = true).chunks)

        val withReply = foreign + answer("m2", "主模型的回答。")
        assertEquals("主模型的回答。", speech.onUpdate(withReply, loading = true, idle = true).spoken())
    }

    @Test
    fun ignoresAnswersThatPredateTheUserTurn() {
        val speech = queue()
        val old = answer("m0", "上一轮的旧回答。", MessageStatus.SUCCESS)
        speech.beginTurn(lastAssistantId = "m0")
        val pass = speech.onUpdate(listOf(old), loading = false, idle = true)
        assertEquals(emptyList<String>(), pass.chunks)
        assertFalse(pass.finishInput)
    }

    @Test
    fun closesTheStreamWhenGenerationEndsBetweenRows() {
        val speech = queue()
        speech.beginSession(emptyList())
        assertTrue(speech.onUpdate(listOf(answer("m1", "只有这一行。")), loading = true, idle = true).spoken().isNotEmpty())
        assertTrue(speech.isReading)
        val ended = speech.onUpdate(listOf(answer("m1", "只有这一行。")), loading = false, idle = false)
        assertTrue(ended.finishInput)
        assertFalse(speech.isReading)
    }

    @Test
    fun anErrorAnswerEndsReading() {
        val speech = queue()
        speech.beginTurn(lastAssistantId = null)
        val failed = answer("m1", "只说了半句。", MessageStatus.ERROR)
        assertTrue(speech.onUpdate(listOf(failed), loading = true, idle = true).finishInput)
        assertFalse(speech.isReading)
    }

    @Test
    fun readsEverySettledAnswerRowInOnePass() {
        val speech = queue()
        speech.beginTurn(lastAssistantId = null)
        val rows = (1..12).map { answer("m$it", "第${it}条。") }
        val pass = speech.onUpdate(rows, loading = false, idle = true)
        assertEquals(12, pass.spoken().split("条。").size - 1)
        assertTrue(pass.finishInput)
        assertTrue(pass.cleanlyFinished)
    }

    @Test
    fun bargeInDropsTheRestOfTheRowAndKeepsTheWatermark() {
        val speech = queue()
        speech.beginTurn(lastAssistantId = null)
        speech.onUpdate(listOf(answer("m1", "第一句值得记住。")), loading = true, idle = true)
        speech.stopReading()
        assertEquals("m1", speech.watermarkId)
        val late = speech.onUpdate(listOf(answer("m1", "第一句值得记住。后面还有。")), loading = false, idle = true)
        assertEquals(emptyList<String>(), late.chunks)
        // A later answer row is still read, from its own first word.
        val next = speech.onUpdate(
            listOf(answer("m1", "第一句值得记住。后面还有。"), answer("m2", "下一段回答。")),
            loading = false,
            idle = true,
        )
        assertEquals("下一段回答。", next.spoken())
    }

    @Test
    fun idleGateWaitsTheWholeSilenceWindow() = runTest {
        var opens = 0
        val gate = AssistantSpeechGate(this, quiet = { true }, onQuiet = { opens++ })
        gate.settle()
        testScheduler.advanceTimeBy((AssistantSpeechGate.SILENCE_MS - 1).milliseconds)
        testScheduler.runCurrent()
        assertFalse(gate.isOpen)
        assertEquals(0, opens)

        testScheduler.advanceTimeBy(2.milliseconds)
        testScheduler.runCurrent()
        assertTrue(gate.isOpen)
        assertEquals(1, opens)
    }

    @Test
    fun aNewSoundCancelsTheOpenWindow() = runTest {
        val gate = AssistantSpeechGate(this, quiet = { true }, onQuiet = {})
        gate.settle()
        testScheduler.advanceTimeBy(200.milliseconds)
        gate.markActive()
        testScheduler.advanceTimeBy((AssistantSpeechGate.SILENCE_MS * 2).milliseconds)
        testScheduler.runCurrent()
        assertFalse(gate.isOpen)

        gate.settle()
        testScheduler.advanceTimeBy(AssistantSpeechGate.SILENCE_MS.milliseconds)
        testScheduler.runCurrent()
        assertTrue(gate.isOpen)
    }

    @Test
    fun aBusyRecheckNeverStartsSpeechButKeepsTheLatch() = runTest {
        var quiet = false
        var opens = 0
        val gate = AssistantSpeechGate(this, quiet = { quiet }, onQuiet = { opens++ })
        gate.settle()
        testScheduler.advanceTimeBy((AssistantSpeechGate.SILENCE_MS * 2).milliseconds)
        testScheduler.runCurrent()
        assertFalse(gate.isOpen)
        assertEquals(0, opens)

        quiet = true
        assertTrue(gate.isOpen)
    }
}
