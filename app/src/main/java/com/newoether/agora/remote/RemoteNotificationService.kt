package com.newoether.agora.remote

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.newoether.agora.AgoraApplication
import com.newoether.agora.R
import com.newoether.agora.data.NotificationCategory
import com.newoether.agora.data.NotificationOptions
import com.newoether.agora.data.SettingsManager
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.data.saveNotification
import com.newoether.agora.util.DebugLog
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

private const val MONITOR_CHANNEL = "agora_remote_monitor"
private const val MONITOR_ID = 7310
private const val PAUSE = "com.newoether.agora.remote.PAUSE"

internal fun shouldMonitor(enabled: Boolean, allowed: Boolean, paired: Boolean) = enabled && allowed && paired

private fun Context.canNotify() = NotificationManagerCompat.from(this).areNotificationsEnabled()

/** The Activity enters this collector only while resumed. Pairing, granting permission and
 * re-enabling the setting all use the same gate. There is no receiver that starts work at boot. */
internal object RemoteMonitorBinding {
    private val permission = MutableStateFlow(0)
    fun permissionChanged() { permission.value++ }

    suspend fun observe(context: Context, settings: SettingsRepository, connections: RemoteConnectionStore) {
        if (!settings.readyForMonitoring()) return
        observeOptions(context, settings.notifications.options, connections)
    }

    internal suspend fun observeOptions(context: Context, options: Flow<NotificationOptions>, connections: RemoteConnectionStore) {
        combine(options, connections.revision, permission) { options, revision, _ ->
            options.remote to (context.canNotify() to revision)
        }.distinctUntilChanged().collectLatest { (enabled, gate) ->
            val granted = gate.first
            val devices = if (enabled && granted) connections.paired() else emptyList()
            currentCoroutineContext().ensureActive()
            if (connections.revision.value != gate.second) return@collectLatest
            RemoteAlertPublisher(context).retainDevices(devices.map { it.address })
            val paired = devices.isNotEmpty()
            val service = Intent(context, RemoteNotificationService::class.java)
            if (!shouldMonitor(enabled, granted, paired)) {
                context.stopService(service)
            } else {
                try {
                    ContextCompat.startForegroundService(context, service)
                } catch (e: RuntimeException) {
                    // A resumed Activity can lose its foreground exemption while the store loads.
                    DebugLog.w("RemoteMonitor", "Start unavailable until the next foreground resume", e)
                }
            }
        }
    }
}

private suspend fun SettingsRepository.readyForMonitoring() = try {
    awaitInitialLoad()
    true
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    DebugLog.w("RemoteMonitor", "Settings unavailable until the next foreground resume")
    false
}

private suspend fun RemoteConnectionStore.paired(): List<RemoteConnection> = try {
    load()
} catch (_: RemoteStorageException) {
    emptyList()
}

