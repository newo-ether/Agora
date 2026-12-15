package com.newoether.agora.speech

import com.newoether.agora.data.ModelDownloadSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSpeechHelpersTest {
    @Test
    fun joinSegmentsSpacesOnlyBetweenLatinWords() {
        assertEquals("hello world", joinSegments(listOf("hello", "world")))
        assertEquals("你好世界", joinSegments(listOf("你好", "世界")))
        assertEquals("Done. Next", joinSegments(listOf("Done.", "Next")))
        assertEquals("用Kotlin", joinSegments(listOf("用", "", "Kotlin")))
    }

    @Test
    fun packSegmentsMergesUpToLimitWithGaps() {
        val a = FloatArray(4) { 1f }
        val b = FloatArray(3) { 2f }
        val c = FloatArray(5) { 3f }
        val long = FloatArray(12) { 4f }
        val chunks = packSegments(listOf(a, FloatArray(0), b, c, long), maxSamples = 10, gapSamples = 2)
        assertEquals(listOf(9, 5, 12), chunks.map { it.size })
        assertEquals(listOf(1f, 1f, 1f, 1f, 0f, 0f, 2f, 2f, 2f), chunks[0].toList())
        assertTrue(packSegments(emptyList(), 10, 2).isEmpty())
    }

    @Test
    fun pcm16ToFloatDecodesLittleEndian() {
        val pcm = byteArrayOf(0x00, 0x40, 0x00, 0x80.toByte(), 0xFF.toByte(), 0x7F)
        val out = pcm16ToFloat(pcm)
        assertEquals(0.5f, out[0], 1e-6f)
        assertEquals(-1f, out[1], 1e-6f)
        assertEquals(32767f / 32768f, out[2], 1e-6f)
    }

    @Test
    fun catalogPinsEveryFile() {
        val ids = LocalSpeechModels.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        LocalSpeechModels.all.forEach { model ->
            assertTrue(model.revision.matches(Regex("[0-9a-f]{40}")))
            model.files.forEach { file ->
                assertTrue(file.path, file.sha256.matches(Regex("[0-9a-f]{64}")))
                assertTrue(file.path, file.size > 0)
            }
        }
    }

    @Test
    fun modelSourceOrderAndStoredVoiceIdsStayConsistent() {
        assertEquals(
            listOf("Hugging Face", "hf-mirror.net", "hf-mirror.com", "hf-cdn.sufy.com", "beta.hf-mirror.com"),
            ModelDownloadSource.entries.map { it.label },
        )
        assertEquals(ModelDownloadSource.HF_MIRROR, ModelDownloadSource.fromId("hf-mirror"))
        for (id in listOf("huggingface", "", "unknown", null)) {
            assertEquals(ModelDownloadSource.HUGGING_FACE, ModelDownloadSource.fromId(id))
        }
        for (source in ModelDownloadSource.entries) {
            assertEquals(source, ModelDownloadSource.fromId(source.id))
        }
    }

    @Test
    fun sourceUrlUsesPinnedRevision() {
        val model = LocalSpeechModels.all.first()
        val url = ModelDownloadSource.HF_MIRROR.url(model.repo, model.revision, model.files.first().path)
        assertEquals("https://hf-mirror.com/${model.repo}/resolve/${model.revision}/${model.files.first().path}", url)
        val matcha = LocalTtsModels.all.first { it.id == LocalTtsModels.MATCHA_ZH_EN_ID }
        val vocoder = matcha.files.first { it.repoOverride != null }
        for (source in ModelDownloadSource.entries) {
            assertEquals(
                "https://${source.host}/${vocoder.repoOverride}/resolve/${vocoder.revisionOverride}/${vocoder.path}",
                source.ttsUrl(matcha, vocoder),
            )
        }
    }

    @Test
    fun sherpaTtsCallbackExposesBoxedInvokeForJni() {
        val cb = SherpaTtsCallback { it.size }
        val method = cb.javaClass.getMethod("invoke", FloatArray::class.java)
        assertEquals(java.lang.Integer::class.java, method.returnType)
        assertEquals(3, method.invoke(cb, floatArrayOf(0.1f, 0.2f, 0.3f)))
    }
}
