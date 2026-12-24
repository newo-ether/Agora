package com.newoether.agora

import android.app.Activity
import android.content.Context
import android.view.ViewTreeObserver
import androidx.core.view.doOnAttach
import com.newoether.agora.util.DebugLog
import com.newoether.agora.util.appLocaleFor
import com.newoether.agora.util.withAppLocale
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Synchronous process and SharedPreferences mirror for the saved app language.
 *
 * `attachBaseContext` reads this lightweight mirror directly so cold launches with a non-system
 * language apply the right locale immediately without blocking on DataStore or calling `recreate()`
 * under the splash screen.
 */
internal class ActivityLanguage {
    companion object {
        private const val PREFS_NAME = "agora_app_language"
        private const val KEY_APP_LANGUAGE = "app_language"

        @Volatile
        private var cached: String? = null

        fun persist(context: Context, language: String) {
            cached = language
            runCatching {
                val prefs = (context.applicationContext ?: context)
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                if (prefs.getString(KEY_APP_LANGUAGE, "system") != language) {
                    prefs.edit().putString(KEY_APP_LANGUAGE, language).apply()
                }
            }
        }

        fun readPersisted(context: Context): String {
            cached?.let { return it }
            val stored = runCatching {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_APP_LANGUAGE, null)
            }.getOrNull() ?: "system"
            cached = stored
            return stored
        }

        internal fun resetForTest() {
            cached = null
        }
    }

    private var attached: String = cached ?: "system"

    fun attach(base: Context): Context {
        attached = readPersisted(base)
        Locale.setDefault(appLocaleFor(attached) ?: base.resources.configuration.locales[0])
        return base.withAppLocale(attached)
    }

    suspend fun needsReattach(context: Context, languages: Flow<String>): Boolean {
        val language = try {
            withContext(Dispatchers.IO) { languages.first() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            DebugLog.e("MainActivity", "App language unavailable", failure)
            return false
        }
        persist(context, language)
        return language != attached
    }

    // An upgrade can have a DataStore language but no mirror yet. Releasing the splash
    // condition only permits the next draw. Relaunching before that traversal finishes
    // can leave the system splash covering the replacement activity (#271).
    fun reattachAfterDraw(activity: Activity) {
        activity.window.decorView.doOnAttach { decor ->
            val observer = decor.viewTreeObserver
            observer.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
                private var posted = false

                override fun onDraw() {
                    if (posted) return
                    posted = true
                    // Draw listeners must be removed outside the draw dispatch.
                    decor.post {
                        if (observer.isAlive) observer.removeOnDrawListener(this)
                        if (decor.isAttachedToWindow && !activity.isFinishing && !activity.isDestroyed) {
                            activity.recreate()
                        }
                    }
                }
            })
            decor.invalidate()
        }
    }
}
