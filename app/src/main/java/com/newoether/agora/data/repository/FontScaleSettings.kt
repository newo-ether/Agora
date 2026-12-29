package com.newoether.agora.data.repository

import com.newoether.agora.data.DEFAULT_CODE_BLOCK_FONT_SIZE_SP
import com.newoether.agora.data.DEFAULT_FONT_SCALE_PERCENT
import com.newoether.agora.data.SettingsManager
import com.newoether.agora.data.chatFontScalePercent
import com.newoether.agora.data.codeBlockFontSizeSp
import com.newoether.agora.data.saveChatFontScalePercent
import com.newoether.agora.data.saveCodeBlockFontSizeSp
import com.newoether.agora.data.saveUiFontScalePercent
import com.newoether.agora.data.uiFontScalePercent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first

class FontScaleSettings internal constructor(
    private val manager: SettingsManager,
    scope: CoroutineScope,
    publication: SettingsFlowPublication,
) {
    val uiFontScalePercent = publication.hot(manager.uiFontScalePercent, DEFAULT_FONT_SCALE_PERCENT)
    val chatFontScalePercent = publication.hot(manager.chatFontScalePercent, DEFAULT_FONT_SCALE_PERCENT)
    val codeBlockFontSizeSp = publication.hot(manager.codeBlockFontSizeSp, DEFAULT_CODE_BLOCK_FONT_SIZE_SP)
    private val writes = SettingWrites(scope)

    internal suspend fun currentUiFontScalePercent() = manager.uiFontScalePercent.first()
    internal suspend fun currentChatFontScalePercent() = manager.chatFontScalePercent.first()
    internal suspend fun currentCodeBlockFontSizeSp() = manager.codeBlockFontSizeSp.first()

    fun setUiFontScalePercent(percent: Int): Job = writes.enqueue { manager.saveUiFontScalePercent(percent) }

    fun setChatFontScalePercent(percent: Int): Job = writes.enqueue { manager.saveChatFontScalePercent(percent) }

    fun setCodeBlockFontSizeSp(sizeSp: Int): Job = writes.enqueue { manager.saveCodeBlockFontSizeSp(sizeSp) }
}
