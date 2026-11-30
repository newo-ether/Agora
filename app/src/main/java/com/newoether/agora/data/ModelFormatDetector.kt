package com.newoether.agora.data

import java.io.File

/**
 * Recognised model binary formats supported or diagnosticable in Agora.
 */
enum class ModelFormat {
    GGUF,
    LITERT_LM,
    SAFETENSORS,
    ZIP_ARCHIVE,
    HTML,
    EMPTY,
    NON_EXISTENT,
    UNKNOWN,
}

/**
 * Fast binary header inspection to definitively identify model formats by magic bytes,
 * preventing misrouting between LiteRT-LM and llama.cpp/GGUF engines.
 */
object ModelFormatDetector {

    fun detect(file: File): ModelFormat {
        if (!file.exists()) return ModelFormat.NON_EXISTENT
        val length = file.length()
        if (length == 0L) return ModelFormat.EMPTY
        if (length < 4) return ModelFormat.UNKNOWN

        return runCatching {
            file.inputStream().use { input ->
                val buf = ByteArray(16)
                val read = input.read(buf)
                if (read < 4) return@use ModelFormat.UNKNOWN

                // GGUF magic: 'G' 'G' 'U' 'F' (0x47, 0x47, 0x55, 0x46)
                if (buf[0] == 0x47.toByte() && buf[1] == 0x47.toByte() &&
                    buf[2] == 0x55.toByte() && buf[3] == 0x46.toByte()
                ) {
                    return@use ModelFormat.GGUF
                }

                // LiteRT-LM magic: 'L' 'I' 'T' 'E' 'R' 'T' 'L' 'M'
                if (read >= 8 &&
                    buf[0] == 'L'.code.toByte() && buf[1] == 'I'.code.toByte() &&
                    buf[2] == 'T'.code.toByte() && buf[3] == 'E'.code.toByte() &&
                    buf[4] == 'R'.code.toByte() && buf[5] == 'T'.code.toByte() &&
                    buf[6] == 'L'.code.toByte() && buf[7] == 'M'.code.toByte()
                ) {
                    return@use ModelFormat.LITERT_LM
                }

                // TFLite FlatBuffer: offset 4 'T' 'F' 'L' '3' or offset 0 'T' 'F' 'L' '3'
                if (read >= 8 &&
                    buf[4] == 'T'.code.toByte() && buf[5] == 'F'.code.toByte() &&
                    buf[6] == 'L'.code.toByte() && buf[7] == '3'.code.toByte()
                ) {
                    return@use ModelFormat.LITERT_LM
                }
                if (buf[0] == 'T'.code.toByte() && buf[1] == 'F'.code.toByte() &&
                    buf[2] == 'L'.code.toByte() && buf[3] == '3'.code.toByte()
                ) {
                    return@use ModelFormat.LITERT_LM
                }

                // HTML web page check (common when downloads fail with 403/404 HTML body)
                val prefix5 = String(buf, 0, minOf(5, read), Charsets.US_ASCII).lowercase()
                if (prefix5.startsWith("<!doc") || prefix5.startsWith("<html")) {
                    return@use ModelFormat.HTML
                }

                // ZIP / PyTorch / TorchScript: 'P' 'K' 0x03 0x04 or 'P' 'K'
                if (buf[0] == 0x50.toByte() && buf[1] == 0x4B.toByte()) {
                    return@use ModelFormat.ZIP_ARCHIVE
                }

                // Safetensors: starts with 8-byte little-endian header length followed by '{'
                if (read >= 9 && buf[8] == '{'.code.toByte()) {
                    var headerLen = 0L
                    for (i in 0 until 8) {
                        headerLen = headerLen or ((buf[i].toLong() and 0xFFL) shl (i * 8))
                    }
                    if (headerLen in 2..50_000_000) {
                        return@use ModelFormat.SAFETENSORS
                    }
                }

                ModelFormat.UNKNOWN
            }
        }.getOrDefault(ModelFormat.UNKNOWN)
    }
}
