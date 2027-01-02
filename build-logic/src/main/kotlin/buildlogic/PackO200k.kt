package buildlogic

import java.security.MessageDigest
import java.util.Base64
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/** Keep the upstream text auditable. Only losslessly packed, rank-ordered bytes go into assets. */
@CacheableTask
abstract class PackO200k : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val vocabulary: RegularFileProperty

    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @TaskAction
    fun pack() {
        val source = vocabulary.get().asFile.readText().replace("\r\n", "\n")
        val sha = MessageDigest.getInstance("SHA-256").digest(source.toByteArray())
        check(sha.joinToString("") { "%02x".format(it) } ==
            "446a9538cb6c348e3516120d7c08b09f57c36495e2acfffe59a5bf8b0cfb1a2d") {
            "Unexpected o200k_base vocabulary"
        }
        val output = assets.file("tokenizers/o200k_base.bin").get().asFile
        output.parentFile.mkdirs()
        output.outputStream().buffered().use { stream ->
            val decoder = Base64.getDecoder()
            source.removeSuffix("\n").lineSequence().forEachIndexed { rank, line ->
                check(line.substringAfter(' ').toInt() == rank)
                val token = decoder.decode(line.substringBefore(' '))
                check(token.size in 1..255)
                stream.write(token.size)
                stream.write(token)
            }
        }
    }
}
