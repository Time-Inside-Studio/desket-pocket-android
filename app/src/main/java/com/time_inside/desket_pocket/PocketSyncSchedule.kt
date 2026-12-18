package com.time_inside.desket_pocket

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
    "package.install" -> 0L
    "memory.add", "memory.update", "memory.delete", "memory.extract", "memory.remember", "session.update",
    "event.save", "event.delete", "wardrobe.confirm", "role.action",
    "model.save", "character.preferences", "book.save", "book.delete", "book.settings", "chat.send" -> 3000L
    else -> null
}

internal fun retryDelay(failures: Int): Long = when (failures) {
    1 -> 5_000L
    2 -> 15_000L
    3 -> 30_000L
    4 -> 60_000L
    else -> 300_000L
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

internal class PocketSyncSchedule(
    context: Context,
    private val scope: CoroutineScope,
    private val sync: PocketSync,
    private val running: () -> Job?,
    private val start: () -> Unit,
) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var timer: Job? = null
    private var watching: Job? = null
    private var active = false
    private val store = PeerStore(context)
    private var quietMinutes = 0
    private var urgent = false
    private var watchFailures = 0
    private val ready get() = active && sync.automaticReady

    private fun periodic(minutes: Int = quietMinutes) {
        schedule(syncWait(System.currentTimeMillis(), store.checkedAt, store.failures, minutes), immediate = false)
    }

    fun standby(minutes: Int) {
        if (quietMinutes == minutes) return
        quietMinutes = minutes
        if (!ready) return
        watching?.cancel()
        watching = null
        if (!urgent && running()?.isActive != true) periodic()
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
                        if (callback === owner) schedule(3000L)
                    }
                    reconnecting = false
                    previous = next
                }
            }
            runCatching { manager.registerDefaultNetworkCallback(observer); callback = observer }
        }
        if (running()?.isActive != true) {
            if (resumeMinutes > 0) periodic(resumeMinutes) else schedule(0L)
        }
    }

    fun pause() {
        timer?.cancel()
        timer = null
        urgent = false
        watching?.cancel()
        watching = null
    }

    fun schedule(wait: Long, immediate: Boolean = true) {
        if (!ready) return
        timer?.cancel()
        urgent = immediate
        timer = scope.launch(start = CoroutineStart.LAZY) {
            delay(wait)
            running()?.join()
            timer = null
            urgent = false
            if (!ready) return@launch
            start()
        }
        timer?.start()
    }

    fun completed(success: Boolean) {
        store.checked(success)
        if (!ready || timer?.isActive == true) return
        periodic()
        if (success && quietMinutes == 0 && sync.supportsChanges) watching = scope.launch {
            try {
                sync.awaitChange()
                watchFailures = 0
                schedule(1500L)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                if (!urgent && quietMinutes == 0) schedule(retryDelay(++watchFailures), immediate = false)
            }
        }
    }
}
