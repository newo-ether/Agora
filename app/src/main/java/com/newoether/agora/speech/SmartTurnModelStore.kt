package com.newoether.agora.speech

import com.newoether.agora.api.HttpClient
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Only the live duplex observer calls this store. No startup or settings preload. */
internal class SmartTurnModelStore(
    private val size: Long = SIZE,
    private val digest: String = SHA256,
    private val client: () -> OkHttpClient = { downloadClient },
) {
    private val install = Mutex()

    suspend fun obtain(directory: File, downloading: () -> Unit): File = install.withLock {
        val target = File(directory, NAME)
        if (withContext(Dispatchers.IO) { verifiedModelFile(target, size, digest) }) return target
        downloading()
        withContext(Dispatchers.IO) {
            val part = File(directory, "$NAME.part")
            try {
                download(part)
                if (!verifiedModelFile(part, size, digest)) throw IOException("Invalid Smart Turn model")
                currentCoroutineContext().ensureActive()
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                target
            } finally {
                part.delete()
            }
        }
    }

    private suspend fun download(part: File) {
        val request = Request.Builder().url(URL).header("Accept-Encoding", "identity").build()
        client().newCall(request).consumeModelResponse { response ->
            val body = response.body
            val length = body.contentLength()
            if (response.code != 200 || (length >= 0 && length != size)) {
                throw IOException("Unexpected Smart Turn response")
            }
            part.outputStream().use { output ->
                val input = body.byteStream()
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > size) throw IOException("Oversized Smart Turn model")
                    output.write(buffer, 0, n)
                }
                if (total != size) throw IOException("Incomplete Smart Turn model")
                output.fd.sync()
            }
        }
    }

    companion object {
        const val NAME = "smart-turn-v3.2-cpu.onnx"
        const val SIZE = 8_679_182L
        const val SHA256 = "2bb026316b14a660486a75b1733cd3fbab8c2fd0314dc9af7be49f8cca967e4f"
        const val URL = "https://huggingface.co/pipecat-ai/smart-turn-v3/resolve/" +
            "f766f81d3cfdf7737ac64aad813d91bbfd56bf93/$NAME"
        private val downloadClient by lazy {
            HttpClient.client.newBuilder().followSslRedirects(false)
                .callTimeout(90, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        }
        val shared = SmartTurnModelStore()
    }
}
