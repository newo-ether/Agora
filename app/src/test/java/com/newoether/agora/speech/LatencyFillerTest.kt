package com.newoether.agora.speech

import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.TextToSpeechConfig
import com.newoether.agora.data.TtsProtocols
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class LatencyFillerTest {
    private fun cloudConfig(
        voice: String = "alloy",
        speed: Float = 1.0f,
        model: String = "tts-model",
    ) = TextToSpeechConfig(
        name = "Cloud",
        type = SpeechEngineType.CLOUD,
        protocol = TtsProtocols.OPENAI,
        model = model,
        voice = voice,
        speed = speed,
    )

    @Test
    fun chineseFillerLinesStayShortWithoutLatinOrDigits() {
        val lines = LatencyFiller.linesFor("zh-CN")
        assertEquals(8, lines.size)
        for (line in lines) {
            assertTrue("Unexpected digit in '$line'", line.none { it in '0'..'9' })
            assertTrue("Unexpected latin letter in '$line'", line.none { it in 'a'..'z' || it in 'A'..'Z' })
        }
        // Traditional Chinese tags resolve to the same set.
        assertEquals(lines, LatencyFiller.linesFor("zh-Hant-TW"))
    }

    @Test
    fun englishFillerLinesCarryNoDigits() {
        val lines = LatencyFiller.linesFor("en-US")
        assertEquals(8, lines.size)
        for (line in lines) {
            assertTrue("Unexpected digit in '$line'", line.none { it in '0'..'9' })
        }
        // Every other language falls back to English rather than inventing a partial set.
        assertEquals(lines, LatencyFiller.linesFor("ja"))
    }

    @Test
    fun languageFallsBackFromRecognizerToAppSettingToSystem() {
        val system = Locale.forLanguageTag("fr-FR")
        assertEquals("ja", LatencyFiller.resolveLanguageTag(" ja ", "zh", system))
        assertEquals("zh-CN", LatencyFiller.resolveLanguageTag("", "zh", system))
        assertEquals("fr-FR", LatencyFiller.resolveLanguageTag(null, "system", system))
        assertEquals("pt-BR", LatencyFiller.resolveLanguageTag(null, "pt-BR", system))
        // Auto-detection leaves the tag blank, so the app setting decides.
        assertEquals("en", LatencyFiller.resolveLanguageTag("   ", "en", system))
    }

    @Test
    fun cacheSignatureTracksEverythingThatChangesTheAudio() {
        val base = cloudConfig()
        val signature = LatencyFiller.cacheSignature(base, "zh")
        assertNotEquals(signature, LatencyFiller.cacheSignature(base, "en"))
        assertNotEquals(signature, LatencyFiller.cacheSignature(base.copy(voice = "verse"), "zh"))
        assertNotEquals(signature, LatencyFiller.cacheSignature(base.copy(speed = 1.2f), "zh"))
        assertNotEquals(signature, LatencyFiller.cacheSignature(base.copy(model = "other"), "zh"))
        assertNotEquals(signature, LatencyFiller.cacheSignature(base.copy(protocol = TtsProtocols.GEMINI), "zh"))
        assertNotEquals(
            signature,
            LatencyFiller.cacheSignature(base.copy(type = SpeechEngineType.LOCAL), "zh"),
        )
        // A renamed config keeps its cached audio.
        assertEquals(signature, LatencyFiller.cacheSignature(base.copy(name = "Renamed"), "zh"))
    }

    @Test
    fun cacheFileNamesAreHashedAndDistinctPerLine() {
        val signature = LatencyFiller.cacheSignature(cloudConfig(), "zh")
        val first = LatencyFiller.sha256("$signature|嗯，我看看").take(24)
        val second = LatencyFiller.sha256("$signature|好的，稍等").take(24)
        assertEquals(24, first.length)
        assertTrue(first.all { it in '0'..'9' || it in 'a'..'f' })
        assertNotEquals(first, second)
    }
}
