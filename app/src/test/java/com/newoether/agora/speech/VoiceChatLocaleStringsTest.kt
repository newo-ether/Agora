package com.newoether.agora.speech

import com.newoether.agora.readLocaleStringResourceSources
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VoiceChatLocaleStringsTest {
    private val localeDirs = listOf(
        "values",
        "values-ar",
        "values-de",
        "values-es",
        "values-fr",
        "values-ja",
        "values-ko",
        "values-pt-rBR",
        "values-ru",
        "values-vi",
        "values-zh",
        "values-zh-rTW",
    )

    private val requiredKeys = listOf(
        "voice_chat_screen_share_channel",
        "voice_chat_screen_share_notification_title",
        "voice_chat_screen_share_notification_body",
        "voice_chat_start",
        "voice_chat_muted",
        "voice_chat_ai_speaking",
        "voice_chat_thinking",
        "voice_chat_listening",
        "voice_chat_live_vision",
        "voice_chat_live_camera",
        "voice_chat_share_screen",
        "voice_chat_stop_vision",
        "voice_chat_switch_camera",
        "voice_chat_sharing_screen",
        "voice_chat_mute",
        "voice_chat_unmute",
        "voice_chat_end",
        "voice_chat_not_ready",
        "voice_chat_start_failed",
        "voice_chat_camera_permission_denied",
        "voice_chat_audio_error",
        "voice_chat_notification_title",
        "voice_call_thinking_chime",
        "voice_call_thinking_chime_desc",
        "voice_call_thinking_filler",
        "voice_call_thinking_filler_desc",
    )

    private val formattedKeys = listOf(
        "voice_chat_start_failed",
        "voice_chat_audio_error",
    )

    @Test
    fun allLocalesDefineEveryVoiceChatStringAndFormatSpecifiers() {
        val resRoot = locateResDir()
        for (dirName in localeDirs) {
            val anchor = File(resRoot, "$dirName/speech_strings.xml")
            val content = anchor.readLocaleStringResourceSources()
            for (key in requiredKeys) {
                assertTrue(
                    "Missing string '$key' in $dirName/speech_strings.xml",
                    content.contains("name=\"$key\""),
                )
            }
            for (key in formattedKeys) {
                val pattern = Regex("<string\\s+name=\"$key\"[^>]*>([^<]*)</string>")
                val match = pattern.find(content)
                assertTrue(
                    "Formatted string '$key' missing or malformed in $dirName/speech_strings.xml",
                    match != null && match.groupValues[1].contains("%1\$s"),
                )
            }
        }
    }

    private fun locateResDir(): File {
        val direct = File("src/main/res")
        if (direct.isDirectory) return direct
        val fromRoot = File("app/src/main/res")
        check(fromRoot.isDirectory) { "Could not locate app/src/main/res from ${File(".").absolutePath}" }
        return fromRoot
    }
}
