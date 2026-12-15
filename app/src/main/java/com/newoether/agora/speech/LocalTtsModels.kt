package com.newoether.agora.speech

import com.newoether.agora.data.ModelDownloadSource

/** Which sherpa-onnx offline TTS family a preset loads; decides the OfflineTtsConfig shape. */
internal enum class LocalTtsModelKind { KOKORO, SUPERTONIC, MATCHA }

/**
 * One file of an on-device TTS model, pinned by size and SHA-256 so every source yields identical
 * bytes. [repoOverride] and [revisionOverride] allow fetching a shared vocoder from its own repo.
 */
internal data class LocalTtsModelFile(
    val path: String,
    val size: Long,
    val sha256: String,
    val repoOverride: String? = null,
    val revisionOverride: String? = null,
)

/** One speaker choice for an on-device TTS model; [id] is the numeric sherpa-onnx `sid`. */
internal data class LocalTtsVoice(val id: String, val label: String)

/**
 * A downloadable on-device TTS model. [repo] and [revision] address a Hugging Face repository at a
 * fixed commit, so the pinned digests in [files] never drift.
 */
internal data class LocalTtsModel(
    val id: String,
    val displayName: String,
    val kind: LocalTtsModelKind,
    val repo: String,
    val revision: String,
    val files: List<LocalTtsModelFile>,
    val voices: List<LocalTtsVoice>,
    val defaultVoiceId: String,
    /** Language hints accepted by this model; empty means language is inferred automatically. */
    val languages: List<String> = emptyList(),
) {
    val totalBytes: Long get() = files.sumOf { it.size }
}

internal fun ModelDownloadSource.ttsUrl(model: LocalTtsModel, file: LocalTtsModelFile): String {
    val repo = file.repoOverride ?: model.repo
    val revision = file.revisionOverride ?: model.revision
    return url(repo, revision, file.path)
}

internal object LocalTtsModels {
    const val KOKORO_ID = "kokoro-v1_1-zh-int8"
    const val SUPERTONIC_3_ID = "supertonic-3-int8"
    const val MATCHA_ZH_EN_ID = "matcha-icefall-zh-en"

