package com.time_inside.desket_pocket

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.Proxy
import java.net.URI
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.EmptyCoroutineContext
import org.json.JSONArray
import org.json.JSONObject

internal class PocketPeer private constructor(
    val endpoints: List<String>,
    val fingerprint: String,
    private val bearer: String,
    private val loopback: Boolean = false,
    private val shortCode: Boolean = false,
    private val tailnet: TailnetRoute? = null,
    val advertised: List<String> = emptyList(),
) {
    val address: String = endpoints.first()
    private val parsed = requireNotNull(splitEndpoint(address)) { "请填写电脑端显示的局域网、Tailscale 或 IPv6 地址和端口" }
    private val host = parsed.first
    private val network = syncNetwork(host)
    private val pin: ByteArray

    init {
        require(endpoints.isNotEmpty() && endpoints.size <= 24) { "请填写电脑端显示的局域网、Tailscale 或 IPv6 地址和端口" }
        for (item in endpoints) {
            val (itemHost, itemPort) = splitEndpoint(item)
                ?: throw IllegalArgumentException("请填写电脑端显示的局域网、Tailscale 或 IPv6 地址和端口")
            val validLoopback = loopback && (itemHost == "127.0.0.1" || itemHost == "::1")
            val itemNet = syncNetwork(itemHost)
            require(validLoopback || itemPort == servicePort && itemNet != null) { "请填写电脑端显示的局域网、Tailscale 或 IPv6 地址和端口" }
            require(!shortCode || itemNet == SyncNetwork.LAN && ':' !in itemHost) { "Tailscale 或 IPv6 配对请使用扫码或完整邀请" }
        }
        val encoded = Regex("[A-Za-z0-9_-]{43}")
        require(encoded.matches(fingerprint) && (if (shortCode) Regex("[0-9]{8}").matches(bearer) else encoded.matches(bearer))) { "配对邀请格式无效" }
        pin = Base64.getUrlDecoder().decode(fingerprint)
    }

    fun at(endpoint: String, route: TailnetRoute?) = PocketPeer(listOf(endpoint), fingerprint, bearer, loopback, shortCode, route)
    fun credentials() = "$fingerprint.$bearer"

    private fun matches(certificate: X509Certificate): Boolean = MessageDigest.isEqual(pin,
        MessageDigest.getInstance("SHA-256").digest(certificate.encoded))

    private val tls by lazy {
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                throw CertificateException("仅用于验证已配对电脑")
            }
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                val certificate = chain.firstOrNull() ?: throw CertificateException("缺少电脑证书")
                certificate.checkValidity()
                if (!matches(certificate)) throw CertificateException("电脑身份与配对记录不符")
            }
        }
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory
    }

    fun pair(route: TailnetRoute? = null, local: List<String> = emptyList()): PocketPeer {
        val links = if (endpoints.size > 1) ipv4LanInterfaces() else emptyList()
        val ordered = if (endpoints.size > 1) orderPairingEndpoints(endpoints, route != null) { sameSubnet(it, links) } else endpoints
        val payload = json("platform" to "Android", "addresses" to JSONArray(local))
        var lastError: IOException? = null
        for (target in ordered) {
            val invitation = at(target, route)
            try {
                val response = invitation.request(if (shortCode) "pin" else "pair", payload, fastConnect = ordered.size > 1)
                val remote = response.optJSONArray("addresses")?.strings().orEmpty()
                return PocketPeer(listOf(target), fingerprint, response.getString("token"), loopback, tailnet = route, advertised = remote)
            } catch (ssl: SSLException) {
                throw ssl
            } catch (io: IOException) {
                lastError = io
            }
        }
        throw lastError ?: IOException("同步地址暂时不可达")
    }

    suspend fun waitForChange(cursor: String): Boolean = changes(cursor).getString("cursor") != cursor

    suspend fun changes(cursor: String): JSONObject = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            continuation.resumeWith(runCatching {
                request("changes", json("cursor" to cursor, "scoped" to true)) { connection ->
                    continuation.invokeOnCancellation {
                        Dispatchers.IO.dispatch(EmptyCoroutineContext) { connection.disconnect() }
                    }
                    check(continuation.isActive)
                }
            })
        }
    }

    fun request(
        route: String,
        body: JSONObject,
        fastConnect: Boolean = false,
        onOpen: ((HttpsURLConnection) -> Unit)? = null,
    ): JSONObject {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= maxBytes) { "同步数据超过大小限制" }
        val url = URI("https://$address/desket/v1/$route").toURL()
        val connection = (if (network == SyncNetwork.TAILSCALE) {
            val vpn = checkNotNull(tailnet) { "请先连接 Tailscale，并允许 Desket Pocket 使用该 VPN" }
            vpn.network.openConnection(url, Proxy.NO_PROXY)
        } else url.openConnection(Proxy.NO_PROXY)) as HttpsURLConnection
        try {
            connection.sslSocketFactory = tls
            connection.setHostnameVerifier { name, session ->
                name.trim('[', ']') == host && (session.peerCertificates.firstOrNull() as? X509Certificate)?.let(::matches) == true
            }
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            val probeTimeout = if (network == SyncNetwork.TAILSCALE) 4000 else 2000
            connection.connectTimeout = if (route == "hello" || fastConnect) probeTimeout else 5000
            connection.readTimeout = when (route) { "resources" -> 120000; "changes" -> 105000; "hello" -> probeTimeout; else -> 8000 }
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $bearer")
            onOpen?.invoke(connection)
            connection.outputStream.use { it.write(bytes) }
            val code = connection.responseCode
            if (code == 403) error("邀请已失效或设备已解除配对，请核对电脑上的同步状态")
            check(code == 200 || code == 400) { "电脑端返回 HTTP $code" }
            val input = if (code == 200) connection.inputStream else connection.errorStream
            val output = ByteArrayOutputStream()
            checkNotNull(input).use { stream ->
                val buffer = ByteArray(8192)
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    require(output.size() + read <= maxBytes) { "同步响应过大" }
                    output.write(buffer, 0, read)
                }
            }
            val result = JSONObject(output.toString("UTF-8"))
            check(code == 200 && !result.has("error")) { result.optString("error", "同步失败").take(180) }
            return result
        } finally {
            connection.disconnect()
        }
    }

    internal class UploadOffsetMismatchException(val serverWritten: Long) :
        IOException("上传偏移不一致，服务端已接收 $serverWritten 字节")

    private fun openPeerConnection(path: String): HttpsURLConnection {
        val url = URI("https://$address/desket/v1/$path").toURL()
        val connection = (if (network == SyncNetwork.TAILSCALE) {
            val vpn = checkNotNull(tailnet) { "请先连接 Tailscale，并允许 Desket Pocket 使用该 VPN" }
            vpn.network.openConnection(url, Proxy.NO_PROXY)
        } else url.openConnection(Proxy.NO_PROXY)) as HttpsURLConnection
        connection.sslSocketFactory = tls
        connection.setHostnameVerifier { name, session ->
            name.trim('[', ']') == host && (session.peerCertificates.firstOrNull() as? X509Certificate)?.let(::matches) == true
        }
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.setRequestProperty("Authorization", "Bearer $bearer")
        return connection
    }

    fun downloadFile(
        id: String,
        target: File,
        offset: Long,
        expectedEtag: String?,
        totalSize: Long,
        onCheckActive: () -> Unit = {},
        onProgress: (Long) -> Unit = {},
    ): Long {
        val connection = openPeerConnection("resources/file?id=$id")
        try {
            connection.connectTimeout = if (network == SyncNetwork.TAILSCALE) 10_000 else 6_000
            connection.readTimeout = 60_000
            connection.requestMethod = "GET"
            if (offset > 0L) {
                connection.setRequestProperty("Range", "bytes=$offset-")
                if (!expectedEtag.isNullOrBlank()) {
                    connection.setRequestProperty("If-Range", "\"$expectedEtag\"")
                }
            }
            val code = connection.responseCode
            if (code == 403) error("邀请已失效或设备已解除配对，请核对电脑上的同步状态")
            if (code == 416 && target.exists() && target.length() == totalSize) return totalSize
            if (code != 200 && code != 206) {
                val errText = runCatching { connection.errorStream?.bufferedReader()?.readText() }.getOrNull()
                val errMsg = errText?.let { runCatching { JSONObject(it).optString("error") }.getOrNull() }.orEmpty()
                error(errMsg.ifBlank { "下载资源包失败 (HTTP $code)" })
            }
            val append = code == 206 && offset > 0L
            var position = if (append) offset else 0L
            if (append && target.length() != offset) {
                java.io.RandomAccessFile(target, "rw").use { it.setLength(offset) }
            }
            onProgress(position)
            connection.inputStream.use { input ->
                FileOutputStream(target, append).buffered(64 * 1024).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var lastReport = position
                    while (true) {
                        onCheckActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (position + read > totalSize) error("下载数据超过资源包声明大小")
                        output.write(buffer, 0, read)
                        position += read
                        if (position - lastReport >= 256 * 1024 || position == totalSize) {
                            lastReport = position
                            onProgress(position)
                        }
                    }
                    output.flush()
                }
            }
            return position
        } finally {
            connection.disconnect()
        }
    }

    fun uploadFile(
        id: String,
        source: File,
        offset: Long,
        totalSize: Long,
        onCheckActive: () -> Unit = {},
        onProgress: (Long) -> Unit = {},
    ): Long {
        require(offset in 0L..totalSize) { "上传偏移无效" }
        val remaining = totalSize - offset
        if (remaining == 0L) return totalSize
        val connection = openPeerConnection("resources/file?id=$id")
        try {
            connection.connectTimeout = if (network == SyncNetwork.TAILSCALE) 10_000 else 6_000
            connection.readTimeout = 60_000
            connection.requestMethod = "PUT"
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(remaining)
            connection.setRequestProperty("Content-Type", "application/octet-stream")
            connection.setRequestProperty("X-Upload-Offset", offset.toString())

            var sent = offset
            onProgress(sent)
            FileInputStream(source).use { input ->
                if (offset > 0L) input.channel.position(offset)
                connection.outputStream.use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var lastReport = sent
                    while (sent < totalSize) {
                        onCheckActive()
                        val want = minOf(buffer.size.toLong(), totalSize - sent).toInt()
                        val count = input.read(buffer, 0, want)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        sent += count
                        if (sent - lastReport >= 256 * 1024 || sent == totalSize) {
                            lastReport = sent
                            onProgress(sent)
                        }
                    }
                    output.flush()
                }
            }

            val code = connection.responseCode
            val stream = if (code == 200) connection.inputStream else connection.errorStream
            val bodyText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val jsonBody = runCatching { JSONObject(bodyText) }.getOrNull()
            if (code == 403) error("邀请已失效或设备已解除配对，请核对电脑上的同步状态")
            if (code == 409 && jsonBody != null && jsonBody.has("written")) {
                throw UploadOffsetMismatchException(jsonBody.getLong("written"))
            }
            check(code == 200 && jsonBody != null && !jsonBody.has("error")) {
                jsonBody?.optString("error")?.takeIf { it.isNotBlank() } ?: "上传资源包失败 (HTTP $code)"
            }
            return jsonBody.getLong("written")
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val maxBytes = 2 * 1024 * 1024

        fun discovered(address: String, fingerprint: String, pin: String) = PocketPeer(listOf(address), fingerprint, pin, shortCode = true)

        fun parse(invite: String, loopback: Boolean = false): PocketPeer {
            val parts = invite.trim().split('#')
            require(parts.size == 2 && parts[1].count { it == '.' } == 1) { "请粘贴电脑端的完整邀请" }
            val endpoints = parts[0].split(',').map(String::trim).filter(String::isNotEmpty).distinct()
            require(endpoints.isNotEmpty()) { "请粘贴电脑端的完整邀请" }
            return PocketPeer(endpoints, parts[1].substringBefore('.'), parts[1].substringAfter('.'), loopback)
        }
    }
}

