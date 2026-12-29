package app.desket.pocket

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.BufferedInputStream
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Semaphore
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** A foreground-only receiving session. The OS holds the private key, and only bearer hashes are saved. */
internal class PocketListener(private val context: Context, private val scope: CoroutineScope,
    private val events: DeviceEvents,
    private val current: () -> CharacterEntry?,
    private val outboundCount: () -> Int,
    private val automatic: () -> Boolean,
    private val relay: (String?) -> Unit,
    private val found: (String) -> Unit,
    private val onRemoteRemoved: (pin: String, owner: String) -> Unit = { _, _ -> },
    private val dispatch: suspend (JSONObject) -> JSONObject) {
    private val group = PocketGroup(context)
    private val store = context.getSharedPreferences("pocket-listener", Context.MODE_PRIVATE)
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val random = SecureRandom()
    private fun token() = encoder.encodeToString(ByteArray(32).also(random::nextBytes))
    private val revision = MutableStateFlow(UUID.randomUUID().toString())
    private val slots = Semaphore(16)
    private val clients = java.util.concurrent.ConcurrentHashMap.newKeySet<SSLSocket>()
    private val wsClients = java.util.concurrent.ConcurrentHashMap<SSLSocket, String>()
    var connectedDevices by mutableStateOf(emptySet<String>())
        private set
    private fun refreshConnected() {
        val live = wsClients.values.toSet()
        scope.launch { connectedDevices = live }
    }
    private fun sendWsFrame(socket: SSLSocket, opcode: Int, payload: ByteArray) {
        val out = java.io.ByteArrayOutputStream()
        out.write(0x80 or (opcode and 0x0f))
        val len = payload.size
        when {
            len < 126 -> out.write(len)
            len < 65536 -> {
                out.write(126)
                out.write((len ushr 8) and 0xff)
                out.write(len and 0xff)
            }
            else -> return
        }
        out.write(payload)
        synchronized(socket) {
            socket.outputStream.write(out.toByteArray())
            socket.outputStream.flush()
        }
    }
    private var sockets = emptyList<SSLServerSocket>()
    private var job: Job? = null
    private var generation = 0L
    var endpoints by mutableStateOf(emptyList<String>())
        private set
    private val preferences = context.getSharedPreferences("pocket-qr", Context.MODE_PRIVATE)
    private var manual by mutableStateOf(preferences.getString("hosts", "").orEmpty().split(','))
    var relayHost by mutableStateOf(preferences.getString("relay", "").orEmpty())
        private set
    private var tunnel: PocketRelay? = null
    var mode by mutableStateOf(preferences.getString("mode", "auto").orEmpty())
        private set
    var cellular by mutableStateOf(preferences.getBoolean("cellular", true))
        private set
    private val relayDomain get() = if (mode == "auto") relayHost else ""
    fun configureNetwork(value: String, policy: String, mobile: Boolean) {
        preferences.edit().putString("relay", value).putString("mode", policy).putBoolean("cellular", mobile).apply()
        mode = policy
        cellular = mobile
        relayHost = value
        if (active) {
            val reopen = inviting
            stop()
            start(scopes, reopen)
        }
    }
    val selectedEndpoints get() = manual.filter { it in endpoints }.ifEmpty {
        val preferred = listOfNotNull(endpoints.firstOrNull(),
            endpoints.firstOrNull { syncNetwork(splitEndpoint(it)?.first.orEmpty()) == SyncNetwork.IPV6 },
            endpoints.firstOrNull { syncNetwork(splitEndpoint(it)?.first.orEmpty()) == SyncNetwork.TAILSCALE })
        (preferred + endpoints).distinct()
    }.take(if (relayDomain.isEmpty()) 4 else 3) + listOf(relayAddress(relayDomain, fingerprint)).filter(String::isNotEmpty)
    fun choose(values: List<String>) {
        manual = values
        preferences.edit().putString("hosts", values.joinToString(",")).apply()
        if (invitation.isNotEmpty()) invitation = selectedEndpoints.joinToString(",") + "#" + invitation.substringAfter('#')
    }
    private var fingerprint = ""
    private var inviting = false
    private var expiry: Job? = null
    private var scopes = emptySet<String>()
    private var pending: JSONObject? = null
    private val outcomes = mutableMapOf<String, JSONObject>()
    var preview by mutableStateOf("")
        private set
    var invitation by mutableStateOf("")
        private set
    var active by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set
    var devices by mutableStateOf(store.all.keys.filterNot { group.removed(group.link(it)) }.sorted())
        private set
    fun platform(id: String) = group.platform(id)
    fun linkedPin(id: String): String = group.link(id)
    private var boundPort = servicePort
    private fun addresses() = if (!syncDataAllowed(context)) emptyList() else listenerAddresses(context).filter {
        syncRouteAllowed(mode, it.hostAddress.orEmpty())
    }
    fun networkChanged() {
        if (!active) return
        val epoch = generation
        scope.launch {
            val routes = withContext(Dispatchers.IO) { runCatching { addresses().map { formatEndpoint(it.hostAddress.orEmpty(), boundPort) } }.getOrNull() }
            if (epoch != generation || routes == null || routes == endpoints) return@launch
            val show = inviting
            stop()
            start(scopes, show)
        }
    }
    private var flush: Job? = null
    private val pendingChanges = mutableMapOf<String, MutableSet<String?>>()

    fun changed(kind: String? = null, source: String? = null) {
        if (kind != null && kind !in scopes) return
        revision.value = UUID.randomUUID().toString()
        for (owner in wsClients.values) {
            if (owner != source) pendingChanges.getOrPut(owner) { mutableSetOf() }.add(kind)
        }
        if (pendingChanges.isEmpty() || flush != null) return
        flush = scope.launch {
            delay(DeviceEvents.changeWindowMs)
            for ((socket, owner) in wsClients) {
                val kinds = pendingChanges[owner] ?: continue
                val obj = json("type" to "change", "cursor" to revision.value)
                if (null !in kinds) {
                    if (kinds.size == 1) obj.put("kind", kinds.first())
                    else obj.put("kinds", JSONArray(kinds.toList()))
                }
                launch(Dispatchers.IO) { runCatching { sendWsFrame(socket, 0x1, obj.toString().toByteArray()) } }
            }
            pendingChanges.clear()
            flush = null
        }
    }
    fun stop() {
        if (!active) return
        generation++
        job?.cancel()
        tunnel?.stop()
        tunnel = null
        sockets.forEach { runCatching { it.close() } }
        sockets = emptyList()
        clients.forEach { runCatching { it.close() } }
        flush?.cancel()
        flush = null
        pendingChanges.clear()
        wsClients.keys.forEach(events::detach)
        wsClients.clear()
        connectedDevices = emptySet()
        active = false
        expiry?.cancel()
        inviting = false
        status = ""
        invitation = ""
        fingerprint = ""
        endpoints = emptyList()
        group.endpoints = emptyList()
        group.stop()
        pending = null
        outcomes.clear()
        preview = ""
        changed()
    }
    fun decide(approve: Boolean) {
        val request = pending ?: return
        val epoch = generation
        pending = null
        preview = ""
        val id = request.getString("id")
        val owner = request.getString("owner")
        outcomes[owner] = json("id" to id, "state" to "pending")
        scope.launch {
            val accepted = approve && runCatching { dispatch(request) }.isSuccess
            if (generation != epoch) return@launch
            outcomes[owner] = json("id" to id, "state" to if (accepted) "applied" else "rejected")
            status = if (accepted) "已接收变更" else "已保留本机内容"
            if (accepted) {
                val kind = request.getJSONObject("body").getJSONObject("scope").getString("kind")
                changed(kind, owner)
                relay(kind)
            }
        }
    }
    fun forget(id: String) {
        stop()
        val pin = group.link(id)
        group.forget(pin)
        group.unlink(id)
        store.edit().remove(id).apply()
        group.resetIfEmpty()
        devices = store.all.keys.filterNot { group.removed(group.link(it)) }.sorted()
    }

    suspend fun notifyAndForget(owner: String? = null, pin: String? = null, notify: Boolean = true): String {
        val resolvedPin = pin?.takeIf { it.isNotEmpty() } ?: owner?.let { group.link(it) }.orEmpty()
        val matchedOwners = store.all.keys.filter { key ->
            (owner != null && key == owner) || (resolvedPin.isNotEmpty() && group.link(key) == resolvedPin)
        }
        val matchedSockets = wsClients.entries.filter { (_, entryOwner) ->
            entryOwner in matchedOwners || (resolvedPin.isNotEmpty() && group.link(entryOwner) == resolvedPin)
        }.map { it.key }
        if (notify && matchedSockets.isNotEmpty()) {
            val payload = json("type" to "removed", "by" to fingerprint).toString().toByteArray(Charsets.UTF_8)
            withContext(Dispatchers.IO) {
                for (sock in matchedSockets) {
                    runCatching { sendWsFrame(sock, 0x1, payload) }
                }
            }
            delay(60L)
        }
        if (matchedSockets.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                for (sock in matchedSockets) {
                    runCatching { sendWsFrame(sock, 0x8, ByteArray(0)) }
                    runCatching { sock.close() }
                }
            }
        }
        if (matchedOwners.isNotEmpty()) {
            val editor = store.edit()
            for (key in matchedOwners) {
                editor.remove(key)
                group.unlink(key)
            }
            editor.commit()
            devices = store.all.keys.filterNot { group.removed(group.link(it)) }.sorted()
        }
        return resolvedPin
    }

    private fun listener(): Triple<List<SSLServerSocket>, String, SSLContext> {
        val alias = PocketGroup.alias
        val keys = group.keys()
        val fingerprint = group.pin
        val manager = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, null) }
        val delegate = manager.keyManagers.filterIsInstance<javax.net.ssl.X509KeyManager>().first()
        val identity = object : javax.net.ssl.X509ExtendedKeyManager() {
            private fun isEc(type: String?) = type == "EC" || type?.startsWith("EC_") == true
            override fun chooseServerAlias(type: String, issuers: Array<out java.security.Principal>?, socket: java.net.Socket?) =
                alias.takeIf { isEc(type) }
            override fun chooseEngineServerAlias(type: String, issuers: Array<out java.security.Principal>?, engine: javax.net.ssl.SSLEngine?) =
                alias.takeIf { isEc(type) }
            override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out java.security.Principal>?, socket: java.net.Socket?) = alias.takeIf { types?.any(::isEc) == true }
            override fun chooseEngineClientAlias(types: Array<out String>?, issuers: Array<out java.security.Principal>?, engine: javax.net.ssl.SSLEngine?) = alias.takeIf { types?.any(::isEc) == true }
            override fun getClientAliases(type: String, issuers: Array<out java.security.Principal>?) = arrayOf(alias).takeIf { isEc(type) }
            override fun getServerAliases(type: String, issuers: Array<out java.security.Principal>?) = arrayOf(alias).takeIf { isEc(type) }
            override fun getPrivateKey(name: String) = delegate.getPrivateKey(alias).takeIf { name == alias }
            override fun getCertificateChain(name: String) = delegate.getCertificateChain(alias).takeIf { name == alias }
        }
        val tls = SSLContext.getInstance("TLS").apply { init(arrayOf(identity), null, random) }
        val hosts = addresses().ifEmpty {
            if (relayDomain.isNotEmpty() && syncDataAllowed(context)) listOf(java.net.InetAddress.getByName("127.0.0.1")) else emptyList()
        }
        fun bindPort(port: Int): List<SSLServerSocket> = hosts.mapNotNull { address ->
            val server = tls.serverSocketFactory.createServerSocket() as SSLServerSocket
            try {
                server.reuseAddress = true
                server.enabledProtocols = server.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
                server.bind(InetSocketAddress(address, port), 8)
                server
            } catch (_: java.io.IOException) { server.close(); null }
        }
        val servers = bindPort(servicePort).ifEmpty { bindPort(alternateServicePort) }
        check(servers.isNotEmpty()) { "没有可监听的地址，请检查 Wi-Fi 或有线局域网" }
        return Triple(servers, fingerprint, tls)
    }

    fun cancelInvitation() {
        inviting = false
        expiry?.cancel()
        invitation = ""
        if (devices.isEmpty() && outboundCount() == 0) stop()
    }

    private fun issueInvitation() {
        if (!inviting || fingerprint.isEmpty()) return
        invitation = selectedEndpoints.joinToString(",") + "#$fingerprint." + token()
        expiry?.cancel()
        expiry = scope.launch {
            delay(900_000)
            cancelInvitation()
            status = "二维码已过期，请重新展码"
        }
    }

    fun start(allowed: Set<String>, invite: Boolean = false) {
        if (invite) {
            inviting = true
            status = ""
            if (active) issueInvitation()
        }
        if (active || !invite && devices.isEmpty() && outboundCount() == 0) return
        val epoch = ++generation
        scopes = allowed.intersect(allSyncScopes)
        active = true
        job = scope.launch(Dispatchers.IO) {
            try {
                val sessions = java.util.concurrent.ConcurrentHashMap<String, ReceivingPackages>()
                coroutineContext[Job]?.invokeOnCompletion { scope.launch(Dispatchers.IO) { sessions.values.forEach { it.close() } } }
                val (servers, certificate, tls) = listener()
                try {
                    withContext(Dispatchers.Main) {
                        check(epoch == generation)
                        sockets = servers
                        boundPort = servers.first().localPort
                        endpoints = servers.filterNot { it.inetAddress.isLoopbackAddress }.map { formatEndpoint(it.inetAddress.hostAddress.orEmpty(), it.localPort) }
                        fingerprint = certificate
                        if (relayDomain.isNotEmpty()) {
                            val target = InetSocketAddress(servers.first().inetAddress, boundPort)
                            tunnel = PocketRelay(relayDomain, tls, target).also { it.start() }
                        }
                        group.endpoints = selectedEndpoints
                        group.advertise(boundPort) { pin -> scope.launch { if (generation == epoch) found(pin) } }
                        relay(null)
                        status = ""
                        issueInvitation()
                    }
                    kotlinx.coroutines.coroutineScope {
                        for (server in servers) launch {
                            while (!server.isClosed) {
                                val client = server.accept() as SSLSocket
                                val clientIp = stripZone(client.inetAddress.hostAddress.orEmpty())
                                val serverIp = stripZone(server.inetAddress.hostAddress.orEmpty())
                                val clientNet = syncNetwork(clientIp)
                                val serverNet = syncNetwork(serverIp)
                                val reachable = server.inetAddress.isLoopbackAddress && client.inetAddress.isLoopbackAddress ||
                                    clientNet != null && syncRouteAllowed(mode, clientIp) && (clientNet == serverNet ||
                                    clientNet == SyncNetwork.PUBLIC && serverNet == SyncNetwork.LAN ||
                                    clientNet == SyncNetwork.LAN && serverNet in setOf(SyncNetwork.IPV6, SyncNetwork.PUBLIC))
                                if (!reachable || !slots.tryAcquire()) {
                                    client.close()
                                    continue
                                }
                                clients.add(client)
                                launch {
                                    try { serve(client, epoch, sessions) } catch (_: Exception) { /* disconnected */ }
                                }.invokeOnCompletion {
                                    clients.remove(client)
                                    runCatching { client.close() }
                                    slots.release()
                                }
                            }
                        }
                    }
                } finally {
                    servers.forEach { runCatching { it.close() } }
                }
            } catch (failure: Exception) {
                scope.launch {
                    if (epoch == generation) { stop(); status = failure.message ?: "接收服务启动失败" }
                }
            }
        }
    }

    private suspend fun serve(client: SSLSocket, epoch: Long, sessions: java.util.concurrent.ConcurrentHashMap<String, ReceivingPackages>) {
        client.soTimeout = 15000
        val input = BufferedInputStream(client.inputStream)
        val header = StringBuilder()
        while (!header.endsWith("\r\n\r\n")) {
            val byte = input.read()
            require(byte >= 0 && header.length < 8192)
            header.append(byte.toChar())
        }
        val lines = header.toString().trimEnd().split("\r\n")
        val path = Regex("(POST|GET|PUT) /desket/v1/([a-z]+|resources/file[?]id=[a-f0-9-]{36}|resources/object[?][A-Za-z0-9=&_-]{1,200}) HTTP/1[.]1").matchEntire(lines.first()) ?: return
        val (method, route) = path.destructured
        val headers = mutableMapOf<String, String>()
        val uniqueHeaders = setOf("authorization", "content-length", "content-type", "host", "sec-websocket-key")
        for (line in lines.drop(1)) {
            val colon = line.indexOf(':')
            require(colon > 0)
            val key = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            if (key in uniqueHeaders) require(key !in headers)
            headers[key] = value
        }
        require("origin" !in headers && "transfer-encoding" !in headers)
        val bearer = Regex("Bearer ([A-Za-z0-9_-]{43})").matchEntire(headers["authorization"].orEmpty())?.groupValues?.get(1) ?: return
        if (method == "GET" && route == "ws") {
            val wsKey = headers["sec-websocket-key"] ?: return
            val owner = withContext(Dispatchers.Main) { authenticate(epoch, bearer) }
            val accept = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-1").digest((wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII))
            )
            val handshake = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n"
            synchronized(client) {
                client.outputStream.write(handshake.toByteArray(Charsets.US_ASCII))
                client.outputStream.flush()
            }
            wsClients[client] = owner
            try {
                sendWsFrame(client, 0x1, DeviceEvents.ready().toString().toByteArray())
                refreshConnected()
                client.soTimeout = 65_000
                val dataIn = java.io.DataInputStream(input)
                while (!client.isClosed && epoch == generation) {
                    val b0 = try { input.read() } catch (_: java.net.SocketTimeoutException) {
                        sendWsFrame(client, 0x9, ByteArray(0))
                        continue
                    }
                    if (b0 < 0) break
                    val b1 = input.read()
                    if (b1 < 0) break
                    val opcode = b0 and 0x0f
                    val masked = (b1 and 0x80) != 0
                    var len = (b1 and 0x7f).toLong()
                    if (len == 126L) len = dataIn.readUnsignedShort().toLong()
                    else if (len == 127L) len = dataIn.readLong()
                    if (len < 0 || len > 65536) break
                    val maskKey = if (masked) ByteArray(4).also(dataIn::readFully) else null
                    val payload = ByteArray(len.toInt()).also(dataIn::readFully)
                    if (maskKey != null) for (i in payload.indices) payload[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                    when (opcode) {
                        0x8 -> { runCatching { sendWsFrame(client, 0x8, ByteArray(0)) }; break }
                        0x9 -> sendWsFrame(client, 0xA, payload)
                        0xA -> Unit
                        0x1 -> {
                            val msg = runCatching { JSONObject(String(payload, Charsets.UTF_8)) }.getOrNull()
                            when (msg?.optString("type")) {
                                "ping" -> sendWsFrame(client, 0x1, json("type" to "pong").toString().toByteArray(Charsets.UTF_8))
                                "removed" -> {
                                    withContext(Dispatchers.Main) {
                                        if (authenticate(epoch, bearer) != owner) return@withContext
                                        events.detach(client)
                                        onRemoteRemoved(group.link(owner), owner)
                                    }
                                    break
                                }
                                "events.ready", "event" -> withContext(Dispatchers.Main) {
                                    if (authenticate(epoch, bearer) != owner) return@withContext
                                    if (msg.optString("type") == "events.ready" && msg.opt("v") == 1) {
                                        val pin = group.link(owner)
                                        events.attach(client, pin, active = {
                                            active && epoch == generation && !group.removed(pin) &&
                                                group.link(owner) == pin && wsClients[client] == owner
                                        }) { frame ->
                                            scope.launch(Dispatchers.IO) { runCatching { sendWsFrame(client, 0x1, frame.toString().toByteArray()) } }
                                        }
                                    } else events.receive(client, msg)
                                }
                            }
                        }
                    }
                }
            } finally {
                wsClients.remove(client)
                scope.launch { events.detach(client) }
                refreshConnected()
            }
            return
        }
        if (method != "POST") {
            val owner = withContext(Dispatchers.Main) { authenticate(epoch, bearer) }
            val packages = sessions[owner] ?: sessions.computeIfAbsent(owner) { ReceivingPackages(context) }
            client.soTimeout = 60000
            if (headers["expect"]?.lowercase() == "100-continue") client.outputStream.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray())
            if (route.startsWith("resources/object?")) {
                val query = route.substringAfter("?").split('&').mapNotNull { part ->
                    val kv = part.split('=', limit = 2)
                    if (kv.size == 2) kv[0] to kv[1] else null
                }.toMap()
                val result = try {
                    packages.streamObject(query, method, headers, input, client.outputStream, scopes)
                } catch (err: Exception) {
                    json("error" to (err.message ?: "对象传输失败").take(180))
                }
                if (result != null) respond(client, result)
                return
            }
            require(route.startsWith("resources/file?id="))
            val result = packages.stream(route.substringAfter("id="), method, headers, input, client.outputStream)
            if (result != null) respond(client, result)
            return
        }
        require(headers["content-type"]?.substringBefore(';')?.trim()?.lowercase() == "application/json")
        val size = headers["content-length"]?.toIntOrNull() ?: return
        require(size in 2..2097152)
        val payload = ByteArray(size)
        java.io.DataInputStream(input).readFully(payload)
        val (result, statusLine) = try {
            val body = JSONObject(String(payload, Charsets.UTF_8))
            if (route == "resources") {
                val (owner, allowed) = withContext(Dispatchers.Main) { authenticate(epoch, bearer) to scopes }
                val packages = sessions.computeIfAbsent(owner) { ReceivingPackages(context) }
                val response = packages.request(body, allowed)
                if (response.optInt("added") > 0 || response.optInt("pending") > 0) withContext(Dispatchers.Main) {
                    dispatch(json("refresh" to true, "epoch" to epoch, "owner" to owner))
                    changed()
                    relay(null)
                }
                response to "200 OK"
            } else withContext(Dispatchers.Main) { handle(epoch, route, bearer, body) } to "200 OK"
        } catch (revoked: PeerRevokedException) {
            json("error" to (revoked.message ?: "设备未获授权").take(180), "revoked" to true) to "403 Forbidden"
        } catch (failure: Exception) {
            json("error" to (failure.message ?: "同步失败").take(180)) to "400 Bad Request"
        }
        respond(client, result, statusLine)
    }
    private fun respond(client: SSLSocket, result: JSONObject, statusOverride: String? = null) {
        val bytes = result.toString().toByteArray()
        require(bytes.size <= 2097152)
        val status = statusOverride ?: if (result.has("error")) (if (result.optBoolean("revoked")) "403 Forbidden" else "400 Bad Request") else "200 OK"
        val response = "HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: "+bytes.size+"\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n"
        client.outputStream.apply { write(response.toByteArray()); write(bytes); flush() }
    }

    private suspend fun handle(epoch: Long, route: String, bearer: String, body: JSONObject): JSONObject {
        check(epoch == generation && active)
        val addresses = JSONArray(selectedEndpoints)
        if (route == "challenge") return group.challenge(bearer)
        if (route == "wake") {
            group.verify(bearer, body)
            val peers = PeerStore(context)
            check(peers.automatic && !peers.needsReview && peers.contains(bearer))
            group.discovered(bearer, body.optJSONArray("endpoints")?.strings().orEmpty().take(4))
            found(bearer)
            return json("ok" to true)
        }
        if (route == "member") {
            group.verify(bearer, body)
            val id = devices.firstOrNull { group.link(it) == bearer } ?: ("Desket · " + bearer.take(8))
            val secret = token()
            check(store.edit().putString(id, secret.toByteArray().sha256()).commit())
            group.link(id, bearer)
            devices = store.all.keys.filterNot { group.removed(group.link(it)) }.sorted()
            changed()
            return json("token" to secret)
        }
        if (route == "pair") {
            check(invitation.isNotEmpty() && MessageDigest.isEqual(invitation.substringAfterLast('.').toByteArray(), bearer.toByteArray())) { "邀请已失效" }
            val secret = token()
            val label = body.optString("platform").takeIf { it in setOf("Android", "iOS", "PC") } ?: "Pocket"
            val id = "$label · " + UUID.randomUUID().toString().take(8)
            val incomingMesh = body.optJSONObject("mesh")
            val sourcePin = incomingMesh?.optString("self").orEmpty()
            incomingMesh?.let { group.receive(it, owner = id, joining = true) }
            if (sourcePin.isNotEmpty()) {
                val stale = store.all.keys.filter { it != id && group.link(it) == sourcePin }
                if (stale.isNotEmpty()) {
                    val editor = store.edit()
                    for (old in stale) {
                        editor.remove(old)
                        group.unlink(old)
                    }
                    editor.commit()
                    wsClients.entries.filter { it.value in stale }.forEach { (sock, _) -> runCatching { sock.close() } }
                }
            }
            group.rememberPlatform(id, label)
            check(store.edit().putString(id, secret.toByteArray().sha256()).commit())
            inviting = false
            expiry?.cancel()
            changed()
            devices = store.all.keys.filterNot { group.removed(group.link(it)) }.sorted()
            invitation = ""
            status = "$id 已加入设备组"
            return json("token" to secret, "addresses" to addresses, "mesh" to group.packet())
        }
        val selected = authenticate(epoch, bearer)
        if (route == "leave") {
            val pin = group.link(selected)
            scope.launch {
                delay(80L)
                onRemoteRemoved(pin, selected)
            }
            return json("ok" to true)
        }
        if (route == "hello") {
            group.rememberPlatform(selected, body.optString("platform"))
            if (group.receive(body.optJSONObject("mesh"), owner = selected, established = true)) {
                devices = store.all.keys.filterNot { group.removed(group.link(it)) }.sorted()
                changed()
                relay(null)
            }
            return json("mesh" to group.packet(), "group" to true, "otherMembers" to devices.size - 1 + outboundCount(), "platform" to "Android", "activeCharacter" to current()?.let { json("id" to it.id, "version" to it.version) }, "scopes" to JSONArray(syncGrants(scopes).toList()), "automatic" to automatic(),
            "needsReview" to false, "addresses" to addresses, "cursor" to revision.value, "capabilities" to JSONArray(listOf("ws", "turns", "multiReply", "careSnapshot", "careAction", "objects", "modelKeysV1")))
        }
        if (route == "changes") {
            withTimeoutOrNull(85000L) { revision.first { it != body.getString("cursor") } }
            return json("cursor" to revision.value)
        }
        if (route == "modelkeys") {
            check(automatic() && "model" in scopes) { "模型配置同步已关闭" }
            val request = json("route" to route, "owner" to selected, "epoch" to epoch, "body" to body)
            return try {
                val result = dispatch(request)
                check(accepts(request))
                if (body.optString("op") == "put") {
                    changed("model", selected)
                    relay("model")
                }
                result
            } catch (_: Exception) { error("模型服务或密钥已变化，请稍后同步") }
        }
        if (route == "status" || route == "cancel") {
            val id = body.getString("id")
            if (pending?.optString("owner") == selected && pending?.optString("id") == id) {
                if (route == "status") return json("state" to "pending")
                pending = null
                preview = ""
                outcomes[selected] = json("id" to id, "state" to "rejected")
            }
            return outcomes[selected]?.takeIf { it.optString("id") == id } ?: json("state" to "unknown")
        }
        val kind = if (route == "groups") "groups" else body.getJSONObject("scope").getString("kind")
        check(kind in scopes) { "请先授权该类别" }
        val request = json("route" to route, "owner" to selected, "body" to body, "epoch" to epoch)
        if (route == "push") {
            check(pending == null && outcomes.values.none { it.optString("state") == "pending" }) { "请先处理待确认的变更" }
            val id = UUID.randomUUID().toString()
            val target = body.getJSONObject("scope")
            val previous = dispatch(json("route" to "read", "owner" to selected, "body" to json("scope" to target), "epoch" to epoch))
            check(accepts(request) && pending == null && previous.getString("revision") == body.getString("revision")) { "请重新核对本机内容" }
            val summary = syncSummary(target, previous.getJSONObject("value"), body.getJSONObject("value"))
            preview = selected + " / " + target.optString("characterId") + "\n" + summary
            pending = request.put("route", "apply").put("id", id)
            return json("id" to id)
        }
        val response = dispatch(request)
        if (route == "apply" || route == "care" || response.optInt("added") > 0 || response.optBoolean("added")) {
            changed(kind, selected)
            relay(kind)
        }
        return response
    }
    private fun authenticate(epoch: Long, bearer: String): String {
        check(active && generation == epoch)
        val digest = bearer.toByteArray().sha256()
        return devices.firstOrNull { store.getString(it, null) == digest && !group.removed(group.link(it)) }
            ?: throw PeerRevokedException("设备已移除，请重新扫码")
    }
    fun accepts(request: JSONObject) = active && request.getLong("epoch") == generation && request.optString("owner") in devices && !group.removed(group.link(request.optString("owner")))
}