    val all: List<LocalTtsModel> = listOf(
        LocalTtsModel(
            id = KOKORO_ID,
            displayName = "Kokoro v1.1-zh",
            kind = LocalTtsModelKind.KOKORO,
            repo = "csukuangfj/kokoro-int8-multi-lang-v1_1",
            revision = "1355334be009ccce397060ee639a874137a128fa",
            files = listOf(
                LocalTtsModelFile("model.int8.onnx", 114_203_914L, "05d793700b0b507f760c183c0e39bdd6a97b43d32fdc7bf7b54a5179f1b11222"),
                LocalTtsModelFile("voices.bin", 53_790_720L, "e64a5a581d8c2a350d848f51c3121657cd83aa07ed6109172177345874a7244c"),
                LocalTtsModelFile("tokens.txt", 1_111L, "931ab2df2400cd65d580a22402024c2347ced8ae9ea300e545144b1aacc48e14"),
                LocalTtsModelFile("lexicon-us-en.txt", 5_956_885L, "7daaab53a181be9885b853a8582bf1838186317e5dadacbcef9c426d6fa0da14"),
                LocalTtsModelFile("lexicon-zh.txt", 2_120_131L, "fea060803db3e59193987f1a3436f56917bda09f3b3595b6588e46ae60cebf93"),
                LocalTtsModelFile("date-zh.fst", 59_154L, "eb8aa079ae3cb81d8f4404992f39d61a0cb990947512b5b8d1e54d1f6980e718"),
                LocalTtsModelFile("number-zh.fst", 64_482L, "743f402181fcfebf76cc2f0546b71fa26476e626fbe4e460fb7b4c3a7a8bd5bd"),
                LocalTtsModelFile("phone-zh.fst", 88_630L, "1ac2b6fa56b1442320c4de7db08353bab8963a2b57f365eebcdd3a2d3562f8d7"),
            ),
            voices = listOf(
                LocalTtsVoice("3", "zf_001 (ZH Female)"),
                LocalTtsVoice("4", "zf_002 (ZH Female)"),
                LocalTtsVoice("5", "zf_003 (ZH Female)"),
                LocalTtsVoice("58", "zm_009 (ZH Male)"),
                LocalTtsVoice("59", "zm_010 (ZH Male)"),
                LocalTtsVoice("0", "af_maple (US Female)"),
                LocalTtsVoice("1", "af_sol (US Female)"),
                LocalTtsVoice("2", "bf_vale (UK Female)"),
            ),
            defaultVoiceId = "3",
        ),
        LocalTtsModel(
            id = SUPERTONIC_3_ID,
            displayName = "Supertonic 3",
            kind = LocalTtsModelKind.SUPERTONIC,
            repo = "csukuangfj2/sherpa-onnx-supertonic-3-tts-int8-2026-05-11",
            revision = "cca5a0e6c96e1d2c720986bf7e75fcc81dee3ae4",
            files = listOf(
                LocalTtsModelFile("duration_predictor.int8.onnx", 3_700_147L, "c3eb91414d5ff8a7a239b7fe9e34e7e2bf8a8140d8375ffb14718b1c639325db"),
                LocalTtsModelFile("text_encoder.int8.onnx", 36_416_150L, "c7befd5ea8c3119769e8a6c1486c4edc6a3bc8365c67621c881bbb774b9902ff"),
                LocalTtsModelFile("vector_estimator.int8.onnx", 78_400_833L, "20cd86fa5c6effedfda0e7cffe5b0569ca401c440a0c3a1d72bf39286c0db3fd"),
                LocalTtsModelFile("vocoder.int8.onnx", 25_991_073L, "e923d60f53f95eb1ce235f1dc33ec56d9c057823c96fa6f8acf98f32b0da6152"),
                LocalTtsModelFile("tts.json", 8_253L, "42078d3aef1cd43ab43021f3c54f47d2d75ceb4e75f627f118890128b06a0d09"),
                LocalTtsModelFile("unicode_indexer.bin", 262_144L, "8402ca48e5189a8950138580b0fff64db6f072f24ac07cd54ba8b2fbb9883b30"),
                LocalTtsModelFile("voice.bin", 517_168L, "67d5209b0ee8ce6c74105ffbe12fe6a7628aea3b4ba2fcb308a4a67938a93ce8"),
            ),
            voices = listOf(
                LocalTtsVoice("0", "F1"),
                LocalTtsVoice("1", "F2"),
                LocalTtsVoice("2", "F3"),
                LocalTtsVoice("3", "F4"),
                LocalTtsVoice("4", "F5"),
                LocalTtsVoice("5", "M1"),
                LocalTtsVoice("6", "M2"),
                LocalTtsVoice("7", "M3"),
                LocalTtsVoice("8", "M4"),
                LocalTtsVoice("9", "M5"),
            ),
            defaultVoiceId = "0",
            languages = listOf("en", "ja", "ko", "fr", "de", "es", "ru"),
        ),
        LocalTtsModel(
            id = MATCHA_ZH_EN_ID,
            displayName = "Matcha zh-en",
            kind = LocalTtsModelKind.MATCHA,
            repo = "csukuangfj/matcha-icefall-zh-en",
            revision = "fbe59d77057428c32111d5f3ea4ed67a7d440c61",
            files = listOf(
                LocalTtsModelFile("model-steps-3.onnx", 75_717_082L, "524286bf6cf11be74329ae1c682ac69e34d6860c2ea9fd1290319d561540b16a"),
                LocalTtsModelFile(
                    path = "vocos-16khz-univ.onnx",
                    size = 53_882_848L,
                    sha256 = "b599142a1fb8ff03de3e84ac35ff537c619e56f4267a6fe894851a42844acf9e",
                    repoOverride = "wmghf2023/vocos-16khz-univ-mirror",
                    revisionOverride = "9bb839fd824ec993f2a406281dfb5bb1609d671f",
                ),
                LocalTtsModelFile("tokens.txt", 21_146L, "77fee8e5e5dd96b3547119e6159292c648e99e065c54c97777722e3ce710b9a4"),
                LocalTtsModelFile("lexicon.txt", 1_400_278L, "599efdcdaff4df2a123ce988c2cb90abcd59b919ef609ce36eb587d68b7ca2c0"),
                LocalTtsModelFile("date-zh.fst", 59_154L, "eb8aa079ae3cb81d8f4404992f39d61a0cb990947512b5b8d1e54d1f6980e718"),
                LocalTtsModelFile("number-zh.fst", 64_482L, "743f402181fcfebf76cc2f0546b71fa26476e626fbe4e460fb7b4c3a7a8bd5bd"),
                LocalTtsModelFile("phone-zh.fst", 88_630L, "1ac2b6fa56b1442320c4de7db08353bab8963a2b57f365eebcdd3a2d3562f8d7"),
            ),
            voices = listOf(LocalTtsVoice("0", "Default")),
            defaultVoiceId = "0",
        ),
    )

    fun byId(id: String): LocalTtsModel? = all.firstOrNull { it.id == id }
}
