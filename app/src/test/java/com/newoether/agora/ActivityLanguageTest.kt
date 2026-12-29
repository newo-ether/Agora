package com.newoether.agora

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Looper
import com.newoether.agora.data.SettingsManager
import java.io.IOException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ActivityLanguageTest {
    class UpgradeActivity : Activity() {
        var recreations = 0
        override fun recreate() {
            recreations++
        }
    }

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        ActivityLanguage.resetForTest()
        context.getSharedPreferences("agora_app_language", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun readFailureKeepsBaseAndChangedLanguageReattachesOnlyOnce() = runBlocking {
        val initial = ActivityLanguage()
        initial.attach(context)
        assertFalse(initial.needsReattach(context, flow { throw IOException("unavailable") }))
        assertTrue(initial.needsReattach(context, flowOf("zh")))

        val localized = ActivityLanguage()
        val localizedContext = localized.attach(context)
        assertEquals("zh", localizedContext.resources.configuration.locales[0].language)
        assertFalse(localized.needsReattach(context, flowOf("zh")))

        assertTrue(localized.needsReattach(context, flowOf("system")))
        val systemAgain = ActivityLanguage()
        systemAgain.attach(context)
        assertFalse(systemAgain.needsReattach(context, flowOf("system")))
    }

    @Test
    fun coldStartReadsPersistedMirrorWithoutReattach() = runBlocking {
        ActivityLanguage.persist(context, "ja")
        // Simulate a cold process start where the in-memory cache is empty.
        ActivityLanguage.resetForTest()

        val coldLaunch = ActivityLanguage()
        val attachedContext = coldLaunch.attach(context)
        assertEquals("ja", attachedContext.resources.configuration.locales[0].language)
        assertFalse(coldLaunch.needsReattach(context, flowOf("ja")))
    }

    @Test
    fun polishColdStartPreservesTheAgentNameAndSelectsTheRightFileCount() = runBlocking {
        ActivityLanguage.persist(context, "pl")
        ActivityLanguage.resetForTest()
        val launch = ActivityLanguage()
        val localized = launch.attach(context)
        assertEquals("pl", localized.resources.configuration.locales[0].language)
        assertFalse(launch.needsReattach(context, flowOf("pl")))
        val busy = localized.getString(R.string.remote_session_busy, "OpenCode")
        assertTrue(busy.contains("OpenCode"))
        assertFalse(busy.contains("Codex"))
        fun files(n: Int) = localized.resources.getQuantityString(R.plurals.tool_read_files_count, n, n)
        assertEquals("Odczytano 1 plik", files(1))
        assertEquals("Odczytano 2 pliki", files(2))
        assertEquals("Odczytano 12 plików", files(12))
        assertEquals("Odczytano 22 pliki", files(22))
    }

    @Test
    fun settingsManagerSaveAndResetMirrorAppLanguageForColdStart() = runBlocking {
        val manager = SettingsManager(context)
        manager.application.saveAppLanguage("zh")
        ActivityLanguage.resetForTest()

        val localizedLaunch = ActivityLanguage()
        val localizedContext = localizedLaunch.attach(context)
        assertEquals("zh", localizedContext.resources.configuration.locales[0].language)
        assertFalse(localizedLaunch.needsReattach(context, manager.application.appLanguage))

        manager.resetPortableSettingsForImport()
        ActivityLanguage.resetForTest()

        val resetLaunch = ActivityLanguage()
        resetLaunch.attach(context)
        assertEquals("system", ActivityLanguage.readPersisted(context))
        assertFalse(resetLaunch.needsReattach(context, manager.application.appLanguage))
    }

    @Test
    fun upgradeFromMissingMirrorMigratesOnceThenColdStartsWithoutReattach() = runBlocking {
        val firstLaunchAfterUpgrade = ActivityLanguage()
        firstLaunchAfterUpgrade.attach(context)
        assertTrue(firstLaunchAfterUpgrade.needsReattach(context, flowOf("fr")))

        ActivityLanguage.resetForTest()
        val nextColdLaunch = ActivityLanguage()
        val nextContext = nextColdLaunch.attach(context)
        assertEquals("fr", nextContext.resources.configuration.locales[0].language)
        assertFalse(nextColdLaunch.needsReattach(context, flowOf("fr")))
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    fun upgradeReattachesOnceAfterTheSplashAllowsAnActualDraw() {
        val controller = Robolectric.buildActivity(UpgradeActivity::class.java).setup()
        try {
            val activity = controller.get()
            val observer = activity.window.decorView.viewTreeObserver
            val language = ActivityLanguage()
            language.attach(context)
            assertTrue(runBlocking { language.needsReattach(context, flowOf("fr")) })
            language.reattachAfterDraw(activity)
            observer.dispatchOnPreDraw()
            assertEquals(0, activity.recreations)
            observer.dispatchOnDraw()
            observer.dispatchOnDraw()
            assertEquals(0, activity.recreations)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, activity.recreations)
            observer.dispatchOnDraw()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, activity.recreations)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    fun finishingDuringUpgradeDrawCancelsReattach() {
        val controller = Robolectric.buildActivity(UpgradeActivity::class.java).setup()
        try {
            val activity = controller.get()
            ActivityLanguage().reattachAfterDraw(activity)
            activity.window.decorView.viewTreeObserver.dispatchOnDraw()
            activity.finish()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, activity.recreations)
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
