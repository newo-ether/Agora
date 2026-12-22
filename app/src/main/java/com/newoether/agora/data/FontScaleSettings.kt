package com.newoether.agora.data

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal val UI_FONT_SCALE_PERCENT = intPreferencesKey("ui_font_scale_percent")
internal val CHAT_FONT_SCALE_PERCENT = intPreferencesKey("chat_font_scale_percent")

internal const val DEFAULT_FONT_SCALE_PERCENT = 100
private const val MIN_FONT_SCALE_PERCENT = 80
private const val MAX_FONT_SCALE_PERCENT = 150
private const val FONT_SCALE_PERCENT_STEP = 10
internal val FONT_SCALE_PERCENT_PRESETS =
    (MIN_FONT_SCALE_PERCENT..MAX_FONT_SCALE_PERCENT step FONT_SCALE_PERCENT_STEP).toList()

internal fun normalizeFontScalePercent(value: Int?): Int {
    val clamped = (value ?: DEFAULT_FONT_SCALE_PERCENT).coerceIn(MIN_FONT_SCALE_PERCENT, MAX_FONT_SCALE_PERCENT)
    return (clamped + FONT_SCALE_PERCENT_STEP / 2) / FONT_SCALE_PERCENT_STEP * FONT_SCALE_PERCENT_STEP
}

val SettingsManager.uiFontScalePercent: Flow<Int>
    get() = context.dataStore.data.map { normalizeFontScalePercent(it[UI_FONT_SCALE_PERCENT]) }

val SettingsManager.chatFontScalePercent: Flow<Int>
    get() = context.dataStore.data.map { normalizeFontScalePercent(it[CHAT_FONT_SCALE_PERCENT]) }

suspend fun SettingsManager.saveUiFontScalePercent(percent: Int) {
    context.dataStore.edit { it[UI_FONT_SCALE_PERCENT] = normalizeFontScalePercent(percent) }
}

suspend fun SettingsManager.saveChatFontScalePercent(percent: Int) {
    context.dataStore.edit { it[CHAT_FONT_SCALE_PERCENT] = normalizeFontScalePercent(percent) }
}
