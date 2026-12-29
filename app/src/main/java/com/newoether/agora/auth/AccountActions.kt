package com.newoether.agora.auth

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/** A browser login outlives its settings page. A superseded login must not start a catalog refresh. */
internal class AccountActions(
    private val scope: CoroutineScope,
    private val refresh: suspend (String) -> Unit,
) {
    private val active = ConcurrentHashMap<String, Job>()

    fun launch(name: String, account: OAuthAccount, signIn: Boolean) {
        val next = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (signIn) account.signIn() else account.signOut()
            } finally {
                val context = currentCoroutineContext()
                if (context.isActive && active[name] === context.job) refresh(name)
            }
        }
        active.put(name, next)?.cancel()
        next.invokeOnCompletion { active.remove(name, next) }
        next.start()
    }

    fun cancel(name: String) {
        active.remove(name)?.cancel()
    }
}
