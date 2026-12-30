package com.newoether.agora.data

import com.newoether.agora.ActivityLanguage
import com.newoether.agora.data.repository.SettingsRepository
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsWriteOrderTest {
    private fun rapid(
        edit: SettingsRepository.() -> List<Job>,
        check: suspend (SettingsManager) -> Unit,
    ) = runTest {
        withFileSettings { manager, _ ->
            val caller = Thread.currentThread()
            val delegate = StandardTestDispatcher(testScheduler)
            val pending = ArrayDeque<Pair<CoroutineContext, Runnable>>()
            var reverse = false
            val dispatcher = object : CoroutineDispatcher() {
                override fun dispatch(context: CoroutineContext, block: Runnable) {
                    if (Thread.currentThread() == caller && reverse) pending.addFirst(context to block)
                    else delegate.dispatch(context, block)
                }
            }
            val owner = Job(coroutineContext[Job])
            try {
                val repository = SettingsRepository(manager, CoroutineScope(coroutineContext + owner + dispatcher))
                repository.awaitInitialLoad()
                reverse = true
                val jobs = repository.edit()
                reverse = false
                pending.forEach { (context, block) -> delegate.dispatch(context, block) }
                jobs.joinAll()
                check(manager)
            } finally {
                owner.cancelAndJoin()
            }
        }
    }

    @Test fun eachNotificationCategoryPersistsTheLatestGesture() = rapid({
        NotificationCategory.entries.flatMap { listOf(notifications.set(it, true), notifications.set(it, false)) }
    }) { manager ->
        assertEquals(NotificationOptions(false, false, false), manager.notificationOptions.first())
    }

    @Test fun goalSelectionSurvivesReversedDispatch() = rapid({
        listOf(plan.goalEnabled.set(true), plan.goalEnabled.set(false))
    }) { manager -> assertEquals(false, manager.plan.goalEnabled.first()) }

    @Test fun planAfterCompactSurvivesReversedDispatch() = rapid({
        listOf(plan.planAfterCompact.set(true), plan.planAfterCompact.set(false))
    }) { manager -> assertEquals(false, manager.plan.planAfterCompact.first()) }

    @Test fun delayedLanguageWriteCannotReplaceANewerImportOrReset() = runTest {
        try {
            withFileSettings { manager, context ->
                manager.application.mirrorAppLanguage("fr")
                manager.application.saveAppLanguage("zh")
                manager.application.persistMirroredLanguage("fr")
                assertEquals("zh", manager.application.appLanguage.first())
                manager.resetPortableSettingsForImport()
                manager.application.persistMirroredLanguage("zh")
                assertEquals("system", manager.application.appLanguage.first())
                assertEquals("system", ActivityLanguage.readPersisted(context))
            }
        } finally {
            ActivityLanguage.resetForTest()
        }
    }

    @Test fun immediateLanguageMirrorAndDurableLanguageAgreeAfterRapidTaps() {
        try {
            rapid({
                listOf(application.setAppLanguage("fr"), application.setAppLanguage("de"),
                    application.setAppLanguage("zh")).also { assertEquals("zh", application.selectedLanguage()) }
            }) { manager ->
                assertEquals("zh", manager.application.appLanguage.first())
                assertEquals("zh", ActivityLanguage.readPersisted(manager.context))
            }
        } finally {
            ActivityLanguage.resetForTest()
        }
    }
}
