package com.newoether.agora.sandbox

import android.content.Context
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.io.File
import kotlinx.coroutines.delay

/** The caller owns the shared rootfs mutation lock. */
internal class ProotProcessRunner(
    private val context: Context,
    private val rootfsDir: File,
    private val homeMountDir: File,
    private val sharedStorageHostDir: () -> File?,
) {
    private companion object {
        const val TAG = "ProotProcessRunner"
    }
    fun builder(command: String, workdir: String): ProcessBuilder {
        val home = "/home/agora"
        // Preserve native library extraction before constructing the executable command.
        try { System.loadLibrary("agora_proot") } catch (_: Throwable) {}
        val binDir = File(context.filesDir, "bin").apply { mkdirs() }
        val execFile = resolveBinary("libproot_exec.so")
        val loaderFile = resolveBinary("libproot_loader.so")
        val tallocSource = resolveBinary("libtalloc.so")
        val talloc2 = File(binDir, "libtalloc.so.2")
        if (!talloc2.exists() && tallocSource.exists()) {
            try { tallocSource.copyTo(talloc2, overwrite = true) } catch (_: Throwable) {}
        }
        val tmpDir = File(rootfsDir, "tmp").apply { mkdirs() }
        val arguments = mutableListOf(
            execFile.absolutePath, "--rootfs=${rootfsDir.absolutePath}",
            "--bind=/dev", "--bind=/proc", "--bind=/sys", "--bind=/dev/urandom:/dev/random",
            "--bind=${homeMountDir.absolutePath}:$home",
        )
        sharedStorageHostDir()?.let { arguments += "--bind=${it.absolutePath}:/mnt/shared" }
        arguments += listOf("-w", workdir.ifBlank { home }, "-0", "--link2symlink", "--kill-on-exit", "-L",
            "/bin/sh", "-c", command)
        return ProcessBuilder(arguments).redirectErrorStream(true).apply {
            environment()["LD_LIBRARY_PATH"] = "${binDir.absolutePath}:${context.applicationInfo.nativeLibraryDir}"
            environment()["PROOT_LOADER"] = loaderFile.absolutePath
            environment()["PROOT_TMP_DIR"] = tmpDir.absolutePath
            environment()["HOME"] = home
            environment()["PATH"] = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
            // Android sets TMPDIR to the app cache directory, which is outside the guest
            // rootfs; mktemp in maintainer scripts then fails before any package installs.
            environment()["TMPDIR"] = "/tmp"
            environment()["TMP"] = "/tmp"
        }
    }

    private fun resolveBinary(name: String): File {
        val systemLib = File(context.applicationInfo.nativeLibraryDir, name)
        if (systemLib.exists() && systemLib.canExecute()) return systemLib
        val binDir = File(context.filesDir, "bin").apply { mkdirs() }
        val target = File(binDir, name)
        if (!target.exists() || target.length() == 0L || !target.canExecute()) {
            extractFromApk(name, target)
        }
        if (!target.canExecute()) {
            // Self-heal: a stale non-executable copy (e.g. left behind by an in-place
            // update) must be replaced, not just chmodded — some storage mounts refuse
            // toggling the exec bit on an existing file. Re-extract from the APK.
            Log.d(TAG, "resolveBinary: $name not executable after extract; replacing copy")
            target.delete()
            extractFromApk(name, target)
        }
        Log.d(TAG, "resolveBinary: $name -> ${target.absolutePath} exists=${target.exists()} size=${if (target.exists()) target.length() else -1} exec=${target.canExecute()}")
        return target
    }

    private fun extractFromApk(name: String, target: File) {
        val apkPath = context.applicationInfo.sourceDir ?: return
        try {
            target.parentFile?.mkdirs()
            java.util.zip.ZipFile(File(apkPath)).use { zip ->
                val entry = zip.getEntry("lib/arm64-v8a/$name")
                    ?: zip.entries().asSequence().firstOrNull { it.name.endsWith("/$name") }
                    ?: return
                zip.getInputStream(entry).use { input ->
                    target.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
            target.setReadable(true, false)
            val chmodOk = target.setExecutable(true, false)
            if (!chmodOk) {
                Log.w(TAG, "extractFromApk: setExecutable($name) returned false")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "extractFromApk($name) failed: ${t.message}")
        }
    }

    /** Do not signal a recycled PID. SIGTERM lets PRoot's handler kill its traced descendants. */
    suspend fun interruptOrphan(identity: SandboxProcessIdentity) {
        if (!identity.stillMatches()) return
        val executable = runCatching { File("/proc/${identity.pid}/exe").canonicalFile }.getOrNull()
        val expected = resolveBinary("libproot_exec.so").canonicalFile
        if (!identity.stillMatches()) return
        check(executable == expected) { "Cannot verify orphan PRoot executable; rootfs access remains blocked" }
        Os.kill(identity.pid, OsConstants.SIGTERM)
        repeat(80) {
            if (!identity.stillMatches()) return
            delay(25)
        }
        check(!identity.stillMatches()) { "Orphan PRoot did not settle; rootfs access remains blocked" }
    }
}
