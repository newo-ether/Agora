package com.newoether.agora.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.newoether.agora.data.DEFAULT_CODE_BLOCK_FONT_SIZE_SP
import com.newoether.agora.data.DEFAULT_FONT_SCALE_PERCENT
import com.newoether.agora.data.normalizeCodeBlockFontSizeSp
import java.io.File

enum class ThemeMode { LIGHT, DARK, FOLLOW_DEVICE }

private val LocalUiFontDensity = compositionLocalOf<Density?> { null }
private val LocalChatFontDensity = compositionLocalOf<Density?> { null }
private val LocalCodeBlockFontDensity = compositionLocalOf<Density?> { null }

@Composable
internal fun currentChatFontDensity(): Density = LocalChatFontDensity.current ?: LocalDensity.current

@Composable
internal fun WithChatFontSize(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalDensity provides currentChatFontDensity(), content = content)
}

// Popup and dialog windows get their own LocalDensity from Compose.
@Composable
internal fun WithUiFontSize(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalDensity provides (LocalUiFontDensity.current ?: LocalDensity.current), content = content)
}

@Composable
internal fun WithCodeBlockFontSize(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalDensity provides (LocalCodeBlockFontDensity.current ?: LocalDensity.current), content = content)
}

private fun Density.withFontMultiplier(multiplier: Float): Density =
    if (multiplier == 1f) this else Density(density, fontScale * multiplier)

/**
 * Returns the effective [FontFamily] for non-mono typography based on the font preference.
 */
@Composable
private fun effectiveFontFamily(
    fontPreference: String,
    customFontPath: String
): FontFamily = remember(fontPreference, customFontPath) {
    when (fontPreference) {
        "system" -> FontFamily.Default
        "custom" -> {
            val file = File(customFontPath)
            if (file.exists()) {
                try {
                    FontFamily(
                        Font(file, FontWeight.ExtraLight),
                        Font(file, FontWeight.Light),
                        Font(file, FontWeight.Normal),
                        Font(file, FontWeight.Medium),
                        Font(file, FontWeight.Bold),
                    )
                } catch (_: Exception) {
                    OutfitFamily
                }
            } else OutfitFamily
        }
        else -> OutfitFamily
    }
}

/**
 * Builds the [Typography] with the given [FontFamily] replacing all non-mono styles.
 */
private fun typographyWithFont(family: FontFamily): Typography {
    fun TextStyle.withFamily(f: FontFamily) = copy(fontFamily = f)
    return Typography.copy(
        displayLarge = Typography.displayLarge.withFamily(family),
        displayMedium = Typography.displayMedium.withFamily(family),
        displaySmall = Typography.displaySmall.withFamily(family),
        headlineLarge = Typography.headlineLarge.withFamily(family),
        headlineMedium = Typography.headlineMedium.withFamily(family),
        headlineSmall = Typography.headlineSmall.withFamily(family),
        titleLarge = Typography.titleLarge.withFamily(family),
        titleMedium = Typography.titleMedium.withFamily(family),
        titleSmall = Typography.titleSmall.withFamily(family),
        bodyLarge = Typography.bodyLarge.withFamily(family),
        bodyMedium = Typography.bodyMedium.withFamily(family),
        bodySmall = Typography.bodySmall.withFamily(family),
        labelLarge = Typography.labelLarge.withFamily(family),
        labelMedium = Typography.labelMedium.withFamily(family),
        labelSmall = Typography.labelSmall.withFamily(family),
    )
}

@Composable
fun AgoraTheme(
    themeMode: ThemeMode = ThemeMode.FOLLOW_DEVICE,
    colorSchemePreset: ColorSchemePreset = ColorSchemePreset.FOREST,
    schemeStyle: SchemeStyle = SchemeStyle.TONAL_SPOT,
    dynamicColor: Boolean = false,
    amoledEnabled: Boolean = false,
    fontPreference: String = "app_default",
    customFontPath: String = "",
    codeBlockFontSizeSp: Int = DEFAULT_CODE_BLOCK_FONT_SIZE_SP,
    uiFontScalePercent: Int = DEFAULT_FONT_SCALE_PERCENT,
    chatFontScalePercent: Int = DEFAULT_FONT_SCALE_PERCENT,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val darkTheme = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.FOLLOW_DEVICE -> systemDark
    }

    val baseColorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        else -> remember(colorSchemePreset, schemeStyle, darkTheme) {
            colorSchemeForPreset(colorSchemePreset, schemeStyle, darkTheme)
        }
    }

    val colorScheme = remember(baseColorScheme, darkTheme, amoledEnabled) {
        baseColorScheme.withAmoledBackground(darkTheme, amoledEnabled)
    }

    val fontFamily = effectiveFontFamily(fontPreference, customFontPath)
    chatFontFamily = fontFamily
    val baseDensity = LocalDensity.current
    val windowWidthDp = with(baseDensity) { LocalWindowInfo.current.containerSize.width.toDp().value }
    // Zero before the first layout pass; keep the regular tier until a real width is known.
    val compact = windowWidthDp > 0f && windowWidthDp < CHAT_COMPACT_WIDTH_DP
    // Start all three font settings from the same system and compact-window scale.
    val defaultDensity = remember(baseDensity, compact) {
        if (compact) baseDensity.withFontMultiplier(COMPACT_FONT_SCALE) else baseDensity
    }
    val uiDensity = remember(defaultDensity, uiFontScalePercent) {
        defaultDensity.withFontMultiplier(uiFontScalePercent / 100f)
    }
    val chatDensity = remember(defaultDensity, chatFontScalePercent) {
        defaultDensity.withFontMultiplier(chatFontScalePercent / 100f)
    }
    val typography = remember(fontFamily) { typographyWithFont(fontFamily) }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = typography,
    ) {
        CompositionLocalProvider(
            LocalDensity provides uiDensity,
            LocalUiFontDensity provides uiDensity,
            LocalChatFontDensity provides chatDensity,
            LocalCodeBlockFontDensity provides defaultDensity,
            LocalChatCompactWidth provides compact,
            LocalCodeBlockFontSizeSp provides normalizeCodeBlockFontSizeSp(codeBlockFontSizeSp),
            content = content,
        )
    }
}
