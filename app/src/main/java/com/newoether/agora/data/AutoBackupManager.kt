package com.newoether.agora.data

import android.app.NotificationManager
import android.os.Build
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import com.newoether.agora.MainActivity
import com.newoether.agora.R
import com.newoether.agora.util.DebugLog
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class BackupResult { NOT_DUE, SUCCESS, FAILED }

internal fun shouldInspectBackupHistory(config: BackupSettingsSnapshot, history: Boolean): Boolean =
    config.lastBackup == 0L || (!history && config.hadHistory != false && "conversations" in config.categories.split(','))

internal fun canPruneBackup(config: BackupSettingsSnapshot, history: Boolean, conversations: Int): Boolean =
    config.review.isEmpty() && ("conversations" !in config.categories.split(',') || (history && conversations > 0))

class AutoBackupManager(
    private val context: Context,
    private val settingsManager: SettingsManager,
    private val memoryManager: MemoryManager,
    private val skillManager: SkillManager,
    private val hasHistory: suspend () -> Boolean = { error("Missing backup history probe") },
) {
    companion object {
        /** Startup and periodic workers must recheck eligibility under the same lock. */
        private val backupMutex = Mutex()
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "auto_backup"
    }

    // ── Public API ────────────────────────────────────────────

    /**
     * Check if a backup is due and perform it if so.
     * Safe to call concurrently from any thread/coroutine — companion Mutex
     * guarantees exactly one backup runs at a time across all instances.
     */
    suspend fun checkAndBackup(): BackupResult = backupMutex.withLock {
        val config = try {
            settingsManager.backupPreferenceStore.snapshot()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            DebugLog.e("AutoBackup", "Backup settings unavailable", error)
            return BackupResult.FAILED
        }
        val now = System.currentTimeMillis()
        if (!config.due(now)) return BackupResult.NOT_DUE
        val history = try {
            val present = hasHistory()
            if (needsReview(config, present)) return BackupResult.NOT_DUE
            present
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            DebugLog.e("AutoBackup", "Cannot verify backup history", error)
            return BackupResult.FAILED
        }
        val backup = performBackup(config) ?: return BackupResult.FAILED
        try {
            if (config.hadHome && backup.export.homeFiles == 0 && config.review.isEmpty()) {
                // Keep the new chat snapshot, but do not rotate out the last populated workspace.
                settingsManager.backupPreferenceStore.updateRecoveryReview("", "paused")
                return BackupResult.SUCCESS
            }
            settingsManager.backupPreferenceStore.saveLastBackupTimestamp(now, history, backup.export.homeFiles)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // The file is already published. Preserve previous backups until a recorded success.
            DebugLog.e("AutoBackup", "Could not record the completed backup", error)
            return BackupResult.FAILED
        }
        if (backup.export.missingResourceCount > 0) {
            sendMissingResourceNotification(backup.export.missingResourceCount)
        } else if (canPruneBackup(config, history, backup.export.totalConversations)) {
            withContext(Dispatchers.IO) { cleanupOldBackups(backup, config) }
        }
        BackupResult.SUCCESS
    }

    /** Shared by the launcher and the worker. A detected reset stays latched across restarts. */
    internal suspend fun recoveryPending(): Boolean = withContext(Dispatchers.IO) {
        backupMutex.withLock {
            val config = settingsManager.backupPreferenceStore.snapshot()
            needsReview(config, hasHistory())
        }
    }

    private suspend fun needsReview(config: BackupSettingsSnapshot, history: Boolean): Boolean {
        if (config.review.isNotEmpty()) return config.review == "paused"
        if (!shouldInspectBackupHistory(config, history)) return false
        val found = withContext(Dispatchers.IO) {
            val stored = config.directory.trim()
            val entries = when {
                stored.startsWith("content://") -> SafBackupTarget(context, Uri.parse(stored)).entries()
                stored.isEmpty() || stored == SettingsBackupPreferenceStore.DEFAULT_DIRECTORY ->
                    FileBackupTarget(defaultBackupDir()).entries()
                else -> FileBackupTarget(File(stored)).entries()
            }
            newestCompleteBackup(entries) != null || (stored.isNotEmpty() &&
                stored != SettingsBackupPreferenceStore.DEFAULT_DIRECTORY &&
                newestCompleteBackup(FileBackupTarget(defaultBackupDir()).entries()) != null)
        }
        if (found) settingsManager.backupPreferenceStore.updateRecoveryReview("", "paused")
        return found
    }

    internal suspend fun resumeAfterReview() = backupMutex.withLock {
        settingsManager.backupPreferenceStore.updateRecoveryReview("paused", "reviewed")
    }

    // Worker preflight only. Read failures propagate so WorkManager can retry.
    suspend fun isBackupDue(): Boolean =
        settingsManager.backupPreferenceStore.snapshot().let { it.review != "paused" && it.due(System.currentTimeMillis()) }

    // ── Private ───────────────────────────────────────────────

    private data class BackupOutcome(
        val export: DataExporter.ExportResult,
        val target: AutoBackupTarget,
        val filename: String,
    )

    private suspend fun performBackup(config: BackupSettingsSnapshot): BackupOutcome? =
        withContext(Dispatchers.IO) {
            try {
                val target = resolveBackupTarget(config.directory.trim()) ?: return@withContext null
                val baseline = target.baseline()
                try {
                    exportBackup(target, baseline, config.categories)
                } finally {
                    target.releaseBaseline(baseline)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.e("AutoBackup", "Backup failed", e)
                sendFailureNotification(e.localizedMessage ?: "Auto backup failed")
                null
            }
        }

    private suspend fun exportBackup(
        target: AutoBackupTarget,
        baseline: File?,
        selection: String,
    ): BackupOutcome? {
        val categoryKeys = selection
            .split(",").map { it.trim() }.filter { it.isNotBlank() }.toSet()

        val categories = categoryKeys
            .mapNotNull { DataExporter.ExportCategory.fromManifestKey(it) }
            .toSet()

        if (categories.isEmpty()) return null

        // Honor the user's auto-backup category selection, including API keys (the dialog
        // shows an explicit warning when that box is checked).
        val includeApiKeys = DataExporter.ExportCategory.API_KEYS in categories

        val exporter = DataExporter(
            context,
            settingsManager,
            memoryManager,
            skillManager,
        )
        val sdf = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
        val filename = "Agora_backup_${sdf.format(Date())}.agora"

        var result: DataExporter.ExportResult? = null
        suspend fun writeWith(baselineFile: File?): Boolean = target.write(filename) { uri ->
            result = exporter.export(
                uri = uri,
                categories = categories,
                includeApiKeys = includeApiKeys,
                baselineFile = baselineFile,
                onProgress = {},
            )
        }
        val startedAt = System.currentTimeMillis()
        val written = try {
            writeWith(baseline)
        } catch (damaged: BaselineDamagedException) {
            // The partial file is already gone; rebuild everything instead of reusing bad bytes.
            DebugLog.w("AutoBackup", "Baseline damaged, rebuilding without it: ${damaged.message}")
            result = null
            writeWith(null)
        }
        val export = result.takeIf { written }
        if (export == null) {
            sendFailureNotification("Failed to finalize backup file")
            return null
        }
        DebugLog.d(
            "AutoBackup",
            "Backup created in ${System.currentTimeMillis() - startedAt} ms " +
                "(candidate=${baseline != null}, accepted=${export.baselineAccepted}, " +
                "reused=${export.reusedConversations}/${export.totalConversations})",
        )
        return BackupOutcome(export, target, filename)
    }

    private fun resolveBackupTarget(stored: String): AutoBackupTarget? {
        // Storage Access Framework tree picked in settings.
        if (stored.startsWith("content://")) {
            val tree = runCatching { SafBackupTarget(context, Uri.parse(stored)) }.getOrNull()
            if (tree != null && runCatching { tree.entries() }.isSuccess) return tree
            return backupDirectoryUnavailable()
        }

        // Filesystem path
        if (stored.isNotEmpty() && stored != SettingsBackupPreferenceStore.DEFAULT_DIRECTORY) {
            val target = FileBackupTarget(File(stored))
            if (target.prepare()) return target
        }

        // Fallback for this run only: rewriting the setting would erase the user's choice (#211).
        val fallback = FileBackupTarget(defaultBackupDir())
        if (fallback.prepare()) return fallback

        return backupDirectoryUnavailable()
    }

    private fun backupDirectoryUnavailable(): AutoBackupTarget? {
        sendFailureNotification("Backup directory unavailable")
        return null
    }

    private fun defaultBackupDir(): File {
        return File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "Agora/Backup"
        )
    }

    private fun cleanupOldBackups(backup: BackupOutcome, config: BackupSettingsSnapshot) {
        if (!config.deleteEnabled || config.maxCount <= 0) return
        val entries = runCatching { backup.target.entries() }.getOrElse { error ->
            DebugLog.e("AutoBackup", "Failed to list backups for cleanup", error)
            return
        }
        backupCleanupCandidates(entries, backup.filename, config.maxCount).forEach(backup.target::delete)
    }

    private fun sendFailureNotification(message: String) {
        sendNotification(
            title = context.getString(R.string.auto_backup_failed_title),
            message = message,
        )
    }

    private fun sendMissingResourceNotification(count: Int) {
        sendNotification(
            title = context.getString(R.string.auto_backup_title),
            message = context.getString(R.string.auto_backup_missing_resources, count),
        )
    }

    private fun sendNotification(title: String, message: String) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = android.app.NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.auto_backup_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply { description = context.getString(R.string.auto_backup_channel_description) }
                nm.createNotificationChannel(channel)
            }

            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            nm.notify(
                NOTIFICATION_ID,
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(title)
                    .setContentText(message)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setAutoCancel(true)
                    .setContentIntent(pending)
                    .build()
            )
        } catch (e: Exception) {
            DebugLog.e("AutoBackup", "Failed to show notification", e)
        }
    }
}
