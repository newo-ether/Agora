package com.newoether.agora

import android.app.Application
import android.content.Context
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ActivityLanguageTest {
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
    fun settingsManagerSaveAndResetMirrorAppLanguageForColdStart() = runBlocking {
        val manager = SettingsManager(context)
        manager.saveAppLanguage("zh")
        ActivityLanguage.resetForTest()

        val localizedLaunch = ActivityLanguage()
        val localizedContext = localizedLaunch.attach(context)
        assertEquals("zh", localizedContext.resources.configuration.locales[0].language)
        assertFalse(localizedLaunch.needsReattach(context, manager.appLanguage))

        manager.resetPortableSettingsForImport()
        ActivityLanguage.resetForTest()

        val resetLaunch = ActivityLanguage()
        resetLaunch.attach(context)
        assertEquals("system", ActivityLanguage.readPersisted(context))
        assertFalse(resetLaunch.needsReattach(context, manager.appLanguage))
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
}
