package app.desket.pocket

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.InterfaceAddress
import java.net.NetworkInterface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private const val discoveryPort = 39762
internal const val servicePort = 39761
internal const val alternateServicePort = 39763
internal fun isServicePort(port: Int) = port == servicePort || port == alternateServicePort
private val fingerprintPattern = Regex("[A-Za-z0-9_-]{43}")
private val ipv6LiteralPattern = Regex("[0-9a-fA-F:]{2,39}")

internal enum class SyncNetwork { LAN, TAILSCALE, IPV6, PUBLIC }

private val hostnameLabel = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")
private val domainSuffix = Regex("[A-Za-z]{2,63}")

internal fun validSyncPort(port: Int, network: SyncNetwork?) =
    isServicePort(port) || port == 443 && network == SyncNetwork.PUBLIC

internal fun connectionName(endpoint: String): String = when (syncNetwork(splitEndpoint(endpoint)?.first.orEmpty())) {
    SyncNetwork.TAILSCALE -> "私人网络"
    SyncNetwork.PUBLIC -> if (endpoint.startsWith("dk-") && endpoint.endsWith(":443")) "加密中继" else "公网直连"
    SyncNetwork.IPV6 -> "公网直连"
    SyncNetwork.LAN -> "局域网直连"
    null -> "自动选择"
}

internal fun stripZone(address: String): String = address.substringBefore('%')

internal fun formatEndpoint(host: String, port: Int): String = if (':' in host) "[$host]:$port" else "$host:$port"

internal fun splitEndpoint(endpoint: String): Pair<String, Int>? {
    val trimmed = endpoint.trim()
    val host: String
    val portText: String
    if (trimmed.startsWith('[')) {
        val close = trimmed.indexOf("]:")
        if (close <= 1) return null
        host = trimmed.substring(1, close)
        portText = trimmed.substring(close + 2)
        if (':' !in host || '%' in host) return null
    } else {
        val colon = trimmed.indexOf(':')
        if (colon <= 0 || trimmed.indexOf(':', colon + 1) >= 0) return null
        host = trimmed.substring(0, colon)
        portText = trimmed.substring(colon + 1)
    }
    val port = portText.toIntOrNull()?.takeIf { it in 1..65535 && it.toString() == portText } ?: return null
    return host to port
}

internal fun syncNetwork(address: String): SyncNetwork? {
    val clean = address.trim()
    if ('%' in clean || clean.isEmpty()) return null
    if (':' in clean) {
        if (!ipv6LiteralPattern.matches(clean) || clean.count { it == ':' } < 2) return null
        val parsed = runCatching { InetAddress.getByName(clean) }.getOrNull() as? Inet6Address ?: return null
        val bytes = parsed.address
        if (bytes.size != 16) return null
        val b0 = bytes[0].toInt() and 0xff
        val b1 = bytes[1].toInt() and 0xff
        val b2 = bytes[2].toInt() and 0xff
        val b3 = bytes[3].toInt() and 0xff
        val b4 = bytes[4].toInt() and 0xff
        val b5 = bytes[5].toInt() and 0xff
        if (b0 == 0xfd && b1 == 0x7a && b2 == 0x11 && b3 == 0x5c && b4 == 0xa1 && b5 == 0xe0) return SyncNetwork.TAILSCALE
        if ((b0 and 0xfe) == 0xfc) return SyncNetwork.LAN
        if ((b0 and 0xe0) == 0x20) return SyncNetwork.IPV6
        return null
    }
    val parts = clean.split('.')
    if (clean.length <= 90 && parts.size >= 2 && domainSuffix.matches(parts.last()) && parts.all(hostnameLabel::matches)) {
        return SyncNetwork.PUBLIC
    }
    if (parts.size != 4) return null
    val (first, second, third) = parts.map { part ->
        part.toIntOrNull()?.takeIf { it in 0..255 && it.toString() == part } ?: return null
    }
    return when {
        first == 10 || first == 192 && second == 168 || first == 172 && second in 16..31 -> SyncNetwork.LAN
        first == 100 && second in 64..127 && !(second == 100 && (third == 0 || third == 100)) &&
            !(second == 115 && third in 92..93) -> SyncNetwork.TAILSCALE
        first !in 1..223 || first == 127 || first == 100 && second in 64..127 || first == 169 && second == 254 -> null
        first == 192 && second == 0 && third in setOf(0, 2) -> null
        first == 198 && (second in 18..19 || second == 51 && third == 100) -> null
        first == 203 && second == 0 && third == 113 -> null
        else -> SyncNetwork.PUBLIC
    }
}

internal data class TailnetRoute(val network: Network, val addresses: List<String>)

@Suppress("DEPRECATION")
internal fun activeTailnet(context: Context): TailnetRoute? {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
    val networks = (listOfNotNull(manager.activeNetwork) + runCatching { manager.allNetworks.toList() }.getOrDefault(emptyList())).distinct()
    for (network in networks) {
        if (manager.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) continue
        val addresses = manager.getLinkProperties(network)?.linkAddresses.orEmpty()
            .mapNotNull { it.address.hostAddress?.let(::stripZone) }
            .filter { syncNetwork(it) == SyncNetwork.TAILSCALE }
            .distinct()
        if (addresses.isNotEmpty()) return TailnetRoute(network, addresses)
    }
    return null
}

