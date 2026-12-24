package com.newoether.agora.viewmodel

import android.content.Context
import android.content.SharedPreferences
import com.newoether.agora.AgoraApplication
import com.newoether.agora.data.local.NewChatPersistEntity
import java.security.MessageDigest
import java.util.Base64
import com.newoether.agora.sync.PeerSyncService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
internal data class NewChatSync(
    val enabled: Boolean,
    val available: Boolean,
    val device: String,
    val review: Boolean,
)

internal data class DraftAudience(val pair: String?, val device: String = "", val generation: Long = 0L)

/** A null choice follows the default. An explicit local choice must survive pairing and changes of default. */
internal class DraftSyncChoice {
    var frozen: DraftAudience? = null
        private set

    fun freeze(audience: DraftAudience) {
        if (frozen == null) frozen = audience
    }

    fun override(audience: DraftAudience?) {
        frozen = audience
    }

    fun display(default: DraftAudience, authorized: String?, device: String, generation: Long = 0L): NewChatSync? {
        val choice = frozen ?: default
        if (choice.pair == null && device.isEmpty()) return null
        return NewChatSync(
            enabled = choice.pair != null,
            available = authorized != null,
            device = choice.device.ifEmpty { device },
            review = choice.pair != null && (choice.pair != authorized || choice.generation != generation),
        )
    }
}

// Bind only a nonempty, persisted draft to its exact audience. The separate preference
// contains no draft text or attachment paths. A torn write or legacy draft stays local.
internal fun NewChatPersistEntity?.draftFingerprint(): String? {
    if (this == null || (draftText.isEmpty() && draftAttachments.isNullOrEmpty())) return null
    val bytes = "${draftText.length}:$draftText${draftAttachments.orEmpty()}".encodeToByteArray()
    return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes))
}

internal fun restoredAudience(fingerprint: String, marker: String?): DraftAudience {
    val bound = marker?.takeIf { it.startsWith("$fingerprint:") }?.substringAfter(':') ?: return DraftAudience(null)
    val generation = bound.substringBefore(':').toLongOrNull() ?: return DraftAudience(null)
    val pair = bound.substringAfter(':', "").takeIf { it.isNotBlank() } ?: return DraftAudience(null)
    return DraftAudience(pair, "Desktop · " + pair.take(8).uppercase(), generation)
}

/** One scope per client, shared across composer cache eviction but never between browser sessions. */
internal class PeerNewChatScope(private val app: AgoraApplication?, scope: CoroutineScope) {
    private val choice = DraftSyncChoice()
    private val local = DraftAudience(null)
    private val mutable = MutableStateFlow<NewChatSync?>(null)
    val state: StateFlow<NewChatSync?> = mutable
    private var peer: PeerSyncService? = null
    private var currentDefault = local
    private var preferences: SharedPreferences? = null
    private var fingerprint: String? = null

    // Only the native workspace has a persisted draft. Browser scopes never invoke these methods.
    fun restore(draft: NewChatPersistEntity?) {
        val stored = app?.getSharedPreferences("peer-sync-runtime", Context.MODE_PRIVATE) ?: return
        val digest = draft.draftFingerprint()
        val marker = stored.getString("newChatAudience", null)
        synchronized(this) {
            preferences = stored
            fingerprint = digest
            if (digest != null) choice.freeze(restoredAudience(digest, marker))
            update()
        }
    }

    fun record(draft: NewChatPersistEntity?) {
        val digest = draft.draftFingerprint()
        synchronized(this) {
            fingerprint = digest
            if (digest != null) choice.freeze(currentDefault)
            persistChoice()
        }
    }

    private fun persistChoice() {
        val frozen = choice.frozen
        val marker = fingerprint?.let { digest -> frozen?.pair?.let { "$digest:${frozen.generation}:$it" } }
        preferences?.edit()?.putString("newChatAudience", marker)?.apply()
    }

    init {
        if (app != null) scope.launch(Dispatchers.IO) {
            val service = app.requireContainer().peerSync
            combine(service.state, service.newChatsFor) { _, _ -> service }.collect {
                synchronized(this@PeerNewChatScope) {
                    peer = it
                    update()
                }
            }
        }
    }

    private fun update() {
        val service = peer
        val device = if (service?.pairId != null) service.audience else ""
        val authorized = service?.pairId?.takeIf { service.state.value.enabled }
        currentDefault = if (authorized != null && service.newChatsFor.value == authorized) {
            DraftAudience(authorized, device, service.pauseGeneration)
        } else local
        mutable.value = choice.display(currentDefault, authorized, device, service?.pauseGeneration ?: 0L)
    }

    @Synchronized
    fun browser(enabled: Boolean?, device: String?): Boolean {
        // Cached WebUI clients supplied no audience. Never broaden those drafts on their behalf.
        val visible = mutable.value
        if (enabled != true) {
            choice.override(local)
            update()
            return true
        }
        if (visible?.enabled != true || visible.device != device || visible.review) {
            choice.freeze(local)
            update()
            return false
        }
        choice.freeze(currentDefault)
        update()
        return mutable.value?.review == false
    }

    @Synchronized
    fun select(enabled: Boolean, device: String?) {
        val service = peer
        val audience = if (enabled) {
            val pair = service?.pairId?.takeIf { service.state.value.enabled } ?: return
            if (device != service.audience || mutable.value?.device != service.audience) return
            DraftAudience(pair, service.audience, service.pauseGeneration)
        } else local
        choice.override(audience)
        persistChoice()
        update()
    }

    @Synchronized
    fun composing(snapshot: ConversationComposerSnapshot, restored: Boolean) {
        if (snapshot.text.isEmpty() && snapshot.attachments.isEmpty()) return
        // A restored draft without a known audience predates this client's displayed scope.
        choice.freeze(if (restored) local else currentDefault)
        update()
    }

    @Synchronized
    fun capture(target: ForegroundSendTarget): ForegroundSendTarget? {
        if (!target.wasNewChat) return target
        choice.freeze(currentDefault)
        update()
        val expected = choice.frozen ?: return target
        val pair = expected.pair ?: return target
        val service = peer ?: return null
        if (mutable.value?.review != false) return null
        return target.copy(onFirstInput = { id -> service.grantNew(pair, expected.generation, id) })
    }

    @Synchronized
    fun accepted(snapshot: ConversationComposerSnapshot) {
        if (snapshot.text.isEmpty() && snapshot.attachments.isEmpty()) choice.override(null)
        update()
    }
}