internal data class TrustedPeer(val id: String, val address: String)

internal class PeerStore(private val context: Context) {
    private val directory = context.getSharedPreferences("pocket-devices", Context.MODE_PRIVATE)
    private fun records(id: String) = context.getSharedPreferences(
        if (id == "legacy") "pocket-peer" else "pocket-peer.$id", Context.MODE_PRIVATE,
    )
    init {
        if (!directory.contains("selection") && records("legacy").contains("peer")) {
            select("legacy", setOf("legacy"))
        }
    }
    val selection get() = directory.getString("selection", "").orEmpty()
    private val ids get() = directory.getStringSet("devices", emptySet()).orEmpty().toSet()
    private val settings get() = records(selection)
    fun contains(fingerprint: String): Boolean {
        if (fingerprint in ids) return true
        val legacy = records("legacy").getString("peer", null) ?: return false
        return "legacy" in ids && secret.decrypt(legacy).substringBefore('.') == fingerprint
    }
    fun devices() = ids.sorted().map { id -> TrustedPeer(id, records(id).getString("address", "").orEmpty()) }
    private fun select(id: String, devices: Set<String>) {
        check(directory.edit().putStringSet("devices", devices).putString("selection", id).commit()) { "保存设备列表失败" }
    }
    fun activate(id: String) {
        require(id in ids && records(id).contains("peer")) { "请重新选择信任设备" }
        select(id, ids)
    }
    private val secret = PocketSecret("${context.packageName}.pairing.v1")
    val address get() = settings.getString("address", "").orEmpty()
    val scopes get() = settings.getStringSet("scopes", setOf("preferences", "worldbook", "model")).orEmpty().toSet()
    val automatic get() = settings.getBoolean("automatic", true)
    val needsReview get() = settings.getBoolean("needsReview", false)
    val endpoints get() = settings.getStringSet("endpoints", emptySet()).orEmpty().toList()
    val last get() = settings.getString("last", "").orEmpty()
    val checkedAt get() = settings.getLong("checkedAt", 0L)
    val failures get() = settings.getInt("failures", 0)

