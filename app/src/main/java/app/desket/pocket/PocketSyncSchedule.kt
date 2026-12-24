package app.desket.pocket

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun syncDelay(method: String): Long? = when (method) {
    "package.install", "role.action", "chat.send" -> 0L
    "memory.add", "memory.update", "memory.delete", "memory.undo", "session.delete", "memory.extract", "memory.remember", "session.update",
    "event.save", "event.delete", "wardrobe.confirm",
    "model.save", "model.guide", "model.provider.select", "model.import", "character.preferences", "book.save", "book.delete", "book.settings" -> 150L
    else -> null
}

// Back off rapidly to 5 minutes once a peer fails 3+ times (treated as offline/unreachable).
internal fun retryDelay(failures: Int): Long = when (failures) {
    1 -> 1_000L
    2 -> 3_000L
    3 -> 10_000L
    4 -> 60_000L
    else -> 300_000L
}

internal data class MemberCheck(val checkedAt: Long, val failures: Int) {
    fun waitMs(now: Long, quietMinutes: Int) = syncWait(now, checkedAt, failures, quietMinutes)
    fun due(now: Long, periodic: Boolean, forced: Boolean, minutes: Int) =
        forced || (!periodic && failures == 0) || waitMs(now, minutes) == 0L
}

internal fun syncWait(now: Long, checkedAt: Long, failures: Int, quietMinutes: Int): Long {
    if (checkedAt <= 0L || now < checkedAt) return 0L
    val interval = when {
        quietMinutes > 0 && failures >= 3 -> 60 * 60_000L
        quietMinutes > 0 && failures > 0 -> 30 * 60_000L
        quietMinutes > 0 -> quietMinutes * 60_000L
        failures > 0 -> retryDelay(failures)
        else -> 300_000L
    }
    return (interval - (now - checkedAt)).coerceAtLeast(0L)
}

internal data class SyncAlarm(val deadline: Long, val immediate: Boolean) {
    fun merge(next: SyncAlarm) = SyncAlarm(minOf(deadline, next.deadline), immediate || next.immediate)
}

internal class PocketSyncSchedule(
    context: Context,
    private val scope: CoroutineScope,
    private val sync: PocketSync,
    private val running: () -> Job?,
    private val networkChanged: () -> Unit,
    private val onRemoteRemoved: (pin: String) -> Unit = {},
    private val start: (Boolean, Int) -> Unit,
) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var timer: Job? = null
    private var active = false
    private val store = PeerStore(context)
    private var quietMinutes = 0
    private var alarm: SyncAlarm? = null
    private val urgent get() = alarm?.immediate == true
    private val ready get() = active && sync.automaticReady

    private fun periodic(minutes: Int = quietMinutes) {
        schedule(store.nextWait(minutes), immediate = false)
    }

    fun standby(minutes: Int) {
        if (quietMinutes == minutes) return
        quietMinutes = minutes
        if (!ready) return
        if (minutes > 0) {
            sync.stopWatching()
            if (!urgent && running()?.isActive != true) { pauseTimer(); periodic() }
        } else {
            // Returning from deep sleep to active: immediately restore live WebSocket.
            if (running()?.isActive != true) schedule(0L)
        }
    }

    fun activity(visible: Boolean, minutes: Int = 0, resumeMinutes: Int = 0) {
        active = visible
        quietMinutes = minutes
        if (!ready) {
            pause()
            callback?.let { runCatching { manager.unregisterNetworkCallback(it) } }
            callback = null
            return
        }
        if (callback == null) {
            val observer = object : ConnectivityManager.NetworkCallback() {
                private var reconnecting = manager.activeNetwork == null
                private var previous: Pair<Network, LinkProperties>? = null
                override fun onLost(network: Network) {
                    reconnecting = true
                }
                override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
                    val next = network to properties
                    val owner = this
                    if (reconnecting || previous != null && previous != next) scope.launch {
                        if (callback === owner) { networkChanged(); sync.wakeAll(); schedule(300L) }
                    }
                    reconnecting = false
                    previous = next
                }
            }
            runCatching { manager.registerDefaultNetworkCallback(observer); callback = observer }
        }
        if (resumeMinutes == 0) sync.wakeAll()
        if (running()?.isActive != true) {
            if (resumeMinutes > 0) periodic(resumeMinutes) else schedule(0L)
        }
    }

    fun pauseTimer() {
        timer?.cancel()
        timer = null
        alarm = null
    }

    fun pause() {
        pauseTimer()
        sync.stopWatching()
    }

    fun schedule(wait: Long, immediate: Boolean = true) {
        if (!ready) return
        val now = android.os.SystemClock.elapsedRealtime()
        val next = SyncAlarm(now + wait, immediate)
        val merged = alarm?.merge(next) ?: next
        if (timer?.isActive == true && alarm == merged) return
        timer?.cancel()
        alarm = merged
        timer = scope.launch(start = CoroutineStart.LAZY) {
            delay((merged.deadline - now).coerceAtLeast(0L))
            running()?.join()
            timer = null
            alarm = null
            if (!ready) return@launch
            start(!merged.immediate, quietMinutes)
        }
        timer?.start()
    }

    fun completed(success: Boolean) {
        if (!ready) return
        if (!urgent) {
            if (!success && store.nextWait(quietMinutes) == 0L) schedule(3000L, immediate = false)
            else periodic()
        }
        watchConnected()
    }

    fun watchConnected() {
        if (!ready) return
        if (quietMinutes == 0 && sync.supportsChanges) {
            sync.ensureWatching(
                scope = scope,
                onRemoteChange = { schedule(50L) },
                onDisconnect = { if (!urgent && quietMinutes == 0) periodic() },
                onRemoteRemoved = onRemoteRemoved,
            )
        } else {
            sync.stopWatching()
        }
    }
}
