package com.newoether.agora.data.repository

import com.newoether.agora.data.AppearancePreferences
import com.newoether.agora.data.DEFAULT_COLOR_SCHEME
import com.newoether.agora.data.DEFAULT_DYNAMIC_COLOR
import com.newoether.agora.data.DEFAULT_SCHEME_STYLE
import com.newoether.agora.data.DEFAULT_SIDEBAR_WIDTH_DP
import com.newoether.agora.data.SubagentCapsuleDisplayModes
import com.newoether.agora.model.ThinkingSegmentDisplayModes
import com.newoether.agora.model.ToolCallDisplayModes
import kotlinx.coroutines.flow.StateFlow

internal class AppearanceSettings(
    store: AppearancePreferences,
    publication: SettingsFlowPublication,
) {
    val themeMode = publication.editable(store.themeMode, "FOLLOW_DEVICE", store::saveThemeMode)
    val amoledEnabled = publication.editable(store.amoledEnabled, false, store::saveAmoledEnabled)
    val colorScheme = publication.editable(store.colorScheme, DEFAULT_COLOR_SCHEME, store::saveColorScheme)
    val dynamicColor = publication.editable(store.dynamicColor, DEFAULT_DYNAMIC_COLOR, store::saveDynamicColor)
    val blurEffectsEnabled = publication.editable(store.blurEffectsEnabled, true, store::saveBlurEffectsEnabled)
    val reduceMotion = publication.editable(store.reduceMotion, false, store::saveReduceMotion)
    val stickToBottom = publication.editable(store.stickToBottom, true, store::saveStickToBottom)
    val messageNavigation = publication.editable(store.messageNavigation, false, store::saveMessageNavigation)
    val sidebarWidthDp = publication.editable(store.sidebarWidthDp, DEFAULT_SIDEBAR_WIDTH_DP, store::saveSidebarWidthDp)
    val parseInlineDollarMath = publication.editable(
        store.parseInlineDollarMath, false, store::saveParseInlineDollarMath,
    )
    val autoWrapCodeBlocks = publication.editable(store.autoWrapCodeBlocks, true, store::saveAutoWrapCodeBlocks)
    val hapticsEnabled = publication.editable(store.hapticsEnabled, true, store::saveHapticsEnabled)
    val detailedTokenUsage: StateFlow<Boolean> = publication.hot(store.detailedTokenUsage, false)
    val toolCallDisplayMode = publication.editable(
        store.toolCallDisplayMode, ToolCallDisplayModes.DEFAULT, store::saveToolCallDisplayMode,
    )
    val thinkingSegmentDisplayMode = publication.editable(
        store.thinkingSegmentDisplayMode, ThinkingSegmentDisplayModes.DEFAULT, store::saveThinkingSegmentDisplayMode,
    )
    val autoExpandActiveGroup = publication.editable(
        store.autoExpandActiveGroup, true, store::saveAutoExpandActiveGroup,
    )
    val schemeStyle = publication.editable(store.schemeStyle, DEFAULT_SCHEME_STYLE, store::saveSchemeStyle)
    val fontPreference = publication.editable(store.fontPreference, "app_default", store::saveFontPreference)
    val customFontPath = publication.editable(store.customFontPath, "", store::saveCustomFontPath)
    val customFontName = publication.editable(store.customFontName, "", store::saveCustomFontName)
    val subagentCapsuleDisplayMode = publication.editable(
        store.subagentCapsuleDisplayMode, SubagentCapsuleDisplayModes.DEFAULT, store::saveSubagentCapsuleDisplayMode,
    )
}
