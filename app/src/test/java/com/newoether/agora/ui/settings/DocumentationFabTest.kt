package com.newoether.agora.ui.settings

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.newoether.agora.ui.theme.AgoraTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w400dp-h900dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DocumentationFabTest {
    @get:Rule val compose = createComposeRule()

    @Test fun missingOrBlockedBrowserOffersToCopyOnlyAfterAnExplicitTap() {
        var blocked = false
        var opened: Intent? = null
        lateinit var clipboard: ClipboardManager
        compose.setContent {
            val context = LocalContext.current
            clipboard = requireNotNull(context.getSystemService(ClipboardManager::class.java))
            val unavailable = object : ContextWrapper(context) {
                override fun startActivity(intent: Intent) {
                    opened = intent
                    if (blocked) throw SecurityException()
                    throw ActivityNotFoundException()
                }
            }
            CompositionLocalProvider(LocalContext provides unavailable) {
                AgoraTheme { DocumentationFab("remote.md") }
            }
        }
        val url = documentationUrl(Locale.ENGLISH, "remote.md")
        val prior = clipboard.primaryClip
        compose.onNodeWithText("Documentation").performClick()
        compose.onNodeWithText("No Browser Available").assertIsDisplayed()
        compose.onNodeWithText(url).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle {
            assertEquals(Intent.ACTION_VIEW, opened?.action)
            assertEquals(url, opened?.dataString)
            assertEquals(prior, clipboard.primaryClip)
            blocked = true
        }
        compose.onNodeWithText("Documentation").performClick()
        compose.onNodeWithText("Copy Link").performClick()
        compose.runOnIdle { assertEquals(url, clipboard.primaryClip?.getItemAt(0)?.text?.toString()) }
    }

    @Test fun helpOpensTheCurrentPageInTheSelectedLanguage() {
        val prefixes = mapOf(
            "pl" to "pl/", "pl-PL" to "pl/", "de-DE" to "de/", "vi-VN" to "vi/",
            "ar" to "ar/", "es" to "es/", "fr" to "fr/", "ko" to "ko/", "ru" to "ru/",
            "ja" to "ja/", "pt-PT" to "pt-BR/", "pt-BR" to "pt-BR/", "zh-CN" to "zh/",
            "zh-TW" to "zh-Hant/", "zh-Hant" to "zh-Hant/", "zh-Hant-HK" to "zh-Hant/",
            "zh-Hans-HK" to "zh/", "en-US" to "", "nl" to "",
        )
        for ((tag, prefix) in prefixes) {
            assertEquals(
                tag, "https://newo-ether.github.io/Agora/${prefix}provider/",
                documentationUrl(Locale.forLanguageTag(tag), "provider.md"),
            )
        }
    }

    @Test fun documentationLabelFitsOnOneLineWhenThereIsRoom() {
        assertEquals(1, layoutAt150Percent(360).lineCount)
    }

    @Test fun documentationLabelWrapsWhenWidthIsLimited() {
        assertTrue(layoutAt150Percent(160).lineCount > 1)
    }

    private fun layoutAt150Percent(widthDp: Int): TextLayoutResult {
        compose.setContent {
            AgoraTheme(uiFontScalePercent = 150) {
                Box(Modifier.width(widthDp.dp)) {
                    DocumentationFab("appearance.md")
                }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Documentation", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single().also {
            val lastLine = it.lineCount - 1
            assertEquals("All characters must be laid out", "Documentation".length, it.getLineEnd(lastLine, visibleEnd = true))
            assertTrue("Label exceeds button height", it.getLineBottom(lastLine) <= it.size.height + 1f)
            assertTrue("Label exceeds button width", (0..lastLine).all { line -> it.getLineRight(line) <= it.size.width + 1f })
        }
    }
}
