package com.newoether.agora.speech

import com.newoether.agora.data.TtsProtocols

/** One named voice choice offered for a cloud TTS preset. */
internal data class TtsVoicePreset(val id: String, val label: String = id)

/**
 * A cloud synthesizer preset. [savedKeyProvider] names the chat Provider whose saved key can be
 * reused (case-insensitive match against the API key list); null means the vendor has no chat
 * Provider in Agora and always needs its own key.
 */
internal data class TtsCloudPreset(
    val id: String,
    val displayName: String,
    val protocol: String,
    val baseUrl: String,
    val models: List<String>,
    val voices: List<TtsVoicePreset>,
    val savedKeyProvider: String? = null,
    val keyRequired: Boolean = true,
    val custom: Boolean = false,
    val supportsLanguageHint: Boolean = false,
    /** Default config name when the model id is only a label and makes a poor name. */
    val configName: String? = null,
) {
    val defaultModel: String get() = models.firstOrNull().orEmpty()
    val defaultVoice: String get() = voices.firstOrNull()?.id.orEmpty()
}

internal object TtsCloudPresets {
    const val CUSTOM_ID = "custom"

    val all: List<TtsCloudPreset> = listOf(
        TtsCloudPreset(
            id = "openai",
            displayName = "OpenAI",
            protocol = TtsProtocols.OPENAI,
            baseUrl = "https://api.openai.com/v1",
            models = listOf("gpt-4o-mini-tts", "tts-1", "tts-1-hd"),
            voices = listOf(
                "marin", "cedar", "alloy", "ash", "ballad", "coral",
                "echo", "fable", "nova", "onyx", "sage", "shimmer", "verse",
            ).map { TtsVoicePreset(it) },
            savedKeyProvider = "OpenAI",
        ),
        TtsCloudPreset(
            id = "gemini",
            displayName = "Google Gemini",
            protocol = TtsProtocols.GEMINI,
            baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            models = listOf(
                "gemini-3.8-flash-tts",
                "gemini-3.8-flash-lite-tts",
                "gemini-3.1-flash-tts-preview",
                "gemini-2.5-pro-preview-tts",
            ),
            voices = listOf(
                "Kore", "Puck", "Zephyr", "Charon", "Fenrir", "Leda", "Orus", "Aoede",
                "Callirrhoe", "Autonoe", "Enceladus", "Iapetus", "Umbriel", "Algieba",
                "Despina", "Erinome", "Sulafat", "Achird", "Vindemiatrix", "Sadachbia",
            ).map { TtsVoicePreset(it) },
            savedKeyProvider = "Google",
        ),
        TtsCloudPreset(
            id = "deepseek",
            displayName = "DeepSeek",
            protocol = TtsProtocols.DEEPSEEK,
            baseUrl = "https://api.deepseek.com/v1",
            // The endpoint takes no model field; the name only labels the config.
            models = listOf("deepseek-tts"),
            voices = listOf(
                TtsVoicePreset("stella", "stella"),
                TtsVoicePreset("tide", "tide"),
            ),
            savedKeyProvider = "DeepSeek",
            configName = "DeepSeek TTS",
        ),
        TtsCloudPreset(
            id = "qwen",
            displayName = "Qwen (DashScope)",
            protocol = TtsProtocols.DASHSCOPE,
            baseUrl = "https://dashscope-intl.aliyuncs.com/api/v1",
            models = listOf("qwen3-tts-flash"),
            voices = listOf(
                "Cherry", "Serena", "Ethan", "Chelsie", "Momo", "Vivian",
                "Moon", "Maia", "Kai", "Nofish", "Bella", "Jennifer", "Ryan",
            ).map { TtsVoicePreset(it) },
            savedKeyProvider = "Qwen",
            supportsLanguageHint = true,
        ),
        TtsCloudPreset(
            id = "elevenlabs",
            displayName = "ElevenLabs",
            protocol = TtsProtocols.ELEVENLABS,
            baseUrl = "https://api.elevenlabs.io/v1",
            models = listOf("eleven_flash_v2_5", "eleven_multilingual_v2", "eleven_v4"),
            voices = listOf(
                TtsVoicePreset("JBFqnCBsd6RMkjVDRZzb", "George"),
                TtsVoicePreset("EXAVITQu4vr4xnSDxMaL", "Sarah"),
                TtsVoicePreset("21m00Tcm4TlvDq8ikWAM", "Rachel"),
                TtsVoicePreset("pNInz6obpgDQGcFmaJgB", "Adam"),
                TtsVoicePreset("Xb7hH8MSUJpSbSDYk0k2", "Alice"),
            ),
        ),
        TtsCloudPreset(
            id = "siliconflow",
            displayName = "SiliconFlow",
            protocol = TtsProtocols.OPENAI,
            baseUrl = "https://api.siliconflow.cn/v1",
            models = listOf("FunAudioLLM/CosyVoice2-0.5B", "fishaudio/fish-speech-1.5"),
            voices = listOf(
                TtsVoicePreset("FunAudioLLM/CosyVoice2-0.5B:alex", "alex"),
                TtsVoicePreset("FunAudioLLM/CosyVoice2-0.5B:anna", "anna"),
                TtsVoicePreset("FunAudioLLM/CosyVoice2-0.5B:bella", "bella"),
                TtsVoicePreset("FunAudioLLM/CosyVoice2-0.5B:benjamin", "benjamin"),
                TtsVoicePreset("FunAudioLLM/CosyVoice2-0.5B:charles", "charles"),
                TtsVoicePreset("FunAudioLLM/CosyVoice2-0.5B:claire", "claire"),
                TtsVoicePreset("FunAudioLLM/CosyVoice2-0.5B:david", "david"),
                TtsVoicePreset("FunAudioLLM/CosyVoice2-0.5B:diana", "diana"),
            ),
            savedKeyProvider = "SiliconFlow",
        ),
        TtsCloudPreset(
            id = CUSTOM_ID,
            displayName = "",
            protocol = TtsProtocols.OPENAI,
            baseUrl = "",
            models = emptyList(),
            voices = emptyList(),
            keyRequired = false,
            custom = true,
        ),
    )

    fun byId(id: String): TtsCloudPreset = all.firstOrNull { it.id == id } ?: all.last()

    /** Standard speed stops offered in the TTS editor. */
    val speedOptions: List<Float> = listOf(0.75f, 0.9f, 1.0f, 1.15f, 1.25f, 1.5f, 1.75f, 2.0f)

    fun formatSpeed(speed: Float): String =
        if (speed == speed.toInt().toFloat()) "${speed.toInt()}.0x" else "${speed}x"
}

/** Maps ISO-639 tags to DashScope Qwen-TTS `language_type` values. */
internal object DashScopeTtsLanguages {
    fun toLanguageType(language: String): String = when (SpeechLanguages.primary(language)) {
        "" -> "Auto"
        "zh", "yue" -> "Chinese"
        "en" -> "English"
        "ja" -> "Japanese"
        "ko" -> "Korean"
        "fr" -> "French"
        "de" -> "German"
        "es" -> "Spanish"
        "ru" -> "Russian"
        else -> "Auto"
    }
}
