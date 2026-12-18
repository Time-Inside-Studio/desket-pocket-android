package com.time_inside.desket_pocket

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.InterfaceAddress
import java.net.NetworkInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject

private const val discoveryPort = 39762
internal const val servicePort = 39761
private val fingerprintPattern = Regex("[A-Za-z0-9_-]{43}")

internal enum class SyncNetwork { LAN, TAILSCALE }

internal fun syncNetwork(address: String): SyncNetwork? {
    val parts = address.split('.')
    if (parts.size != 4) return null
    val (first, second, third) = parts.map { part ->
        part.toIntOrNull()?.takeIf { it in 0..255 && it.toString() == part } ?: return null
    }
    return when {
        first == 10 || first == 192 && second == 168 || first == 172 && second in 16..31 -> SyncNetwork.LAN
        first == 100 && second in 64..127 && !(second == 100 && (third == 0 || third == 100)) &&
            !(second == 115 && third in 92..93) -> SyncNetwork.TAILSCALE
        else -> null
    }
}

internal data class TailnetRoute(val network: Network, val addresses: List<String>)

internal fun activeTailnet(context: Context): TailnetRoute? {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val network = manager.activeNetwork ?: return null
    if (manager.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) return null
    val addresses = manager.getLinkProperties(network)?.linkAddresses.orEmpty().mapNotNull { it.address.hostAddress }
        .filter { syncNetwork(it) == SyncNetwork.TAILSCALE }
    return if (addresses.isEmpty()) null else TailnetRoute(network, addresses)
}

internal fun discoveryAnnouncement(address: String, payload: String): Pair<String, String>? {
    if (syncNetwork(address) != SyncNetwork.LAN) return null
    return runCatching {
        val message = JSONObject(payload)
        val fingerprint = message.optString("fingerprint")
        if (message.optString("protocol") != "desket-pocket-v1" || !fingerprintPattern.matches(fingerprint)) null
        else "$address:$servicePort" to fingerprint
    }.getOrNull()
}

private fun interfaces() = runCatching {
    NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
        .flatMap { it.interfaceAddresses }.filter { it.address is Inet4Address && syncNetwork(it.address.hostAddress.orEmpty()) == SyncNetwork.LAN }
}.getOrDefault(emptyList())

internal fun localAddresses(tailnet: TailnetRoute?): List<String> =
    (tailnet?.addresses.orEmpty() + interfaces().mapNotNull { it.address.hostAddress }).distinct()

private fun sameSubnet(endpoint: String, links: List<InterfaceAddress>): Boolean {
    if (syncNetwork(endpoint.substringBefore(':')) != SyncNetwork.LAN) return false
    val target = endpoint.substringBefore(':').split('.').mapNotNull { it.toIntOrNull() }
    if (target.size != 4) return false
    return links.any { entry ->
        val prefix = entry.networkPrefixLength.toInt()
        if (prefix !in 1..32) return@any false
        val local = entry.address.address
        val mask = (-1L shl (32 - prefix)) and 0xffffffffL
        val left = local.fold(0L) { value, octet -> (value shl 8) or (octet.toInt() and 255).toLong() }
        val right = target.fold(0L) { value, octet -> (value shl 8) or octet.toLong() }
        left and mask == right and mask
    }
}

internal fun routeCandidates(addresses: List<String>, vpn: Boolean): List<String> = addresses.distinct().filter {
    val host = it.substringBefore(':')
    it == "$host:$servicePort" && when (syncNetwork(host)) {
        SyncNetwork.LAN -> true
        SyncNetwork.TAILSCALE -> vpn
        null -> false
    }
}.take(32)

internal fun cachedRoutes(current: String, advertised: List<String>, previous: List<String>): Set<String> {
    val valid = routeCandidates(listOf(current) + advertised, vpn = true)
    val tailnet = valid.firstOrNull { syncNetwork(it.substringBefore(':')) == SyncNetwork.TAILSCALE }
        ?: routeCandidates(previous, vpn = true).firstOrNull { syncNetwork(it.substringBefore(':')) == SyncNetwork.TAILSCALE }
    return (listOfNotNull(tailnet) + valid).distinct().take(16).toSet()
}

internal suspend fun selectRoute(candidates: List<String>, nearby: (String) -> Boolean, latency: (String) -> Long?): String = coroutineScope {
    val (direct, remote) = candidates.partition(nearby)
    for (group in listOf(direct, remote)) {
        val fastest = group.map { endpoint ->
            async(Dispatchers.IO) { latency(endpoint)?.let { endpoint to it } }
        }.awaitAll().filterNotNull().minByOrNull { it.second }
        if (fastest != null) return@coroutineScope fastest.first
    }
    throw java.io.IOException("同步地址暂时不可达")
}

internal suspend fun bestPeer(peer: PocketPeer, addresses: List<String>, tailnet: TailnetRoute?): PocketPeer {
    val candidates = routeCandidates(listOf(peer.address) + addresses, tailnet != null)
    val links = kotlinx.coroutines.withContext(Dispatchers.IO) { interfaces() }
    val selected = selectRoute(candidates, { sameSubnet(it, links) }) { endpoint ->
        runCatching {
            val candidate = peer.at(endpoint, tailnet)
            val start = System.nanoTime()
            candidate.request("hello", JSONObject())
            System.nanoTime() - start
        }.getOrNull()
    }
    return peer.at(selected, tailnet)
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
                    if (packet.length == buffer.size) continue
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
