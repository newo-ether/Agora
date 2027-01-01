package com.newoether.agora.automation

import android.database.sqlite.SQLiteDatabaseLockedException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteTableLockedException
import com.newoether.agora.service.AppForegroundTracker
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.retryWhen

/**
 * Only for long-lived read projections. Keep writes and alarm operations downstream of retry.
 * A failed read is not an empty schedule. Suspend the observer until the next foreground instead
 * of cancelling armed alarms, permanently losing the subscription, or polling a broken database.
 */
internal fun <T> Flow<T>.observeAutomationReads(
    owner: String,
    unavailable: suspend FlowCollector<T>.() -> Unit = {},
): Flow<T> = flow {
    var lockAttempts = 0
    emitAll(
        this@observeAutomationReads.retryWhen { cause, _ ->
            if (cause !is SQLiteException) return@retryWhen false
            val locked = cause is SQLiteDatabaseLockedException || cause is SQLiteTableLockedException
            if (locked && lockAttempts < 3) {
                delay(50L shl lockAttempts++)
            } else {
                DebugLog.e(owner, "Database observation paused (${cause.javaClass.simpleName})")
                unavailable()
                AppForegroundTracker.foreground.drop(1).first { it }
                lockAttempts = 0
            }
            true
        },
    )
}
