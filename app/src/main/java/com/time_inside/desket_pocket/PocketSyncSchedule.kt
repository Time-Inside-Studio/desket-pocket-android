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
    private var failures = 0
    private val ready get() = active && sync.automaticReady

    fun activity(visible: Boolean) {
        active = visible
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
        failures = 0
        schedule(0L)
    }

    fun pause() {
        timer?.cancel()
        timer = null
        watching?.cancel()
        watching = null
    }

    fun schedule(wait: Long) {
        if (!ready) return
        timer?.cancel()
        timer = scope.launch(start = CoroutineStart.LAZY) {
            delay(wait)
            running()?.join()
            timer = null
            if (!ready) return@launch
            start()
        }
        timer?.start()
    }

    fun completed(success: Boolean) {
        failures = if (success) 0 else failures + 1
        if (!ready || timer?.isActive == true) return
        schedule(if (success) 300_000L else retryDelay(failures))
        if (success && sync.supportsChanges) watching = scope.launch {
            try {
                sync.awaitChange()
                schedule(1500L)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { schedule(5000L) }
        }
    }
}
