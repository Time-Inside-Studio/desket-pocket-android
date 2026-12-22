package app.desket.pocket

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.Date
import javax.security.auth.x500.X500Principal
import org.json.JSONArray
import org.json.JSONObject

internal fun groupProof(id: String, caller: String, target: String, nonce: String) =
    listOf("desket-group-v1", id, caller, target, nonce).joinToString("|").toByteArray()

internal fun verifyGroupProof(id: String, caller: String, target: String, nonce: String, data: JSONObject) {
    val cert = Base64.getDecoder().decode(data.getString("cert").also { require(it.length <= 8192) })
    require(Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(cert)) == caller)
    val key = CertificateFactory.getInstance("X.509").generateCertificate(cert.inputStream()).publicKey
    val proof = Signature.getInstance("SHA256withECDSA")
    proof.initVerify(key)
    proof.update(groupProof(id, caller, target, nonce))
    require(proof.verify(Base64.getDecoder().decode(data.getString("signature").also { require(it.length <= 128) })))
}

internal fun needsMemberConnection(outgoing: Boolean, live: Boolean, incoming: Boolean, wakeDue: Boolean) =
    !outgoing && !live && (!incoming || wakeDue)

internal class PocketGroup(private val context: Context) {
    companion object {
        const val alias = "desket.pocket.listener.v2"
        private val format = Regex("[A-Za-z0-9_-]{43}")
        private val encoder = Base64.getUrlEncoder().withoutPadding()
        private fun digest(bytes: ByteArray) = encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes))
        private val unlinkedSince = java.util.concurrent.ConcurrentHashMap<String, Long>()
    }
    private val state = context.getSharedPreferences("pocket-group", Context.MODE_PRIVATE)
    val id get() = state.getString("id", "").orEmpty()
    val pin get() = state.getString("pin", "").orEmpty()
    var endpoints: List<String>
        get() = state.getString("endpoints", "").orEmpty().split(',').filter { it.isNotBlank() }
        set(value) { state.edit().putString("endpoints", value.take(4).joinToString(",")).apply() }
    private val peers get() = JSONObject(state.getString("peers", "{}")!!)
    private val blocked get() = state.getStringSet("removed", emptySet()).orEmpty().toSet()
    fun nearby(member: String): List<String> = if (removed(member)) emptyList() else listOfNotNull(state.getString("near.$member", null))
    fun routes(member: String): List<String> = if (removed(member) || !peers.has(member)) emptyList() else peers.getJSONArray(member).strings()
    fun removed(member: String) = member in blocked
    fun link(owner: String) = state.getString("owner.$owner", "").orEmpty()
    fun link(owner: String, member: String) { state.edit().putString("owner.$owner", member).apply() }
    fun platform(owner: String) = state.getString("platform.$owner", "").orEmpty()
    fun rememberPlatform(owner: String, value: String) {
        if (value in setOf("iOS", "Android", "PC")) state.edit().putString("platform.$owner", value).apply()
    }
    fun discovered(member: String, addresses: List<String>) {
        if (removed(member) || !peers.has(member)) return
        val address = routeCandidates(addresses, true).firstOrNull() ?: return
        if (address !in nearby(member)) state.edit().putString("near.$member", address).apply()
    }
    fun resetIfEmpty() {
        if (peers.length() != 0 || context.getSharedPreferences("pocket-listener", Context.MODE_PRIVATE).all.isNotEmpty() ||
            context.getSharedPreferences("pocket-devices", Context.MODE_PRIVATE).getStringSet("devices", emptySet()).orEmpty().isNotEmpty()) return
        state.edit().remove("id").remove("removed").apply()
    }
    fun forget(member: String) {
        if (member.isEmpty()) return
        val rows = peers
        rows.remove(member)
        state.edit().putStringSet("removed", blocked + member).putString("peers", rows.toString()).apply()
    }
    fun keys(): KeyStore = synchronized(PocketGroup::class.java) {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!keys.containsAlias(alias)) {
            val now = System.currentTimeMillis()
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                // Conscrypt signs an already hashed TLS transcript with the Keystore key.
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_NONE)
                .setCertificateSubject(X500Principal("CN=Desket Pocket"))
                .setCertificateSerialNumber(BigInteger.ONE)
                .setCertificateNotBefore(Date(now - 86_400_000L))
                .setCertificateNotAfter(Date(now + 5L * 365 * 86_400_000L))
                .build()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                initialize(spec)
                generateKeyPair()
            }
        }
        val cert = keys.getCertificate(alias)
        state.edit().putString("pin", digest(cert.encoded)).apply()
        keys
    }
    fun packet(): JSONObject? {
        if (pin.isEmpty()) return null
        val rows = peers
        return json("id" to id, "self" to pin, "endpoints" to JSONArray(endpoints), "removed" to JSONArray(blocked.toList()),
            "peers" to JSONArray(rows.keys().asSequence().map { json("pin" to it, "endpoints" to JSONArray(rows.getJSONArray(it).strings().take(4))) }.toList()))
    }
    fun receive(data: JSONObject?, expected: String = "", owner: String = "", joining: Boolean = false, established: Boolean = false): Boolean {
        if (data == null || pin.isEmpty()) return false
        val source = data.getString("self")
        val group = data.optString("id")
        val known = expected.ifEmpty { link(owner) }
        require(source.matches(format) && source != pin && (known.isEmpty() || source == known))
        require(group.isEmpty() || group.matches(format) && (established || id.isEmpty() || group == id)) { "设备已在其他设备组中" }
        val removed = blocked + (if (joining) emptyList() else data.optJSONArray("removed")?.strings().orEmpty().filter { it.matches(format) }.take(128))
        require(source !in removed && pin !in removed && removed.size <= 128) { "设备已移出组" }
        val rows = peers
        val old = rows.toString()
        removed.forEach { rows.remove(it) }
        fun add(key: String, routes: JSONArray?) {
            if (!key.matches(format) || key == pin || key in removed || !rows.has(key) && rows.length() >= 32) return
            val list = routeCandidates(routes?.strings().orEmpty().take(4), true)
            if (!rows.has(key)) {
                rows.put(key, JSONArray(list.take(4)))
            } else if (list.isNotEmpty()) {
                val existing = rows.getJSONArray(key).strings()
                if (key == source || existing.isEmpty()) {
                    rows.put(key, JSONArray((list + existing).distinct().take(8)))
                } else {
                    val unseen = list.filter { it !in existing }
                    if (unseen.isNotEmpty()) {
                        rows.put(key, JSONArray((existing.take(4) + unseen + existing.drop(4)).take(8)))
                    }
                }
            }
        }
        add(source, data.optJSONArray("endpoints"))
        if (!joining) data.rows("peers").take(32).forEach { add(it.optString("pin"), it.optJSONArray("endpoints")) }
        if (owner.isNotEmpty()) link(owner, source)
        val groupId = listOf(id, group).filter { it.isNotBlank() }.minOrNull() ?: pin
        if (old == rows.toString() && blocked == removed && id == groupId) return false
        state.edit().putString("id", groupId).putString("peers", rows.toString()).putStringSet("removed", removed).apply()
        return true
    }
    private val challenges = mutableMapOf<String, Pair<String, Long>>()
    fun challenge(caller: String): JSONObject {
        require(peers.has(caller) && !removed(caller))
        val nonce = encoder.encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))
        challenges[caller] = nonce to (android.os.SystemClock.elapsedRealtime() + 30000)
        return json("nonce" to nonce, "wake" to true)
    }
    fun verify(caller: String, data: JSONObject) {
        val (nonce, until) = requireNotNull(challenges.remove(caller))
        require(until >= android.os.SystemClock.elapsedRealtime() && peers.has(caller) && !removed(caller))
        verifyGroupProof(id, caller, pin, nonce, data)
    }
    private val wakeAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    fun wakeNow(pin: String) { wakeAt.remove(pin) }
    fun hasUnlinkedPeers(store: PeerStore, live: Set<String>): Boolean {
        if (id.isEmpty() || pin.isEmpty()) return false
        val rows = peers
        val incoming = context.getSharedPreferences("pocket-listener", Context.MODE_PRIVATE).all.keys.map(::link).toSet()
        for (target in rows.keys()) {
            if (!removed(target) && needsMemberConnection(store.contains(target), target in live,
                    target in incoming, (wakeAt[target] ?: 0L) <= android.os.SystemClock.elapsedRealtime())) return true
        }
        return false
    }
    fun connect(store: PeerStore, tailnet: TailnetRoute?, live: Set<String>, onError: ((Exception) -> Unit)? = null): Boolean {
        if (id.isEmpty() || pin.isEmpty()) return false
        val rows = peers
        val incoming = context.getSharedPreferences("pocket-listener", Context.MODE_PRIVATE).all.keys.map(::link).toSet()
        var added = false
        val now = android.os.SystemClock.elapsedRealtime()
        for (target in rows.keys()) {
            if (removed(target)) continue
            val wake = target in incoming
            if (!needsMemberConnection(store.contains(target), target in live, wake, (wakeAt[target] ?: 0L) <= now)) {
                unlinkedSince.remove(target)
                continue
            }
            if (wake) wakeAt[target] = now + 60_000L
            if (!wake && target <= pin) {
                val first = unlinkedSince.getOrPut(target) { now }
                // Let the lower-pin peer initiate first; fall back to bidirectional connect after 5s.
                if (now - first < 5_000L) continue
            }
            fun tryAddresses(candidates: List<String>): Pair<Boolean, Exception?> {
                var lastErr: Exception? = null
                for (address in reconnectRoutes(candidates, tailnet != null)) {
                    try {
                        val peer = PocketPeer.parse(address + "#" + target + "." + pin).at(address, tailnet)
                        val reply = peer.request("challenge", JSONObject(), fastConnect = true)
                        if (wake && !reply.optBoolean("wake")) return true to null
                        val nonce = reply.getString("nonce")
                        require(nonce.matches(format))
                        val keyStore = keys()
                        val signer = Signature.getInstance("SHA256withECDSA")
                        signer.initSign(keyStore.getKey(alias, null) as PrivateKey)
                        signer.update(groupProof(id, pin, target, nonce))
                        val body = json("cert" to Base64.getEncoder().encodeToString(keyStore.getCertificate(alias).encoded),
                            "signature" to Base64.getEncoder().encodeToString(signer.sign()))
                        if (!store.automatic || store.needsReview || removed(target) || store.contains(target)) return false to null
                        if (wake) {
                            peer.request("wake", body.put("endpoints", JSONArray(endpoints)), fastConnect = true)
                            return true to null
                        }
                        val token = peer.request("member", body).getString("token")
                        if (!store.automatic || store.needsReview || removed(target) || store.contains(target)) return false to null
                        store.save(PocketPeer.parse(address + "#" + target + "." + token), selectNew = false)
                        unlinkedSince.remove(target)
                        return true to null
                    } catch (err: Exception) {
                        lastErr = err
                    }
                }
                return false to lastErr
            }
            val cached = (nearby(target) + rows.getJSONArray(target).strings()).distinct()
            var (ok, lastErr) = tryAddresses(cached)
            if (!ok) {
                val discovered = discoverPin(target, timeoutMs = 1500L)
                if (discovered.isNotEmpty()) {
                    state.edit().putString("near.$target", discovered.first()).apply()
                    val unseen = discovered.filter { it !in cached }
                    if (unseen.isNotEmpty()) {
                        val retry = tryAddresses(unseen)
                        ok = retry.first
                        if (retry.second != null) lastErr = retry.second
                    }
                }
            }
            if (ok) { if (!wake) added = true } else lastErr?.let { onError?.invoke(it) }
        }
        return added
    }
    private var registration: NsdManager.RegistrationListener? = null
    private var browser: NsdManager.DiscoveryListener? = null
    @Suppress("DEPRECATION")
    fun advertise(boundPort: Int = servicePort, onFound: (String) -> Unit) {
        val manager = context.getSystemService(NsdManager::class.java) ?: return
        val salt = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        val info = NsdServiceInfo().apply {
            serviceName = "dk-" + salt + "-" + (salt + pin).toByteArray().sha256().take(16)
            serviceType = "_desket-sync._tcp."
            port = boundPort
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(service: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(service: NsdServiceInfo, code: Int) = Unit
            override fun onServiceUnregistered(service: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(service: NsdServiceInfo, code: Int) = Unit
        }
        runCatching { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener); registration = listener }
        val search = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(type: String, code: Int) = Unit
            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onServiceLost(service: NsdServiceInfo) = Unit
            override fun onServiceFound(service: NsdServiceInfo) {
                val name = service.serviceName
                if (!name.matches(Regex("dk-[a-f0-9]{16}-[a-f0-9]{16}"))) return
                val random = name.substring(3, 19)
                val member = peers.keys().asSequence().firstOrNull { (random + it).toByteArray().sha256().take(16) == name.takeLast(16) } ?: return
                val active = this
                runCatching { manager.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, code: Int) = Unit
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val host = info.host?.hostAddress?.let(::stripZone) ?: return
                        if (browser !== active || !isServicePort(info.port) || syncNetwork(host) != SyncNetwork.LAN || removed(member)) return
                        val address = formatEndpoint(host, info.port)
                        discovered(member, listOf(address))
                        onFound(member)
                    }
                }) }
            }
        }
        runCatching { manager.discoverServices(info.serviceType, NsdManager.PROTOCOL_DNS_SD, search); browser = search }
    }
    @Suppress("DEPRECATION")
    fun discoverPin(targetPin: String, timeoutMs: Long = 2200L): List<String> {
        if (!targetPin.matches(format)) return emptyList()
        val manager = context.getSystemService(NsdManager::class.java) ?: return emptyList()
        val found = java.util.concurrent.CopyOnWriteArrayList<String>()
        val latch = java.util.concurrent.CountDownLatch(1)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(type: String, code: Int) = latch.countDown()
            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onServiceLost(service: NsdServiceInfo) = Unit
            override fun onServiceFound(service: NsdServiceInfo) {
                val name = service.serviceName
                if (!name.matches(Regex("dk-[a-f0-9]{16}-[a-f0-9]{16}"))) return
                val random = name.substring(3, 19)
                if ((random + targetPin).toByteArray().sha256().take(16) != name.takeLast(16)) return
                runCatching {
                    manager.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, code: Int) = Unit
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val host = info.host?.hostAddress?.let(::stripZone) ?: return
                            if (!isServicePort(info.port) || syncNetwork(host) == null) return
                            val ep = formatEndpoint(host, info.port)
                            if (ep !in found) found.add(ep)
                            latch.countDown()
                        }
                    })
                }
            }
        }
        return try {
            manager.discoverServices("_desket-sync._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
            latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            found.toList()
        } catch (_: Exception) {
            found.toList()
        } finally {
            runCatching { manager.stopServiceDiscovery(listener) }
        }
    }
    fun stop() {
        challenges.clear()
        registration?.let { runCatching { context.getSystemService(NsdManager::class.java)?.unregisterService(it) } }
        registration = null
        browser?.let { runCatching { context.getSystemService(NsdManager::class.java)?.stopServiceDiscovery(it) } }
        browser = null
    }
}
