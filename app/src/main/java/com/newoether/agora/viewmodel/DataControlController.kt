package com.newoether.agora.viewmodel

import com.newoether.agora.data.MemoryManager
import com.newoether.agora.data.SkillManager
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.util.DebugLog
import com.newoether.agora.data.StorageReport
import com.newoether.agora.data.local.UsageLedgerRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.isActive
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Owns Data Control counts and the automatic-backup/delete settings lifecycle. */
class DataControlController internal constructor(
    private val conversations: ConversationRepository,
    private val memory: MemoryManager,
    private val skills: SkillManager,
    private val settings: SettingsRepository,
    val backup: AutoBackupSettings,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val storageReportSource: (suspend () -> StorageReport)? = null,
    /** Last persisted Storage report, shown dimmed while the first scan of a process runs. */
    private val storageCachedSource: (suspend () -> StorageReport?)? = null,
    private val usageRowsSource: (suspend () -> List<UsageLedgerRow>)? = null,
) {
    private val _usageRows = MutableStateFlow<List<UsageLedgerRow>?>(null)
    /** Raw usage ledger rows; the page aggregates them for the local time zone. */
    val usageRows: StateFlow<List<UsageLedgerRow>?> = _usageRows.asStateFlow()

    private val _usageRefreshing = MutableStateFlow(false)
    val usageRefreshing: StateFlow<Boolean> = _usageRefreshing.asStateFlow()
    private val usagePending = AtomicBoolean()

    /** Collapse writes during a ledger read into one more pass, including writes during completion. */
    fun refreshUsage() {
        if (usageRowsSource == null) return
        usagePending.set(true)
        drainUsage()
    }

    private fun drainUsage() {
        val source = usageRowsSource ?: return
        if (!_usageRefreshing.compareAndSet(false, true)) return
        scope.launch(ioDispatcher) {
            while (isActive && usagePending.getAndSet(false)) {
                try {
                    _usageRows.value = source()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    DebugLog.e("DataControl", "Usage query failed", error)
                }
            }
        }.invokeOnCompletion {
            _usageRefreshing.value = false
            // The last loop check and releasing ownership are separate atomic operations.
            if (scope.isActive && usagePending.get()) drainUsage()
        }
    }

    private val _storageReport = MutableStateFlow<StorageReport?>(null)
    /** Last Storage page report; kept for the process so re-entry shows it at once. */
    val storageReport: StateFlow<StorageReport?> = _storageReport.asStateFlow()

    private val _storageRefreshing = MutableStateFlow(false)
    val storageRefreshing: StateFlow<Boolean> = _storageRefreshing.asStateFlow()

    /** Recomputes the Storage report in the background; a running refresh is reused. */
    fun refreshStorage() {
        val source = storageReportSource ?: return
        if (!_storageRefreshing.compareAndSet(false, true)) return
        scope.launch(ioDispatcher) {
            try {
                if (_storageReport.value == null) {
                    // The cache reader already treats an unreadable file as no cache.
                    storageCachedSource?.invoke()?.let { cached ->
                        if (_storageReport.value == null) _storageReport.value = cached
                    }
                }
                _storageReport.value = source()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                DebugLog.e("DataControl", "Storage report failed", error)
            }
        }.invokeOnCompletion { _storageRefreshing.value = false }
    }

    private val _conversationCount = MutableStateFlow(0)
    val conversationCount: StateFlow<Int> = _conversationCount.asStateFlow()

    private val _memoryCount = MutableStateFlow(0)
    val memoryCount: StateFlow<Int> = _memoryCount.asStateFlow()

    private val _systemPromptCount = MutableStateFlow(0)
    val systemPromptCount: StateFlow<Int> = _systemPromptCount.asStateFlow()

    fun refreshCounts() {
        scope.launch(ioDispatcher) {
            _conversationCount.value = conversations.visibleConversationCount()
            _memoryCount.value = memory.listFiles().size +
                skills.listFiles().size +
                (if (memory.getActiveMemory().isNotEmpty()) 1 else 0)
            _systemPromptCount.value = settings.getSystemPrompts().size
        }
    }
}