    fun checked(success: Boolean) {
        settings.edit().putLong("checkedAt", System.currentTimeMillis())
            .putInt("failures", if (success) 0 else (failures + 1).coerceAtMost(10)).apply()
    }

    fun options(scopes: Set<String>, automatic: Boolean) {
        check(settings.edit().putStringSet("scopes", scopes).putBoolean("automatic", automatic)
            .putBoolean("needsReview", false).commit()) { "同步设置保存失败" }
    }

    fun route(peer: PocketPeer, endpoints: List<String>, local: List<String>) {
        val candidates = cachedRoutes(peer.address, endpoints, this.endpoints)
        settings.edit().putString("address", peer.address).putStringSet("endpoints", candidates)
            .putStringSet("local", local.toSet()).apply()
    }

    fun baseline(key: String): String? = settings.getString("base.$key", null)
    fun revision(key: String, localHash: String): String? =
        if (baseline(key) == localHash) settings.getString("revision.$key", null) else null
    fun remember(key: String, hash: String, revision: String? = null) = settings.edit()
        .putString("base.$key", hash).putString("revision.$key", revision).apply()
    fun report(text: String) = settings.edit().putString("last", text).apply()

    fun load(): PocketPeer {
        val ciphertext = settings.getString("peer", null) ?: error("请先配对电脑")
        return PocketPeer.parse("$address#${secret.decrypt(ciphertext)}")
    }

    fun save(peer: PocketPeer) {
        val encrypted = secret.encrypt(peer.credentials())
        val id = peer.fingerprint
        val target = records(id)
        check(target.edit().clear().putString("address", peer.address).putString("peer", encrypted)
            .remove("checkedAt").remove("failures").putBoolean("needsReview", true).commit()) { "配对信息保存失败" }
        select(id, ids + id)
    }

    fun forget() {
        val old = settings
        val remaining = ids - selection
        select(remaining.sorted().firstOrNull().orEmpty(), remaining)
        check(old.edit().clear().commit()) { "配对信息清除失败" }
    }
}
