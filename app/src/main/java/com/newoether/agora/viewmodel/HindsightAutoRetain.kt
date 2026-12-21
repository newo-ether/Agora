package com.newoether.agora.viewmodel

import com.newoether.agora.data.HindsightMemoryBackend
import com.newoether.agora.data.HindsightMemoryConfig
import com.newoether.agora.data.HindsightMemorySettings
import com.newoether.agora.data.HindsightScope
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

/**
 * Cadence-based transcript retention, mirroring omp: every N completed user turns the finished
 * conversation turns are retained once, on the active branch only. Fire-and-forget from the
 * message-persisted callback; the document id makes a resend replace instead of duplicating, and
 * failures leave the session alone.
 */
internal class HindsightAutoRetain(
    private val conversations: ConversationRepository,
    private val settings: SettingsRepository,
    private val backend: HindsightMemoryBackend,
    private val scope: CoroutineScope,
) {
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    fun onMessagePersisted(messageId: String) {
        scope.launch { retainIfDue(messageId) }
    }

    internal suspend fun retainIfDue(messageId: String) {
        if (!inFlight.add(messageId)) return
        try {
            val entity = conversations.getMessage(messageId) ?: return
            if (entity.participant != Participant.MODEL || entity.status != MessageStatus.SUCCESS) return
            if (conversations.getConversation(entity.conversationId)?.parentConversationId != null) return
            val settings = settings.hindsightMemory.value
            if (!settings.enabled || !settings.autoRetainEnabled || !settings.config.isComplete) return
            // Follow the active branch by parent links: abandoned siblings of a branch point
            // must never enter the transcript or the turn cadence.
            val messages = conversationRows(entity, conversations)
            val userCount = messages.count { it.participant == Participant.USER }
            if (userCount == 0 || userCount % settings.retainEveryNTurns != 0) return
            val config = HindsightMemoryConfig(
                baseUrl = settings.config.baseUrl,
                bankId = HindsightScope.effectiveBankId(settings),
                apiKey = settings.config.apiKey,
            )
            backend.retain(
                config = config,
                content = transcript(messages, settings.retainMode),
                context = "conversation",
                tags = HindsightScope.retainTags(settings, settings.conversationTags),
                documentId = "agora-${entity.conversationId}-$userCount",
                timestamp = isoUtc(entity.timestamp),
                timeoutMillis = settings.retainTimeoutMs,
            )
        } finally {
            inFlight.remove(messageId)
        }
    }

    internal companion object {
        private const val MAX_TRANSCRIPT_CHARS = 20_000
        private const val MAX_CHAIN_ROWS = 500

        /**
         * The active branch above [entity]; tool, synthetic and blank rows never enter a
         * transcript, and abandoned siblings of a branch point are skipped.
         */
        internal suspend fun conversationRows(
            entity: MessageEntity,
            conversations: ConversationRepository,
        ): List<MessageEntity> {
            val runIds = conversations.getRunsForConversationSnapshot(entity.conversationId).map { it.id }
            val byId = conversations.getMessagesForRuns(runIds).associateBy { it.id }
            val chain = ArrayList<MessageEntity>()
            var cursor: MessageEntity? = entity
            while (cursor != null && chain.size <= MAX_CHAIN_ROWS) {
                chain += cursor
                cursor = cursor.parentId?.let(byId::get)
            }
            chain.reverse()
            return chain.filter { it.toolCallJson == null && it.text.isNotBlank() }
        }

        internal fun transcript(messages: List<MessageEntity>, retainMode: String): String {
            val rows = when (HindsightScope.retainMode(retainMode)) {
                HindsightScope.RETAIN_MODE_LAST_TURN -> {
                    val lastUser = messages.indexOfLast { it.participant == Participant.USER }
                    if (lastUser < 0) return "" else messages.subList(lastUser, messages.size)
                }

                else -> messages
            }
            val lines = rows.map { row ->
                val name = if (row.participant == Participant.USER) "User" else "Assistant"
                "$name (${isoUtc(row.timestamp)}): ${row.text.trim()}"
            }
            val text = lines.joinToString("\n")
            return if (text.length <= MAX_TRANSCRIPT_CHARS) text else text.takeLast(MAX_TRANSCRIPT_CHARS)
        }

        internal fun isoUtc(epochMillis: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(epochMillis))
    }
}
