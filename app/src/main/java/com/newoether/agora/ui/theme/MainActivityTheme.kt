package com.newoether.agora.ui.theme

import android.view.Window
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.view.WindowInsetsControllerCompat
import com.newoether.agora.data.DEFAULT_CODE_BLOCK_FONT_SIZE_SP
import com.newoether.agora.data.DEFAULT_COLOR_SCHEME
import com.newoether.agora.data.DEFAULT_DYNAMIC_COLOR
import com.newoether.agora.data.DEFAULT_FONT_SCALE_PERCENT
import com.newoether.agora.data.DEFAULT_SCHEME_STYLE
import com.newoether.agora.data.SettingsManager
import com.newoether.agora.data.chatFontScalePercent
import com.newoether.agora.data.codeBlockFontSizeSp
import com.newoether.agora.data.uiFontScalePercent
import com.newoether.agora.ui.motion.ProvideAgoraMotionPolicy

@Composable
internal fun MainActivityTheme(
    settings: SettingsManager,
    window: Window,
    content: @Composable (isDark: Boolean, fontPreference: String, customFontPath: String) -> Unit,
) {
    val mode by settings.appearance.themeMode.collectAsState(initial = ThemeMode.FOLLOW_DEVICE.name)
    val amoledEnabled by settings.appearance.amoledEnabled.collectAsState(initial = false)
    val colors by settings.appearance.colorScheme.collectAsState(initial = DEFAULT_COLOR_SCHEME)
    val style by settings.appearance.schemeStyle.collectAsState(initial = DEFAULT_SCHEME_STYLE)
    val dynamicColor by settings.appearance.dynamicColor.collectAsState(initial = DEFAULT_DYNAMIC_COLOR)
    val fontPreference by settings.appearance.fontPreference.collectAsState(initial = "app_default")
    val customFontPath by settings.appearance.customFontPath.collectAsState(initial = "")
    val uiFontScalePercent by settings.uiFontScalePercent.collectAsState(initial = DEFAULT_FONT_SCALE_PERCENT)
    val chatFontScalePercent by settings.chatFontScalePercent.collectAsState(initial = DEFAULT_FONT_SCALE_PERCENT)
    val codeBlockFontSizeSp by settings.codeBlockFontSizeSp.collectAsState(initial = DEFAULT_CODE_BLOCK_FONT_SIZE_SP)
    val reduceMotion by settings.appearance.reduceMotion.collectAsState(initial = false)

    val themeMode = runCatching { ThemeMode.valueOf(mode) }.getOrDefault(ThemeMode.FOLLOW_DEVICE)
    val colorSchemePreset = runCatching { ColorSchemePreset.valueOf(colors) }.getOrDefault(ColorSchemePreset.FOREST)
    val schemeStyle = runCatching { SchemeStyle.valueOf(style) }.getOrDefault(SchemeStyle.TONAL_SPOT)
    val isDark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.FOLLOW_DEVICE -> isSystemInDarkTheme()
    }

    SideEffect {
        val insetsController = WindowInsetsControllerCompat(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = !isDark
        insetsController.isAppearanceLightNavigationBars = !isDark
    }

    AgoraTheme(
        themeMode = themeMode,
        amoledEnabled = amoledEnabled,
        colorSchemePreset = colorSchemePreset,
        schemeStyle = schemeStyle,
        dynamicColor = dynamicColor,
        fontPreference = fontPreference,
        customFontPath = customFontPath,
        codeBlockFontSizeSp = codeBlockFontSizeSp,
        uiFontScalePercent = uiFontScalePercent,
        chatFontScalePercent = chatFontScalePercent,
    ) {
        ProvideAgoraMotionPolicy(appReduceMotion = reduceMotion) {
            content(isDark, fontPreference, customFontPath)
        }
    }
}