internal fun discoveryAnnouncement(address: String, payload: String): Pair<String, String>? {
    if (':' in address || syncNetwork(address) != SyncNetwork.LAN) return null
    return runCatching {
        val message = JSONObject(payload)
        val fingerprint = message.optString("fingerprint")
        if (message.optString("protocol") != "desket-pocket-v1" || !fingerprintPattern.matches(fingerprint)) null
        else "$address:$servicePort" to fingerprint
    }.getOrNull()
}

// Mobile data and VPNs also use private addresses. Prefer the active physical
// LAN, keeping hotspot interfaces available even when Android has no default Wi-Fi route.
internal fun listenerAddresses(links: List<Pair<String, String>>, preferred: String?): List<String> = links
    .filter { (name, ip) ->
        val network = syncNetwork(ip)
        val physical = name == preferred || listOf("wlan", "wifi", "eth", "ap", "swlan").any(name::startsWith)
        physical && network != null && network != SyncNetwork.TAILSCALE ||
            name.startsWith("rmnet") && network in setOf(SyncNetwork.IPV6, SyncNetwork.PUBLIC)
    }
    .sortedWith(compareBy({ ':' in it.second }, { it.first != preferred }, { !it.first.startsWith("wlan") }))
    .map { it.second }.distinct()

internal fun listenerAddress(links: List<Pair<String, String>>, preferred: String?) = listenerAddresses(links, preferred).firstOrNull()

internal fun syncDataAllowed(context: Context): Boolean {
    val preferences = context.getSharedPreferences("pocket-qr", Context.MODE_PRIVATE)
    if (preferences.getBoolean("cellular", true)) return true
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val network = manager.activeNetwork ?: return false
    val capabilities = manager.getNetworkCapabilities(network) ?: return false
    return !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
        (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || !manager.isActiveNetworkMetered)
}

internal fun syncRouteAllowed(mode: String, host: String): Boolean = when (mode) {
    "lan" -> syncNetwork(host) == SyncNetwork.LAN
    "direct" -> !host.startsWith("dk-", ignoreCase = true)
    else -> true
}

internal fun connectionIssue(failure: Throwable): String {
    val causes = generateSequence(failure) { it.cause }.take(6).toList()
    return when {
        causes.any { it is java.security.cert.CertificateException || it is javax.net.ssl.SSLPeerUnverifiedException } -> "设备身份已变化，请核对设备后重新配对"
        causes.any { it is java.net.UnknownHostException || it is java.net.NoRouteToHostException } -> "设备地址暂时不可达，请更新地址或重新发现设备"
        causes.any { it is java.net.ConnectException } -> "连接被拒绝，请检查对方的同步开关、端口与防火墙"
        else -> "设备暂未响应，请确认设备在线或使用中继"
    }
}

internal fun listenerAddresses(context: Context): List<InetAddress> {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val preferred = manager.activeNetwork?.let { network ->
        val caps = manager.getNetworkCapabilities(network) ?: return@let null
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
            !(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) null
        else manager.getLinkProperties(network)?.interfaceName
    }
    val links = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
        .flatMap { link -> link.inetAddresses.toList().map { link.name to stripZone(it.hostAddress.orEmpty()) } }
    return (listenerAddresses(links, preferred) + activeTailnet(context)?.addresses.orEmpty()).distinct().map { InetAddress.getByName(it) }
}

internal fun ipv4LanInterfaces(): List<InterfaceAddress> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
        .flatMap { it.interfaceAddresses }
        .filter { it.address is Inet4Address && syncNetwork(it.address.hostAddress.orEmpty()) == SyncNetwork.LAN }
}.getOrDefault(emptyList())

internal fun localAddresses(tailnet: TailnetRoute?): List<String> {
    val all = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.interfaceAddresses }
            .mapNotNull { it.address.hostAddress?.let(::stripZone) }
            .filter { syncNetwork(it) != null }
    }.getOrDefault(emptyList())
    return (tailnet?.addresses.orEmpty() + all).distinct().take(24)
}

internal fun sameSubnet(endpoint: String, links: List<InterfaceAddress>): Boolean {
    val host = splitEndpoint(endpoint)?.first ?: return false
    if (':' in host || syncNetwork(host) != SyncNetwork.LAN) return false
    val target = host.split('.').mapNotNull { it.toIntOrNull() }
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
    val (host, port) = splitEndpoint(it) ?: return@filter false
    val network = syncNetwork(host)
    validSyncPort(port, network) && when (network) {
        SyncNetwork.LAN, SyncNetwork.IPV6, SyncNetwork.PUBLIC -> true
        SyncNetwork.TAILSCALE -> vpn
        null -> false
    }
}.take(32)

