package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.newoether.agora.model.ThinkingSegmentDisplayModes
import com.newoether.agora.model.ToolCallDisplayModes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class AppearancePreferences(private val store: DataStore<Preferences>) {
    val themeMode: Flow<String> = store.data.map { it[THEME_MODE] ?: "FOLLOW_DEVICE" }

    suspend fun saveThemeMode(mode: String) {
        store.edit { it[THEME_MODE] = mode }
    }

    val amoledEnabled: Flow<Boolean> = store.data.map { it[AMOLED_ENABLED] ?: false }

    suspend fun saveAmoledEnabled(enabled: Boolean) {
        store.edit { it[AMOLED_ENABLED] = enabled }
    }

    val colorScheme: Flow<String> = store.data.map {
        it[COLOR_SCHEME] ?: DEFAULT_COLOR_SCHEME
    }

    suspend fun saveColorScheme(scheme: String) {
        store.edit { it[COLOR_SCHEME] = scheme }
    }

    val dynamicColor: Flow<Boolean> = store.data.map {
        it[DYNAMIC_COLOR] ?: DEFAULT_DYNAMIC_COLOR
    }

    suspend fun saveDynamicColor(enabled: Boolean) {
        store.edit { it[DYNAMIC_COLOR] = enabled }
    }

    val blurEffectsEnabled: Flow<Boolean> = store.data.map { it[BLUR_EFFECTS_ENABLED] ?: true }

    suspend fun saveBlurEffectsEnabled(enabled: Boolean) {
        store.edit { it[BLUR_EFFECTS_ENABLED] = enabled }
    }

    val reduceMotion: Flow<Boolean> = store.data.map { it[REDUCE_MOTION] ?: false }

    suspend fun saveReduceMotion(enabled: Boolean) {
        store.edit { it[REDUCE_MOTION] = enabled }
    }

    val stickToBottom: Flow<Boolean> = store.data.map { it[STICK_TO_BOTTOM] ?: true }

    suspend fun saveStickToBottom(enabled: Boolean) {
        store.edit { it[STICK_TO_BOTTOM] = enabled }
    }

    val messageNavigation: Flow<Boolean> = store.data.map { it[MESSAGE_NAVIGATION] ?: false }

    suspend fun saveMessageNavigation(enabled: Boolean) {
        store.edit { it[MESSAGE_NAVIGATION] = enabled }
    }

    val sidebarWidthDp: Flow<Int> = store.data.map {
        normalizeSidebarWidthDp(it[SIDEBAR_WIDTH_DP] ?: DEFAULT_SIDEBAR_WIDTH_DP)
    }

    suspend fun saveSidebarWidthDp(widthDp: Int) {
        store.edit { it[SIDEBAR_WIDTH_DP] = normalizeSidebarWidthDp(widthDp) }
    }

    val parseInlineDollarMath: Flow<Boolean> = store.data.map { it[PARSE_INLINE_DOLLAR_MATH] ?: false }

    suspend fun saveParseInlineDollarMath(enabled: Boolean) {
        store.edit { it[PARSE_INLINE_DOLLAR_MATH] = enabled }
    }

    val autoWrapCodeBlocks: Flow<Boolean> = store.data.map { it[AUTO_WRAP_CODE_BLOCKS] ?: true }

    suspend fun saveAutoWrapCodeBlocks(enabled: Boolean) {
        store.edit { it[AUTO_WRAP_CODE_BLOCKS] = enabled }
    }

    val hapticsEnabled: Flow<Boolean> = store.data.map { it[HAPTICS_ENABLED] ?: true }

    suspend fun saveHapticsEnabled(enabled: Boolean) {
        store.edit { it[HAPTICS_ENABLED] = enabled }
    }

    val detailedTokenUsage: Flow<Boolean> = store.data.map { it[DETAILED_TOKEN_USAGE] ?: false }

    suspend fun saveDetailedTokenUsage(enabled: Boolean) {
        store.edit { it[DETAILED_TOKEN_USAGE] = enabled }
    }

    val toolCallDisplayMode: Flow<String> = store.data.map { ToolCallDisplayModes.normalize(it[TOOL_CALL_DISPLAY_MODE]) }

    suspend fun saveToolCallDisplayMode(mode: String) {
        store.edit { it[TOOL_CALL_DISPLAY_MODE] = ToolCallDisplayModes.normalize(mode) }
    }

    val thinkingSegmentDisplayMode: Flow<String> = store.data.map {
        ThinkingSegmentDisplayModes.normalize(it[THINKING_SEGMENT_DISPLAY_MODE])
    }

    suspend fun saveThinkingSegmentDisplayMode(mode: String) {
        store.edit {
            it[THINKING_SEGMENT_DISPLAY_MODE] = ThinkingSegmentDisplayModes.normalize(mode)
        }
    }

    val autoExpandActiveGroup: Flow<Boolean> = store.data.map { it[AUTO_EXPAND_ACTIVE_GROUP] ?: true }

    suspend fun saveAutoExpandActiveGroup(enabled: Boolean) {
        store.edit { it[AUTO_EXPAND_ACTIVE_GROUP] = enabled }
    }

    val schemeStyle: Flow<String> = store.data.map { it[SCHEME_STYLE] ?: DEFAULT_SCHEME_STYLE }

    suspend fun saveSchemeStyle(style: String) {
        store.edit { it[SCHEME_STYLE] = style }
    }

    val fontPreference: Flow<String> = store.data.map { it[FONT_PREFERENCE] ?: "app_default" }

    suspend fun saveFontPreference(value: String) {
        store.edit { it[FONT_PREFERENCE] = value }
    }

    val customFontPath: Flow<String> = store.data.map { it[CUSTOM_FONT_PATH] ?: "" }

    suspend fun saveCustomFontPath(value: String) {
        store.edit { it[CUSTOM_FONT_PATH] = value }
    }

    val customFontName: Flow<String> = store.data.map { it[CUSTOM_FONT_NAME] ?: "" }

    suspend fun saveCustomFontName(value: String) {
        store.edit { it[CUSTOM_FONT_NAME] = value }
    }

    val subagentCapsuleDisplayMode: Flow<String> = store.data.map {
        SubagentCapsuleDisplayModes.normalize(it[SUBAGENT_CAPSULE_DISPLAY_MODE])
    }

    suspend fun saveSubagentCapsuleDisplayMode(mode: String) {
        store.edit { it[SUBAGENT_CAPSULE_DISPLAY_MODE] = SubagentCapsuleDisplayModes.normalize(mode) }
    }
}
