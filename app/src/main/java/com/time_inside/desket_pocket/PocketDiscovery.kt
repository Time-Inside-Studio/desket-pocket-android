package com.time_inside.desket_pocket

import android.content.Context
import android.net.wifi.WifiManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject

private const val discoveryPort = 39762
private const val servicePort = 39761
private val fingerprintPattern = Regex("[A-Za-z0-9_-]{43}")

private fun privateAddress(address: String): Boolean {
    val parts = address.split('.').map { it.toIntOrNull() }
    return parts.size == 4 && parts.all { it != null && it in 0..255 } &&
        (parts[0] == 10 || parts[0] == 192 && parts[1] == 168 ||
            parts[0] == 172 && parts[1]!! in 16..31)
}

internal fun discoveryAnnouncement(address: String, payload: String): Pair<String, String>? {
    if (!privateAddress(address)) return null
    return runCatching {
        val message = JSONObject(payload)
        val fingerprint = message.optString("fingerprint")
        if (message.optString("protocol") != "desket-pocket-v1" || !fingerprintPattern.matches(fingerprint)) null
        else "$address:$servicePort" to fingerprint
    }.getOrNull()
}

private fun interfaces() = runCatching {
    NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
        .flatMap { it.interfaceAddresses }.filter { it.address is Inet4Address && privateAddress(it.address.hostAddress.orEmpty()) }
}.getOrDefault(emptyList())

internal fun localAddresses(): List<String> = interfaces().mapNotNull { it.address.hostAddress }.distinct()

private fun sameSubnet(endpoint: String): Boolean {
    val target = endpoint.substringBefore(':').split('.').mapNotNull { it.toIntOrNull() }
    if (target.size != 4) return false
    return interfaces().any { entry ->
        val prefix = entry.networkPrefixLength.toInt()
        if (prefix !in 1..32) return@any false
        val local = entry.address.address
        val mask = (-1L shl (32 - prefix)) and 0xffffffffL
        val left = local.fold(0L) { value, octet -> (value shl 8) or (octet.toInt() and 255).toLong() }
        val right = target.fold(0L) { value, octet -> (value shl 8) or octet.toLong() }
        left and mask == right and mask
    }
}

internal suspend fun bestPeer(peer: PocketPeer, addresses: List<String>): PocketPeer = coroutineScope {
    val candidates = (addresses + peer.address).distinct().filter {
        it.endsWith(":$servicePort") && privateAddress(it.substringBefore(':'))
    }.take(32)
    val results = candidates.map { endpoint ->
        async(Dispatchers.IO) {
            runCatching {
                val candidate = peer.at(endpoint)
                val start = System.nanoTime()
                candidate.request("hello", JSONObject())
                Triple(candidate, sameSubnet(endpoint), System.nanoTime() - start)
            }.getOrNull()
        }
    }.awaitAll().filterNotNull()
    results.sortedWith(compareByDescending<Triple<PocketPeer, Boolean, Long>> { it.second }.thenBy { it.third })
        .firstOrNull()?.first ?: peer
}

internal class PocketDiscovery(context: Context) {
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val seen = mutableMapOf<String, Pair<String, Long>>()
    private var socket: DatagramSocket? = null
    private var lock: WifiManager.MulticastLock? = null

    @Synchronized fun start() {
        if (socket != null) return
        val listener = DatagramSocket(null)
        try {
            listener.reuseAddress = true
            listener.bind(InetSocketAddress(discoveryPort))
            val multicast = wifi.createMulticastLock("desket-discovery")
            multicast.acquire()
            lock = multicast
            socket = listener
        } catch (error: Exception) {
            listener.close()
            throw error
        }
        Thread({
            val buffer = ByteArray(1024)
            while (!listener.isClosed) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    listener.receive(packet)
                    val address = packet.address.hostAddress.orEmpty()
                    if (!privateAddress(address) || packet.length == buffer.size) continue
                    val announcement = discoveryAnnouncement(address, String(packet.data, packet.offset, packet.length, Charsets.UTF_8)) ?: continue
                    synchronized(this) {
                        if (socket === listener) {
                            if (seen.size >= 256 && !seen.containsKey(address)) seen.remove(seen.minByOrNull { it.value.second }?.key)
                            seen[address] = announcement.second to System.currentTimeMillis()
                        }
                    }
                } catch (_: Exception) { }
            }
        }, "pocket-discovery").apply { isDaemon = true; start() }
    }

    @Synchronized fun stop() {
        socket?.close()
        socket = null
        lock?.let { if (it.isHeld) it.release() }
        lock = null
        seen.clear()
    }

    @Synchronized fun devices(): JSONArray {
        val now = System.currentTimeMillis()
        seen.entries.removeAll { now - it.value.second > 15000 }
        return JSONArray().apply {
            seen.forEach { (address, value) -> put(JSONObject().put("address", "$address:$servicePort").put("fingerprint", value.first)) }
        }
    }
}
