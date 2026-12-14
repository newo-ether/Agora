package com.newoether.agora.speech

/** Decision for user speech detected while the assistant is speaking or thinking. */
internal enum class BargeInAction {
    /** Short noise or backchannel acknowledgement ("嗯", "好的", "ok"): restore volume and keep playing. */
    RESUME,
    /** Explicit stop cue ("停一下", "stop"): halt playback without sending a user turn. */
    STOP_ONLY,
    /** Genuine interruption: halt playback/generation and submit the new utterance with a cutNote. */
    INTERRUPT_AND_SEND,
}

/**
 * Classifies short user utterances captured during AI playback in the two-stage barge-in pipeline.
 * Duration can extend the reversible hold. Only the complete transcript authorizes a cut.
 */
internal object VoiceBargeInClassifier {
    const val HARD_BARGE_IN_MS = 1_600L

    /** Cutoff for speech that started over playback; it already passed the stricter onset gate. */
    const val PLAYBACK_HARD_BARGE_IN_MS = 500L
    const val MIN_VALID_SPEECH_MS = 350L

    private val punctuationOrSpaces = Regex("[\\s\\p{P}\\p{S}]+")

    private val BACKCHANNEL_WORDS = setOf(
        "嗯", "嗯嗯", "嗯哼", "啊", "哦", "噢", "喔", "好", "好的", "好吧", "行", "行吧",
        "对", "对对", "对的", "是的", "是", "没错", "明白", "知道了", "了解", "可以",
        "没问题", "有道理", "继续", "接着说", "然后呢",
        "ok", "okay", "yeah", "yep", "yes", "uhhuh", "mm", "mmm", "hmm", "mhm",
        "right", "sure", "gotit", "isee", "cool", "alright", "goon", "continue",
    )

    private val STOP_WORDS = setOf(
        "停", "停下", "停一下", "停止", "别说了", "不要说了", "不用说了", "先停", "先停一下",
        "等一下", "等等", "等会", "打住", "算了", "闭嘴", "安静", "先别说",
        "stop", "wait", "holdon", "pause", "shutup", "quiet", "nevermind", "cancel", "enough",
    )

    fun classify(transcript: String, durationMs: Long): BargeInAction {
        val normalized = normalize(transcript)
        if (!isSpeech(transcript)) return BargeInAction.RESUME
        if (normalized in STOP_WORDS) return BargeInAction.STOP_ONLY
        if (durationMs < MIN_VALID_SPEECH_MS) return BargeInAction.RESUME
        if (normalized in BACKCHANNEL_WORDS) return BargeInAction.RESUME
        return BargeInAction.INTERRUPT_AND_SEND
    }

    // Only strip standalone recognizer tags. "Play music" and "音乐" are valid speech.
    private val noiseTag = Regex(
        """(?i)[\[(（【](?:blank[_ ]audio|noise|silence|music|inaudible|音乐|噪音|杂音|静音)[\])）】]"""
    )

    fun isSpeech(text: String): Boolean =
        normalize(text).isNotEmpty() && !noiseTag.matches(text.trim())

    internal fun normalize(text: String): String =
        punctuationOrSpaces.replace(text.trim().lowercase(), "")

    /** Builds the voice-call system prompt addendum injected while a Voice Chat session is live. */
    fun buildVoiceCallSystemAddendum(cutExcerpt: String?): String = buildString {
        append(
            "You are in a live voice call with the user. Reply concisely in natural spoken language, " +
                "avoiding Markdown tables, bullet lists, and long code blocks unless specifically requested."
        )
        val cleanCut = cutExcerpt?.trim().orEmpty()
        if (cleanCut.isNotEmpty()) {
            append("\n")
            append(
                "[Voice call note: your previous spoken reply was interrupted by the user around \"$cleanCut\". " +
                    "Continue naturally from what the user just said without repeating already-spoken content.]"
            )
        }
    }
}
