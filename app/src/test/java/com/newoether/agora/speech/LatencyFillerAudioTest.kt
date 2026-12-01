package com.newoether.agora.speech

import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.TextToSpeechConfig
import com.newoether.agora.data.ThinkingSoundLanguage
import com.newoether.agora.data.TtsProtocols
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Locale

class LatencyFillerAudioTest {
    @Test
    fun explicitLanguageSettingOverridesEveryAutomaticSource() {
        val system = Locale.forLanguageTag("en-US")
        val chinese = ThinkingSoundLanguage.CHINESE
        val english = ThinkingSoundLanguage.ENGLISH
        // The setting wins over the recognizer, the app language and the device.
        assertEquals("zh-CN", LatencyFillerAudio.resolveLanguageTag(chinese, "en-US", "en", system))
        assertEquals("en-US", LatencyFillerAudio.resolveLanguageTag(english, "zh-CN", "zh", system))
        // AUTO keeps the old order, so an untouched setting sounds exactly as it did before.
        assertEquals("ja", LatencyFillerAudio.resolveLanguageTag(ThinkingSoundLanguage.AUTO, "ja", "zh", system))
        // Each choice reaches its own line set, which is what actually gets spoken.
        assertEquals(LatencyFillerAudio.linesFor("zh"), LatencyFillerAudio.linesFor(chinese.languageTag!!))
        assertEquals(LatencyFillerAudio.linesFor("en"), LatencyFillerAudio.linesFor(english.languageTag!!))
    }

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
        val lines = LatencyFillerAudio.linesFor("zh-CN")
        assertEquals(8, lines.size)
        for (line in lines) {
            assertTrue("Unexpected digit in '$line'", line.none { it in '0'..'9' })
            assertTrue("Unexpected latin letter in '$line'", line.none { it in 'a'..'z' || it in 'A'..'Z' })
        }
        // Traditional Chinese tags resolve to the same set.
        assertEquals(lines, LatencyFillerAudio.linesFor("zh-Hant-TW"))
    }

    @Test
    fun englishFillerLinesCarryNoDigits() {
        val lines = LatencyFillerAudio.linesFor("en-US")
        assertEquals(8, lines.size)
        for (line in lines) {
            assertTrue("Unexpected digit in '$line'", line.none { it in '0'..'9' })
        }
        // Every other language falls back to English rather than inventing a partial set.
        assertEquals(lines, LatencyFillerAudio.linesFor("ja"))
    }

    @Test
    fun languageFallsBackFromRecognizerToAppSettingToSystem() {
        val system = Locale.forLanguageTag("fr-FR")
        assertEquals("ja", LatencyFillerAudio.resolveLanguageTag(" ja ", "zh", system))
        assertEquals("zh-CN", LatencyFillerAudio.resolveLanguageTag("", "zh", system))
        assertEquals("fr-FR", LatencyFillerAudio.resolveLanguageTag(null, "system", system))
        assertEquals("pt-BR", LatencyFillerAudio.resolveLanguageTag(null, "pt-BR", system))
        // Auto-detection leaves the tag blank, so the app setting decides.
        assertEquals("en", LatencyFillerAudio.resolveLanguageTag("   ", "en", system))
    }

    @Test
    fun configSignatureTracksEverythingThatChangesTheAudio() {
        val base = cloudConfig()
        val signature = LatencyFillerAudio.configSignature(base)
        assertNotEquals(signature, LatencyFillerAudio.configSignature(base.copy(voice = "verse")))
        assertNotEquals(signature, LatencyFillerAudio.configSignature(base.copy(speed = 1.2f)))
        assertNotEquals(signature, LatencyFillerAudio.configSignature(base.copy(model = "other")))
        assertNotEquals(
            signature,
            LatencyFillerAudio.configSignature(base.copy(protocol = TtsProtocols.GEMINI)),
        )
        assertNotEquals(
            signature,
            LatencyFillerAudio.configSignature(base.copy(type = SpeechEngineType.LOCAL)),
        )
        // A renamed config keeps its cached audio.
        assertEquals(signature, LatencyFillerAudio.configSignature(base.copy(name = "Renamed")))
        // The language lives in the directory, so only the cache key differs between languages.
        assertNotEquals(
            LatencyFillerAudio.cacheKey(base, "zh"),
            LatencyFillerAudio.cacheKey(base, "en"),
        )
    }

    @Test
    fun languageDirectoryNamesStaySafeAndDistinct() {
        val hyphenated = LatencyFillerAudio.languageDirName("pt-BR")
        assertTrue(hyphenated.none { it == '/' || it == '\\' || it == ':' })
        assertNotEquals(hyphenated, LatencyFillerAudio.languageDirName("pt_BR"))
        assertNotEquals(hyphenated, LatencyFillerAudio.languageDirName("pt-BR-x"))
        assertEquals(LatencyFillerAudio.languageDirName("zh-CN"), LatencyFillerAudio.languageDirName("zh-CN"))
        assertEquals(LatencyFillerAudio.languageDirName("und"), LatencyFillerAudio.languageDirName(""))
    }

    @Test
    fun cacheFileNamesAreHashedAndDistinctPerLine() {
        val signature = LatencyFillerAudio.configSignature(cloudConfig())
        val first = LatencyFillerAudio.sha256("$signature|嗯，我看看").take(24)
        val second = LatencyFillerAudio.sha256("$signature|好的，稍等").take(24)
        assertEquals(24, first.length)
        assertTrue(first.all { it in '0'..'9' || it in 'a'..'f' })
        assertNotEquals(first, second)
        assertEquals("$first.wav", LatencyFillerAudio.fileName(signature, "嗯，我看看"))
    }

    @Test
    fun cachedLineCountFollowsTheSignatureOnDisk() {
        val root = Files.createTempDirectory("filler-cache").toFile()
        val lines = LatencyFillerAudio.linesFor("zh")
        val signature = LatencyFillerAudio.configSignature(cloudConfig())
        val dir = LatencyFillerAudio.prepareLanguageDir(root, "zh", signature)
        assertEquals(0, LatencyFillerAudio.countCached(dir, signature, lines))

        // A short or missing file is not a cache hit; a full wav is.
        File(dir, LatencyFillerAudio.fileName(signature, lines[0])).writeBytes(ByteArray(44))
        assertEquals(0, LatencyFillerAudio.countCached(dir, signature, lines))
        File(dir, LatencyFillerAudio.fileName(signature, lines[0])).writeBytes(ByteArray(4096))
        File(dir, LatencyFillerAudio.fileName(signature, lines[1])).writeBytes(ByteArray(4096))
        assertEquals(2, LatencyFillerAudio.countCached(dir, signature, lines))

        // A voice change invalidates every language directory, not just this one.
        val nextSignature = LatencyFillerAudio.configSignature(cloudConfig(voice = "verse"))
        val nextDir = LatencyFillerAudio.prepareLanguageDir(root, "zh", nextSignature)
        assertEquals(0, LatencyFillerAudio.countCached(nextDir, nextSignature, lines))
        assertEquals(0, LatencyFillerAudio.countCached(dir, signature, lines))
        root.deleteRecursively()
    }

    @Test
    fun switchingLanguageKeepsTheOtherLanguageDirectory() {
        val root = Files.createTempDirectory("filler-cache").toFile()
        val signature = LatencyFillerAudio.configSignature(cloudConfig())
        val chineseLines = LatencyFillerAudio.linesFor("zh")
        val englishLines = LatencyFillerAudio.linesFor("en")

        val zhDir = LatencyFillerAudio.prepareLanguageDir(root, "zh", signature)
        File(zhDir, LatencyFillerAudio.fileName(signature, chineseLines[0])).writeBytes(ByteArray(4096))
        File(zhDir, LatencyFillerAudio.fileName(signature, chineseLines[1])).writeBytes(ByteArray(4096))
        assertEquals(2, LatencyFillerAudio.countCached(zhDir, signature, chineseLines))

        // Switching to English only picks another directory; the Chinese files survive.
        val enDir = LatencyFillerAudio.prepareLanguageDir(root, "en", signature)
        assertNotEquals(zhDir, enDir)
        assertEquals(0, LatencyFillerAudio.countCached(enDir, signature, englishLines))
        File(enDir, LatencyFillerAudio.fileName(signature, englishLines[0])).writeBytes(ByteArray(4096))
        assertEquals(1, LatencyFillerAudio.countCached(enDir, signature, englishLines))
        assertEquals(2, LatencyFillerAudio.countCached(zhDir, signature, chineseLines))

        // Going back reuses the same directory and still finds the files.
        assertEquals(zhDir, LatencyFillerAudio.prepareLanguageDir(root, "zh", signature))
        assertEquals(2, LatencyFillerAudio.countCached(zhDir, signature, chineseLines))
        assertEquals(1, LatencyFillerAudio.countCached(enDir, signature, englishLines))
        root.deleteRecursively()
    }
}
