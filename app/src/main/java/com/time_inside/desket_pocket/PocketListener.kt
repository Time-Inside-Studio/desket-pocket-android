package com.time_inside.desket_pocket

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.BufferedInputStream
import java.net.InetSocketAddress
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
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
    private val current: () -> CharacterEntry?,
    private val onActivity: (Boolean) -> Unit,
    private val dispatch: suspend (JSONObject) -> JSONObject) {
    private val store = context.getSharedPreferences("pocket-listener", Context.MODE_PRIVATE)
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val random = SecureRandom()
    private fun token() = encoder.encodeToString(ByteArray(32).also(random::nextBytes))
    private val revision = MutableStateFlow(UUID.randomUUID().toString())
    private val slots = Semaphore(8)
    private val clients = java.util.concurrent.ConcurrentHashMap.newKeySet<SSLSocket>()
    private var socket: SSLServerSocket? = null
    private var job: Job? = null
    private var generation = 0L
    private var endpoint = ""
    private var selected = ""
    private var scopes = emptySet<String>()
    private var pending: JSONObject? = null
    private var outcome: JSONObject? = null
    var preview by mutableStateOf("")
        private set
    var invitation by mutableStateOf("")
        private set
    var active by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set
    var devices by mutableStateOf(store.all.keys.sorted())
        private set
    fun changed() { revision.value = UUID.randomUUID().toString() }
    fun stop() {
        if (!active) return
        generation++
        job?.cancel()
        socket?.close()
        socket = null
        clients.forEach { runCatching { it.close() } }
        active = false
        onActivity(false)
        status = ""
        invitation = ""
        selected = ""
        pending = null
        outcome = null
        preview = ""
        changed()
    }
    fun decide(approve: Boolean) {
        val request = pending ?: return
        val epoch = generation
        pending = null
        preview = ""
        val id = request.getString("id")
        outcome = json("id" to id, "state" to "pending")
        scope.launch {
            val accepted = approve && runCatching { dispatch(request) }.isSuccess
            if (generation != epoch) return@launch
            outcome = json("id" to id, "state" to if (accepted) "applied" else "rejected")
            status = if (accepted) "已接收变更" else "已保留本机内容"
            if (accepted) changed()
        }
    }
    fun forget(id: String) {
        if (selected == id) stop()
        store.edit().remove(id).apply()
        devices = store.all.keys.sorted()
    }

    private fun listener(): Pair<SSLServerSocket, String> {
        val alias = "desket.pocket.listener.v1"
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!keys.containsAlias(alias)) {
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256).build()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                initialize(spec)
                generateKeyPair()
            }
        }
        val cert = keys.getCertificate(alias)
        val fingerprint = encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.encoded))
        val manager = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, null) }
        val delegate = manager.keyManagers.filterIsInstance<javax.net.ssl.X509KeyManager>().first()
        val identity = object : javax.net.ssl.X509ExtendedKeyManager() {
            override fun chooseServerAlias(type: String, issuers: Array<out java.security.Principal>?, socket: java.net.Socket?) =
                alias.takeIf { type == "EC" }
            override fun chooseEngineServerAlias(type: String, issuers: Array<out java.security.Principal>?, engine: javax.net.ssl.SSLEngine?) =
                alias.takeIf { type == "EC" }
            override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out java.security.Principal>?, socket: java.net.Socket?) = null
            override fun getClientAliases(type: String, issuers: Array<out java.security.Principal>?) = null
            override fun getServerAliases(type: String, issuers: Array<out java.security.Principal>?) = arrayOf(alias).takeIf { type == "EC" }
            override fun getPrivateKey(name: String) = delegate.getPrivateKey(alias).takeIf { name == alias }
            override fun getCertificateChain(name: String) = delegate.getCertificateChain(alias).takeIf { name == alias }
        }
        val tls = SSLContext.getInstance("TLS").apply { init(arrayOf(identity), null, random) }
        val address = ipv4LanInterfaces().firstOrNull()?.address ?: error("请先连接局域网")
        val server = tls.serverSocketFactory.createServerSocket() as SSLServerSocket
        try {
            server.reuseAddress = true
            server.enabledProtocols = server.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
            server.bind(InetSocketAddress(address, servicePort), 8)
            return server to fingerprint
        } catch (failure: Exception) { server.close(); throw failure }
    }

    fun start(id: String?, allowed: Set<String>) {
        if (active || allowed.isEmpty() || id != null && id !in devices) return
        val epoch = ++generation
        selected = id.orEmpty()
        scopes = allowed.toSet()
        active = true
        onActivity(true)
        job = scope.launch(Dispatchers.IO) {
            try {
                val packages = ReceivingPackages(context)
                coroutineContext[Job]?.invokeOnCompletion { scope.launch(Dispatchers.IO) { packages.close() } }
                val (server, fingerprint) = listener()
                server.use {
                    withContext(Dispatchers.Main) {
                        check(epoch == generation)
                        socket = server
                        endpoint = formatEndpoint(server.inetAddress.hostAddress.orEmpty(), server.localPort)
                        status = "正在接收 · $endpoint"
                        if (id == null) invitation = "$endpoint#$fingerprint." + token()
                    }
                    launch(Dispatchers.Main) {
                        delay(900_000)
                        if (epoch == generation && invitation.isNotEmpty()) stop()
                    }
                    while (!server.isClosed) {
                        val client = server.accept() as SSLSocket
                        if (syncNetwork(client.inetAddress.hostAddress.orEmpty()) != SyncNetwork.LAN || !slots.tryAcquire()) {
                            client.close()
                            continue
                        }
                        clients.add(client)
                        launch {
                            try { serve(client, epoch, packages) } catch (_: Exception) { /* disconnected */ }
                        }.invokeOnCompletion {
                            clients.remove(client)
                            runCatching { client.close() }
                            slots.release()
                        }
                    }
                }
            } catch (failure: Exception) {
                scope.launch {
                    if (epoch == generation) { stop(); status = failure.message ?: "接收服务启动失败" }
                }
            }
        }
    }

    private suspend fun serve(client: SSLSocket, epoch: Long, packages: ReceivingPackages) {
        client.soTimeout = 8000
        val input = BufferedInputStream(client.inputStream)
        val header = StringBuilder()
        while (!header.endsWith("\r\n\r\n")) {
            val byte = input.read()
            require(byte >= 0 && header.length < 8192)
            header.append(byte.toChar())
        }
        val lines = header.toString().trimEnd().split("\r\n")
        val path = Regex("(POST|GET|PUT) /desket/v1/([a-z]+|resources/file[?]id=[a-f0-9-]{36}) HTTP/1[.]1").matchEntire(lines.first()) ?: return
        val (method, route) = path.destructured
        val headers = lines.drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        require(headers.size + 1 == lines.size && "origin" !in headers && "transfer-encoding" !in headers)
        val bearer = Regex("Bearer ([A-Za-z0-9_-]{43})").matchEntire(headers["authorization"].orEmpty())?.groupValues?.get(1) ?: return
        if (method != "POST") {
            require(route.startsWith("resources/file?id="))
            withContext(Dispatchers.Main) { authenticate(epoch, bearer) }
            client.soTimeout = 60000
            if (headers["expect"]?.lowercase() == "100-continue") client.outputStream.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray())
            val result = packages.stream(route.substringAfter("id="), method, headers, input, client.outputStream)
            if (result != null) respond(client, result)
            return
        }
        require(headers["content-type"] == "application/json")
        val size = headers["content-length"]?.toIntOrNull() ?: return
        require(size in 2..2097152)
        val payload = ByteArray(size)
        java.io.DataInputStream(input).readFully(payload)
        val result = try {
            val body = JSONObject(String(payload, Charsets.UTF_8))
            if (route == "resources") {
                val allowed = withContext(Dispatchers.Main) { authenticate(epoch, bearer); scopes }
                val response = packages.request(body, allowed)
                if (response.optInt("added") > 0) dispatch(json("refresh" to true, "epoch" to epoch))
                response
            } else withContext(Dispatchers.Main) { handle(epoch, route, bearer, body) }
        } catch (failure: Exception) { json("error" to (failure.message ?: "同步失败").take(180)) }
        respond(client, result)
    }
    private fun respond(client: SSLSocket, result: JSONObject) {
        val bytes = result.toString().toByteArray()
        require(bytes.size <= 2097152)
        val status = if (result.has("error")) "400 Bad Request" else "200 OK"
        val response = "HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: "+bytes.size+"\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n"
        client.outputStream.apply { write(response.toByteArray()); write(bytes); flush() }
    }

    private suspend fun handle(epoch: Long, route: String, bearer: String, body: JSONObject): JSONObject {
        check(epoch == generation && active)
        val addresses = JSONArray(listOf(endpoint))
        if (route == "pair") {
            check(invitation.isNotEmpty() && MessageDigest.isEqual(invitation.substringAfterLast('.').toByteArray(), bearer.toByteArray())) { "邀请已失效" }
            val secret = token()
            val label = body.optString("platform").takeIf { it in setOf("Android", "iOS", "PC") } ?: "Pocket"
            val id = "$label · " + UUID.randomUUID().toString().take(8)
            check(store.edit().putString(id, secret.toByteArray().sha256()).commit())
            selected = id
            devices = store.all.keys.sorted()
            invitation = ""
            status = "已连接 $id"
            return json("token" to secret, "addresses" to addresses)
        }
        authenticate(epoch, bearer)
        if (route == "hello") return json("platform" to "Android", "activeCharacter" to current()?.let { json("id" to it.id, "version" to it.version) }, "scopes" to JSONArray(scopes.toList()), "automatic" to true,
            "needsReview" to false, "addresses" to addresses, "cursor" to revision.value, "capabilities" to JSONArray(listOf("turns", "careSnapshot", "careAction")))
        if (route == "changes") {
            withTimeoutOrNull(85000L) { revision.first { it != body.getString("cursor") } }
            return json("cursor" to revision.value)
        }
        if (route == "status" || route == "cancel") {
            val id = body.getString("id")
            if (pending?.optString("id") == id) {
                if (route == "status") return json("state" to "pending")
                pending = null
                preview = ""
                outcome = json("id" to id, "state" to "rejected")
            }
            return outcome?.takeIf { it.optString("id") == id } ?: json("state" to "unknown")
        }
        val kind = if (route == "groups") "groups" else body.getJSONObject("scope").getString("kind")
        check(kind in scopes) { "请先授权该类别" }
        val request = json("route" to route, "owner" to selected, "body" to body, "epoch" to epoch)
        if (route == "push") {
            check(pending == null && outcome?.optString("state") != "pending") { "请先处理待确认的变更" }
            val id = UUID.randomUUID().toString()
            val target = body.getJSONObject("scope")
            val previous = dispatch(json("route" to "read", "owner" to selected, "body" to json("scope" to target), "epoch" to epoch))
            check(accepts(request) && pending == null && previous.getString("revision") == body.getString("revision")) { "请重新核对本机内容" }
            val summary = syncSummary(target, previous.getJSONObject("value"), body.getJSONObject("value"))
            preview = selected + " · " + target.optString("characterId") + "\n" + summary
            pending = request.put("route", "apply").put("id", id)
            return json("id" to id)
        }
        return dispatch(request)
    }
    private fun authenticate(epoch: Long, bearer: String) {
        check(active && generation == epoch && selected.isNotEmpty() && store.getString(selected, null) == bearer.toByteArray().sha256()) { "请在对方设备开启接收" }
    }
    fun accepts(request: JSONObject) = active && request.getLong("epoch") == generation
}
