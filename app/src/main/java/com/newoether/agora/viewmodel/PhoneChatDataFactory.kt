package com.newoether.agora.viewmodel

import android.app.Application
import com.newoether.agora.automation.AutomationExecutionGate
import com.newoether.agora.automation.ConversationExecutionCoordinator
import com.newoether.agora.automation.LoopManager
import com.newoether.agora.automation.TaskManager
import com.newoether.agora.data.MemoryManager
import com.newoether.agora.data.SettingsManager
import com.newoether.agora.data.SkillManager
import com.newoether.agora.data.local.ChatDao
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.ConversationSettingsTransferCoordinator
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.util.SnackbarEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The import barrier uses the same task and loop owners the phone controls. */
internal class PhoneAutomation(
    val tasks: TaskManager,
    private val loops: LoopManager,
    val executions: ConversationExecutionCoordinator,
    val importGate: AutomationExecutionGate,
) {
    suspend fun quiesce() {
        tasks.cancelAllExecutionsForImport()
        loops.cancelAllExecutionsForImport()
    }

    fun selectedLoop(id: StateFlow<String?>, scope: CoroutineScope) = SelectedChatLoop(id, loops, scope)
}

internal class SelectedChatLoop(
    private val currentConversationId: StateFlow<String?>,
    private val loopManager: LoopManager,
    private val scope: CoroutineScope,
) {
    val currentLoop: StateFlow<com.newoether.agora.data.local.LoopEntity?> =
        loopManager.observeCurrentLoop(currentConversationId, scope)
    val runningLoopConversationIds: StateFlow<Set<String>> get() = loopManager.runningConversationIds

    fun stopCurrentLoop() {
        val id = currentConversationId.value ?: return
        scope.launch { loopManager.stopLoop(id) }
    }
}

/** Raw DAO and bulk stores never reach the phone message commands or UI. */
internal class PhoneChatDataFactory(
    private val database: ChatDatabase,
    private val chatDao: ChatDao,
    private val settingsManager: SettingsManager,
    val memoryManager: MemoryManager,
    val skillManager: SkillManager,
    val transfers: ConversationSettingsTransferCoordinator,
    private val autoBackupSettings: AutoBackupSettings,
) {
    fun storage(
        application: Application,
        conversationRepository: ConversationRepository,
        settingsRepository: SettingsRepository,
        scope: CoroutineScope,
    ) = DataControlController(
        conversations = conversationRepository,
        memory = memoryManager,
        skills = skillManager,
        settings = settingsRepository,
        backup = autoBackupSettings,
        scope = scope,
        storageReportSource = {
            com.newoether.agora.data.StorageUsageCalculator(application, database).compute()
        },
        storageCachedSource = {
            com.newoether.agora.data.StorageUsageCalculator(application, database).cachedReport()
        },
        usageRowsSource = { database.usageLedgerDao().all() },
    )

    fun importExport(
        application: Application,
        conversations: ConversationRepository,
        automation: PhoneAutomation,
        scope: CoroutineScope,
        notify: suspend (SnackbarEvent) -> Unit,
        refreshCounts: suspend () -> Unit,
    ) = ImportExportManager(
        app = application,
        conversations = conversations,
        database = database,
        chatDao = chatDao,
        settingsManager = settingsManager,
        memoryManager = memoryManager,
        skillManager = skillManager,
        conversationSettingsTransfers = transfers,
        scope = scope,
        emitSnackbar = notify,
        onDataChanged = refreshCounts,
        automation = RestoreAutomation(
            automationExecutionGate = automation.importGate,
            quiesceAutomation = automation::quiesce,
            resumeAutomationScheduling = automation.tasks::refreshSchedulingAfterImport,
        ),
    )
}
