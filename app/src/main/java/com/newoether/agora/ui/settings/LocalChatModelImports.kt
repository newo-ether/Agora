package com.newoether.agora.ui.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.UUID

/** Owns only completed, unsaved copies. Closing also rejects late import completion. */
internal class LocalChatModelImports(
    private val delete: (File) -> Unit = { it.delete(); Unit },
) : AutoCloseable {
    private val owned = mutableSetOf<File>()
    private var active = true

    @Synchronized
    fun accept(file: File): Boolean {
        if (!active) return false
        owned += file
        return true
    }

    @Synchronized
    fun discard(path: String) {
        val file = File(path)
        if (owned.remove(file)) delete(file)
    }

    @Synchronized
    fun transfer(vararg paths: String) {
        paths.forEach { owned.remove(File(it)) }
    }

    @Synchronized
    override fun close() {
        active = false
        owned.forEach(delete)
        owned.clear()
    }
}

internal data class ImportedLocalChatFile(val path: String, val displayName: String)

internal suspend fun importLocalChatGguf(
    context: Context,
    uri: Uri,
    projector: Boolean,
    imports: LocalChatModelImports,
): ImportedLocalChatFile? = withContext(Dispatchers.IO) {
    val prefix = if (projector) "mmproj" else "chat_model"
    val name = runCatching {
        context.contentResolver.query(
            uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null,
        )?.use { cursor ->
            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
        }
    }.getOrNull().orEmpty()
    val ext = when {
        name.endsWith(".litertlm", ignoreCase = true) -> ".litertlm"
        name.endsWith(".litert", ignoreCase = true) -> ".litert"
        name.endsWith(".tflite", ignoreCase = true) -> ".tflite"
        name.endsWith(".bin", ignoreCase = true) -> ".bin"
        name.endsWith(".gguf", ignoreCase = true) -> ".gguf"
        projector -> ".mmproj"
        else -> ".litertlm"
    }
    val dest = File(context.filesDir, "${prefix}_${UUID.randomUUID()}$ext")
    val input = context.contentResolver.openInputStream(uri) ?: return@withContext null
    if (copyLocalChatGguf(input, dest, imports)) {
        val finalFile = if (!projector) {
            val format = com.newoether.agora.data.ModelFormatDetector.detect(dest)
            if (format == com.newoether.agora.data.ModelFormat.GGUF && !dest.name.endsWith(".gguf")) {
                val renamed = File(context.filesDir, "${prefix}_${UUID.randomUUID()}.gguf")
                if (dest.renameTo(renamed)) {
                    imports.transfer(dest.path)
                    imports.accept(renamed)
                    renamed
                } else dest
            } else if (format == com.newoether.agora.data.ModelFormat.LITERT_LM && !dest.name.endsWith(".litertlm")) {
                val renamed = File(context.filesDir, "${prefix}_${UUID.randomUUID()}.litertlm")
                if (dest.renameTo(renamed)) {
                    imports.transfer(dest.path)
                    imports.accept(renamed)
                    renamed
                } else dest
            } else dest
        } else dest
        ImportedLocalChatFile(finalFile.absolutePath, name)
    } else null
}

/** Copy and validation share the same cleanup boundary, including partial and cancelled copies. */
internal suspend fun copyLocalChatGguf(
    input: InputStream,
    dest: File,
    imports: LocalChatModelImports,
): Boolean {
    var accepted = false
    try {
        input.use { source ->
            dest.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = source.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            }
        }
        val header = ByteArray(8)
        val valid = dest.inputStream().use { source ->
            val read = source.read(header)
            if (read < 4) false
            else {
                // GGUF
                (header[0] == 'G'.code.toByte() && header[1] == 'G'.code.toByte() &&
                 header[2] == 'U'.code.toByte() && header[3] == 'F'.code.toByte()) ||
                // LiteRT-LM (LITERTLM)
                (read >= 8 && header[0] == 'L'.code.toByte() && header[1] == 'I'.code.toByte() &&
                 header[2] == 'T'.code.toByte() && header[3] == 'E'.code.toByte() &&
                 header[4] == 'R'.code.toByte() && header[5] == 'T'.code.toByte() &&
                 header[6] == 'L'.code.toByte() && header[7] == 'M'.code.toByte()) ||
                // TFLite / LiteRT (TFL3 at offset 4 or offset 0)
                (read >= 8 && header[4] == 'T'.code.toByte() && header[5] == 'F'.code.toByte() &&
                 header[6] == 'L'.code.toByte() && header[7] == '3'.code.toByte()) ||
                (header[0] == 'T'.code.toByte() && header[1] == 'F'.code.toByte() &&
                 header[2] == 'L'.code.toByte() && header[3] == '3'.code.toByte()) ||
                // Zip bundle (PK..) used by .litertlm packages
                (header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()) ||
                // Binary model
                dest.length() >= 1024 * 1024
            }
        }
        if (!valid) return false
        currentCoroutineContext().ensureActive()
        accepted = imports.accept(dest)
        return accepted
    } finally {
        if (!accepted) dest.delete()
    }
}
