package com.newoether.agora.data.repository

import com.newoether.agora.data.DEFAULT_FONT_SCALE_PERCENT
import com.newoether.agora.data.SettingsManager
import com.newoether.agora.data.chatFontScalePercent
import com.newoether.agora.data.codeBlockFontSizeSp
import com.newoether.agora.data.saveChatFontScalePercent
import com.newoether.agora.data.saveCodeBlockFontSizeSp
import com.newoether.agora.data.saveUiFontScalePercent
import com.newoether.agora.data.uiFontScalePercent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class FontScaleSettings internal constructor(
    private val manager: SettingsManager,
    private val scope: CoroutineScope,
    publication: SettingsFlowPublication,
) {
    val uiFontScalePercent = publication.hot(manager.uiFontScalePercent, DEFAULT_FONT_SCALE_PERCENT)
    val chatFontScalePercent = publication.hot(manager.chatFontScalePercent, DEFAULT_FONT_SCALE_PERCENT)

    private val writes = Mutex()

    internal suspend fun currentUiFontScalePercent() = manager.uiFontScalePercent.first()
    internal suspend fun currentChatFontScalePercent() = manager.chatFontScalePercent.first()
    internal suspend fun currentCodeBlockFontSizeSp() = manager.codeBlockFontSizeSp.first()

    fun setUiFontScalePercent(percent: Int): Job = write { manager.saveUiFontScalePercent(percent) }

    fun setChatFontScalePercent(percent: Int): Job = write { manager.saveChatFontScalePercent(percent) }

    fun setCodeBlockFontSizeSp(sizeSp: Int): Job = write { manager.saveCodeBlockFontSizeSp(sizeSp) }

    // Queue for the lock at the call site, before the dispatcher can reorder the writes.
    private fun write(save: suspend () -> Unit): Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        writes.withLock { save() }
    }
}