internal class RemoteNotificationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listener: Job? = null
    private val catalogSlots = Semaphore(4)
    private val pauseUri = Uri.fromParts("agora-monitor", UUID.randomUUID().toString(), null)
    private var pausing = false

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(MONITOR_CHANNEL, getString(R.string.alerts_remote_monitor),
                NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
        )
        val pause = PendingIntent.getService(this, 0,
            Intent(this, RemoteNotificationService::class.java).setAction(PAUSE).setData(pauseUri),
            PendingIntent.FLAG_IMMUTABLE)
        val status = NotificationCompat.Builder(this, MONITOR_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.alerts_remote_monitor))
            .setContentText(getString(R.string.alerts_remote_waiting))
            .setContentIntent(remoteIntent(this, MONITOR_TARGET))
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, getString(R.string.pause), pause)
            .build()
        ServiceCompat.startForeground(this, MONITOR_ID, status, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A notification can outlive the service it was issued for. While a current Pause
        // is being saved, duplicate deliveries cannot restart the cancelled listener.
        if (pausing) return START_NOT_STICKY
        if (intent?.action == PAUSE) {
            if (intent.data != pauseUri) {
                if (listener == null) stopSelfResult(startId)
                return START_NOT_STICKY
            }
            pausing = true
            listener?.cancel()
            scope.launch {
                try {
                    SettingsManager(applicationContext).saveNotification(NotificationCategory.REMOTE, false)
                } catch (_: java.io.IOException) {
                    DebugLog.w("RemoteMonitor", "Could not persist pause, stopping this listener")
                } finally {
                    // A cancelled write may unwind after a replacement monitor has published.
                    if (scope.isActive) {
                        RemoteAlertPublisher(this@RemoteNotificationService).retainDevices(emptyList())
                        stopSelf()
                    }
                }
            }
            return START_NOT_STICKY
        }
        if (listener?.isActive != true) listener = scope.launch {
            val container = (application as AgoraApplication).awaitContainer()
            if (container == null || !container.settingsRepository.readyForMonitoring()) {
                stopSelf()
                return@launch
            }
            val settings = container.settingsRepository
            val store = container.remoteConnections
            val publisher = RemoteAlertPublisher(this@RemoteNotificationService)
            var names = emptyMap<String, String>()
            val ledger = publisher.ledger { names[it].orEmpty() }
            launch { PresentedRemote.observe(ledger::visible) }
            combine(settings.notifications.options.map { it.remote }, store.revision, ::Pair)
                .distinctUntilChanged().collectLatest { (enabled, version) ->
                    val paired = if (enabled && canNotify()) store.paired() else emptyList()
                    currentCoroutineContext().ensureActive()
                    if (store.revision.value != version || settings.notifications.options.value.remote != enabled) {
                        return@collectLatest
                    }
                    names = paired.associate { remoteAlertHash(it.address) to remoteDeviceName(it.name) }
                    ledger.retainDevices(paired.map { it.address })
                    if (paired.isEmpty()) {
                        stopSelf()
                        return@collectLatest
                    }
                    val slots = Semaphore(4)
                    coroutineScope {
                        paired.forEach { connection ->
                            launch monitorDevice@{
                                val client = try {
                                    FiloClient(connection.endpoint, connection.token)
                                } catch (_: FiloConfigurationException) {
                                    return@monitorDevice
                                }
                                monitor(client, ledger, slots) {
                                    store.revision.value == version && settings.notifications.options.value.remote
                                }
                            }
                        }
                    }
                }
        }
        return START_STICKY
    }

    internal suspend fun monitor(
        client: FiloClient, ledger: RemoteAlertLedger, slots: Semaphore, current: () -> Boolean,
    ) {
        val turns = RemoteTurnNotifications(this, client, catalogSlots, current)
        val visit = CoroutineScope(currentCoroutineContext()).launch { PresentedRemote.observeTurns(turns::presented) }
        try {
            poll(client, ledger, slots, turns, current)
        } finally {
            visit.cancel()
            turns.clear()
        }
    }

    private suspend fun poll(
        client: FiloClient, ledger: RemoteAlertLedger, slots: Semaphore, turns: RemoteTurnNotifications,
        current: () -> Boolean,
    ) {
        val reader = RemoteInteractionReader(client)
        var retry = 5_000L
        while (currentCoroutineContext().isActive && current()) {
            if (!canNotify()) {
                stopSelf()
                return
            }
            try {
                val feed = slots.withPermit { withTimeoutOrNull(14_000L) { reader.next() } }
                    ?: throw java.io.IOException("Remote monitoring timed out")
                currentCoroutineContext().ensureActive()
                if (!current()) return
                if (!canNotify()) {
                    stopSelf()
                    return
                }
                ledger.apply(client.address, feed, PresentedRemote.target)
                turns.refresh(feed)
                retry = 5_000L
                delay(reader.intervalMs)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                // Revocation is authoritative only for the connection that made the request.
                currentCoroutineContext().ensureActive()
                if (!current()) return
                if (e is FiloHttpException && e.status in setOf(401, 403)) {
                    turns.clear()
                    ledger.apply(client.address, RemoteInteractionFeed(emptyList()), null)
                }
                delay(retry)
                retry = (retry * 2).coerceAtMost(60_000L)
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
