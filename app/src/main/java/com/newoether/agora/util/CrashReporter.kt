package com.newoether.agora.util

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * Anonymous, opt-in crash reporting.
 *
 * On an uncaught exception we persist a single pending report to disk and then let the
 * platform's default handler terminate the process normally. On the next launch the UI
 * detects the pending report and offers the user a one-tap, opt-in submission to
 * [ENDPOINT]; nothing is ever sent without that explicit action.
 *
 * The report carries only a stack trace plus coarse, non-identifying environment data
 * (package name, app version, Android API level, device model) — no user content, no device IDs.
 */
object CrashReporter {

    /** Cloudflare-fronted public endpoint. The origin server address is never referenced here. */
    private const val ENDPOINT = "https://newoether.com/crash"
    private const val DIR = "crash"
    private const val FILE = "pending.json"
    private const val MAX_TRACE_CHARS = 60_000
    private const val FRAME_FORMAT = "frames-v1"
    private val typeName = Regex("[a-zA-Z_$][a-zA-Z0-9_$.]{0,255}")
    private val methodName = Regex("[a-zA-Z0-9_$<>-]{1,256}")

    /** Coarse, non-identifying app identity captured once at install time. */
    private data class AppInfo(val versionName: String, val versionCode: Long, val packageName: String)

    @Volatile private var appInfo: AppInfo = AppInfo("?", 0, "")

    /** Rolling diagnostic trail attached to crash reports. Helps pin down crashes we can't
     *  reproduce locally (e.g. the foreground-service start-in-time timeout) by recording
     *  what happened just before, with timestamps. No user content — only coarse event tags. */
    private const val MAX_BREADCRUMBS = 60
    private val breadcrumbs = ConcurrentLinkedDeque<String>()
    private val eventTags = setOf(
        "generate", "FGS.acquire", "FGS.start", "FGS.startForegroundService",
        "FGS.stop", "FGS.release", "FGS.onCreate", "FGS.startForeground",
        "FGS.onStartCommand", "FGS.onDestroy", "FGS.destroy", "FGS.stopSelfResult", "FGS.onTimeout", "FGS.denied",
    )

    /** Append a timestamped breadcrumb to the diagnostic trail (thread-safe, bounded). */
    fun note(message: String) {
        val tag = message.substringBefore(' ')
        if (tag !in eventTags) return
        breadcrumbs.addLast("${System.currentTimeMillis()} $tag")
        while (breadcrumbs.size > MAX_BREADCRUMBS) breadcrumbs.pollFirst()
    }

    /**
     * Registers the global uncaught-exception handler. Call once, as early as possible
     * (Application.onCreate), so crashes during startup are captured too.
     */
    fun install(context: Context) {
        appInfo = readAppInfo(context)
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { writeReport(appContext, throwable) }
            // Always chain to the platform handler so the process dies as it normally would.
            previous?.uncaughtException(thread, throwable)
        }
    }

    /** Returns the pending crash report JSON, or null if none is waiting. */
    fun pendingReport(context: Context): String? {
        val f = reportFile(context)
        if (!f.exists() || f.length() == 0L) return null
        return runCatching { publicReport(f.readText(), context.packageName).toString() }.getOrNull()
    }

    /** Discards the pending report (after the user submits or dismisses it). */
    fun clear(context: Context) {
        runCatching { reportFile(context).delete() }
    }

    /**
     * POSTs the given report JSON and returns acceptance plus optional response content.
     * Must be called off the main thread (it performs blocking network I/O).
     */
    fun submit(reportJson: String, packageName: String): SubmissionResponse {
        val payload = runCatching {
            submissionPayload(reportJson, packageName)
        }.getOrElse { return SubmissionResponse(false) }
        return submitFeedback(ENDPOINT, payload)
    }

    // The expandable preview, Copy and the POST body all use the same field projection.
    internal fun submissionPayload(reportJson: String, packageName: String): String =
        publicReport(reportJson, packageName).apply { remove("traceFormat") }.toString(2)

    // Pre-upgrade printStackTrace output interleaves frames with arbitrary multiline
    // messages. Only the leading exception class can be recovered unambiguously.
    private fun publicReport(raw: String, packageName: String): JSONObject {
        val source = JSONObject(raw)
        val trace = source.getString("trace")
        val current = source.optString("traceFormat") == FRAME_FORMAT
        return JSONObject().apply {
            put("packageName", packageName)
            for (key in listOf("appVersion", "versionCode", "androidApi", "androidRelease", "device", "ts")) {
                put(key, source.opt(key))
            }
            if (current) {
                put("traceFormat", FRAME_FORMAT)
                put("trace", trace)
                put("breadcrumbs", source.optJSONArray("breadcrumbs"))
            } else {
                val type = trace.lineSequence().first().substringBefore(':')
                put("trace", type.takeIf(typeName::matches) ?: "Throwable")
            }
        }
    }

    // Do not call Throwable.toString, read exception messages, or include source file
    // names. Those may contain request bodies, credentials or local paths.
    private fun diagnosticTrace(error: Throwable): String = buildString {
        val seen = IdentityHashMap<Throwable, Boolean>()
        var cause: Throwable? = error
        while (cause != null && seen.size < 16 && length < MAX_TRACE_CHARS) {
            if (seen.put(cause, true) != null) break
            if (isNotEmpty()) append("Caused by: ")
            appendLine(cause.javaClass.name.takeIf(typeName::matches) ?: "Throwable")
            for (frame in cause.stackTrace) {
                if (length >= MAX_TRACE_CHARS) break
                if (!typeName.matches(frame.className) || !methodName.matches(frame.methodName)) continue
                append("\tat ").append(frame.className).append('.').append(frame.methodName)
                append("(SourceFile:").append(frame.lineNumber).appendLine(')')
            }
            cause = cause.cause
        }
    }.take(MAX_TRACE_CHARS)

    internal fun writeReport(context: Context, throwable: Throwable) {
        val json = JSONObject().apply {
            put("packageName", appInfo.packageName)
            put("traceFormat", FRAME_FORMAT)
            put("trace", diagnosticTrace(throwable))
            put("appVersion", appInfo.versionName)
            put("versionCode", appInfo.versionCode)
            put("androidApi", Build.VERSION.SDK_INT)
            put("androidRelease", Build.VERSION.RELEASE)
            put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("ts", System.currentTimeMillis())
            put("breadcrumbs", JSONArray(breadcrumbs.toList()))
        }
        val dir = File(context.filesDir, DIR).apply { mkdirs() }
        File(dir, FILE).writeText(json.toString())
    }

    private fun reportFile(context: Context): File = File(File(context.filesDir, DIR), FILE)

    @Suppress("DEPRECATION")
    private fun readAppInfo(context: Context): AppInfo = runCatching {
        val pi = context.packageManager.getPackageInfo(context.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode
        else pi.versionCode.toLong()
        AppInfo(pi.versionName ?: "?", code, context.packageName)
    }.getOrDefault(AppInfo("?", 0, context.packageName))
}
