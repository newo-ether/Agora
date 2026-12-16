package com.newoether.agora

import android.content.Context
import com.newoether.agora.util.DebugLog
import com.newoether.agora.util.appLocaleFor
import com.newoether.agora.util.withAppLocale
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Main-thread process cache. A cold launch uses system resources until DataStore is ready. */
internal class ActivityLanguage {
    private companion object {
        var cached = "system"
    }

    private val attached = cached

    fun attach(base: Context): Context {
        Locale.setDefault(appLocaleFor(attached) ?: base.resources.configuration.locales[0])
        return base.withAppLocale(attached)
    }

    suspend fun needsReattach(languages: Flow<String>): Boolean {
        val language = try {
            withContext(Dispatchers.IO) { languages.first() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            DebugLog.e("MainActivity", "App language unavailable", failure)
            return false
        }
        cached = language
        return language != attached
    }
}
