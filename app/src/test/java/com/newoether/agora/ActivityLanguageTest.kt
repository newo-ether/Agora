package com.newoether.agora

import android.app.Application
import java.io.IOException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ActivityLanguageTest {
    @Test
    fun readFailureKeepsBaseAndChangedLanguageReattachesOnlyOnce() = runBlocking {
        val initial = ActivityLanguage()
        assertFalse(initial.needsReattach(flow { throw IOException("unavailable") }))
        assertTrue(initial.needsReattach(flowOf("zh")))
        val localized = ActivityLanguage()
        assertFalse(localized.needsReattach(flowOf("zh")))
        assertTrue(localized.needsReattach(flowOf("system")))
        assertFalse(ActivityLanguage().needsReattach(flowOf("system")))
    }
}