internal fun reconnectRoutes(addresses: List<String>, vpn: Boolean): List<String> {
    val known = routeCandidates(addresses, vpn)
    val backup = known.mapNotNull { value ->
        val (host, port) = splitEndpoint(value) ?: return@mapNotNull null
        if (port == 443) return@mapNotNull null
        formatEndpoint(host, if (port == servicePort) alternateServicePort else servicePort)
    }
    return (known.take(4) + backup.take(4) + known + backup).distinct().take(32)
}

internal fun cachedRoutes(current: String, advertised: List<String>, previous: List<String>): Set<String> {
    // Retain public targets only after an explicit invitation or verified connection.
    val valid = routeCandidates(listOf(current) + advertised, vpn = true).filter {
        it == current || syncNetwork(splitEndpoint(it)?.first.orEmpty()) != SyncNetwork.PUBLIC
    }
    val prevValid = routeCandidates(previous, vpn = true)
    val kept = mutableListOf<String>()
    val tailV4 = valid.firstOrNull { val h = splitEndpoint(it)?.first.orEmpty(); ':' !in h && syncNetwork(h) == SyncNetwork.TAILSCALE }
        ?: prevValid.firstOrNull { val h = splitEndpoint(it)?.first.orEmpty(); ':' !in h && syncNetwork(h) == SyncNetwork.TAILSCALE }
    val tailV6 = valid.firstOrNull { val h = splitEndpoint(it)?.first.orEmpty(); ':' in h && syncNetwork(h) == SyncNetwork.TAILSCALE }
        ?: prevValid.firstOrNull { val h = splitEndpoint(it)?.first.orEmpty(); ':' in h && syncNetwork(h) == SyncNetwork.TAILSCALE }
    val ipv6 = valid.firstOrNull { val h = splitEndpoint(it)?.first.orEmpty(); ':' in h && syncNetwork(h) != SyncNetwork.TAILSCALE }
        ?: prevValid.firstOrNull { val h = splitEndpoint(it)?.first.orEmpty(); ':' in h && syncNetwork(h) != SyncNetwork.TAILSCALE }
    if (tailV4 != null) kept.add(tailV4)
    if (tailV6 != null) kept.add(tailV6)
    if (ipv6 != null) kept.add(ipv6)
    prevValid.firstOrNull { syncNetwork(splitEndpoint(it)?.first.orEmpty()) == SyncNetwork.PUBLIC }?.let(kept::add)
    return (kept + valid).distinct().take(24).toSet()
}

internal fun orderPairingEndpoints(endpoints: List<String>, vpn: Boolean, nearby: (String) -> Boolean): List<String> {
    val distinct = endpoints.distinct()
    val usable = distinct.filter { endpoint ->
        val host = splitEndpoint(endpoint)?.first ?: return@filter false
        syncNetwork(host) != SyncNetwork.TAILSCALE || vpn
    }.ifEmpty { distinct }
    val same = usable.filter(nearby)
    val rest = usable.filterNot(nearby)
    val tail = rest.filter { syncNetwork(splitEndpoint(it)?.first.orEmpty()) == SyncNetwork.TAILSCALE }
    val other = rest.filter { syncNetwork(splitEndpoint(it)?.first.orEmpty()) != SyncNetwork.TAILSCALE }
    return same + tail + other
}

internal suspend fun selectRoute(candidates: List<String>, nearby: (String) -> Boolean, latency: (String) -> Long?): String = coroutineScope {
    val (direct, remote) = candidates.partition(nearby)
    for (group in listOf(direct, remote)) {
        if (group.isEmpty()) continue
        val winner = CompletableDeferred<String?>()
        val remaining = java.util.concurrent.atomic.AtomicInteger(group.size)
        val probes = group.map { endpoint ->
            launch(Dispatchers.IO) {
                if (endpoint.startsWith("dk-")) kotlinx.coroutines.delay(350L)
                val ms = latency(endpoint)
                if (ms != null) {
                    winner.complete(endpoint)
                } else if (remaining.decrementAndGet() == 0) {
                    winner.complete(null)
                }
            }
        }
        val selected = try { winner.await() } finally { probes.forEach { it.cancel() } }
        if (selected != null) return@coroutineScope selected
    }
    throw java.io.IOException("同步地址暂时不可达")
}

internal suspend fun bestPeer(peer: PocketPeer, addresses: List<String>, tailnet: TailnetRoute?, skipSaved: Boolean = false): PocketPeer {
    val candidates = reconnectRoutes(listOf(peer.address) + addresses, tailnet != null).filterNot { skipSaved && it == peer.address }
    val links = kotlinx.coroutines.withContext(Dispatchers.IO) { ipv4LanInterfaces() }
    val failures = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
    val selected = try { selectRoute(candidates, { sameSubnet(it, links) }) { endpoint ->
        runCatching {
            val candidate = peer.at(endpoint, tailnet)
            val start = System.nanoTime()
            candidate.request("hello", JSONObject())
            System.nanoTime() - start
        }.onFailure { failures.add(it) }.getOrNull()
    } } catch (failure: java.io.IOException) {
        val cause = failures.firstOrNull { it is javax.net.ssl.SSLException } ?: failures.firstOrNull() ?: failure
        throw java.io.IOException(connectionIssue(cause), cause)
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
