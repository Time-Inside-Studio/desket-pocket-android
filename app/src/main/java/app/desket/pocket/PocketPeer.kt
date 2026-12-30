package app.desket.pocket

import android.annotation.SuppressLint
import android.content.Context
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.EmptyCoroutineContext
import org.json.JSONArray
import org.json.JSONObject

internal class PeerRevokedException(message: String) : IllegalStateException(message)

@SuppressLint("CustomX509TrustManager")
internal class PocketPeer private constructor(
    val endpoints: List<String>,
    val fingerprint: String,
    private val bearer: String,
    private val loopback: Boolean = false,
    private val shortCode: Boolean = false,
    private val tailnet: TailnetRoute? = null,
    val advertised: List<String> = emptyList(),
    private var membership: PocketGroup? = null,
) {
    val address: String = endpoints.first()
    private val parsed = requireNotNull(splitEndpoint(address)) { "请填写设备地址和端口" }
    private val host = parsed.first
    private val network = syncNetwork(host)
    private val pin: ByteArray

    init {
        require(endpoints.isNotEmpty() && endpoints.size <= 24) { "请填写设备地址和端口" }
        for (item in endpoints) {
            val (itemHost, itemPort) = splitEndpoint(item)
                ?: throw IllegalArgumentException("请填写设备地址和端口")
            val validLoopback = loopback && (itemHost == "127.0.0.1" || itemHost == "::1")
            val mdnsHint = !shortCode && itemHost == "0.0.0.0" && isServicePort(itemPort)
            val itemNet = syncNetwork(itemHost)
            require(validLoopback || mdnsHint || validSyncPort(itemPort, itemNet) && itemNet != null) { "请填写设备地址和端口" }
            require(!shortCode || itemNet == SyncNetwork.LAN && ':' !in itemHost) { "Tailscale 或 IPv6 配对请使用扫码或完整邀请" }
        }
        val encoded = Regex("[A-Za-z0-9_-]{43}")
        require(encoded.matches(fingerprint) && (if (shortCode) Regex("[0-9]{8}").matches(bearer) else encoded.matches(bearer))) { "配对邀请格式无效" }
        pin = Base64.getUrlDecoder().decode(fingerprint)
    }

    fun at(endpoint: String, route: TailnetRoute?) = PocketPeer(listOf(endpoint), fingerprint, bearer, loopback, shortCode, route, membership = membership)
    fun inGroup(group: PocketGroup) = apply { membership = group }
    private fun checkMembership() {
        if (membership?.allows(host) == false) throw IOException("当前网络与设备同步设置不符")
        if (membership?.removed(fingerprint) == true) throw PeerRevokedException("设备已移出组")
    }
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

    fun pair(
        route: TailnetRoute? = null,
        local: List<String> = emptyList(),
        group: PocketGroup? = null,
        discovered: List<String> = emptyList(),
    ): PocketPeer {
        val direct = endpoints.filterNot { it.startsWith("0.0.0.0:") }
        val combined = (discovered + direct).distinct()
        if (combined.isEmpty()) throw IOException("未在局域网发现目标设备，请在对方设备选择网络地址后重试")
        val links = if (combined.size > 1) ipv4LanInterfaces() else emptyList()
        val ordered = if (combined.size > 1) orderPairingEndpoints(combined, route != null) { sameSubnet(it, links) } else combined
        val payload = json("platform" to "Android", "addresses" to JSONArray(local), "mesh" to group?.packet())
        var lastError: IOException? = null
        for (target in ordered) {
            val invitation = at(target, route)
            if (group?.allows(invitation.host) == false) continue
            val response = try {
                invitation.request(if (shortCode) "pin" else "pair", payload, fastConnect = ordered.size > 1)
            } catch (io: IOException) {
                lastError = io
                continue
            }
            group?.receive(response.optJSONObject("mesh"), fingerprint, joining = true)
            val remote = response.optJSONArray("addresses")?.strings().orEmpty()
            return PocketPeer(listOf(target), fingerprint, response.getString("token"), loopback, tailnet = route, advertised = remote)
        }
        if (lastError is javax.net.ssl.SSLException) throw javax.net.ssl.SSLException(connectionIssue(lastError), lastError)
        throw lastError?.let { IOException(connectionIssue(it), it) } ?: IOException("同步地址暂时不可达")
    }

    internal class RealtimeSocket(private val socket: SSLSocket, private val out: java.io.OutputStream) {
        private val random = SecureRandom()
        @Synchronized fun sendFrame(opcode: Int, payload: ByteArray) {
            val len = payload.size
            val head = ByteArrayOutputStream()
            head.write(0x80 or (opcode and 0x0f))
            when {
                len < 126 -> head.write(0x80 or len)
                len < 65536 -> {
                    head.write(0x80 or 126)
                    head.write((len ushr 8) and 0xff)
                    head.write(len and 0xff)
                }
                else -> error("帧过大")
            }
            val mask = ByteArray(4).also(random::nextBytes)
            head.write(mask)
            val masked = ByteArray(len) { (payload[it].toInt() xor mask[it and 3].toInt()).toByte() }
            head.write(masked)
            out.write(head.toByteArray())
            out.flush()
        }
        fun sendJson(data: JSONObject) = sendFrame(0x1, data.toString().toByteArray(Charsets.UTF_8))
        fun close() {
            runCatching { sendFrame(0x8, ByteArray(0)) }
            runCatching { socket.close() }
        }
    }

    suspend fun watchSocket(
        onOpen: (RealtimeSocket) -> Unit,
        onEvent: (JSONObject) -> Unit,
        onClose: () -> Unit,
    ) = withContext(Dispatchers.IO) {
        checkMembership()
        val (targetHost, targetPort) = parsed
        val rawSocket = if (network == SyncNetwork.TAILSCALE) {
            val vpn = checkNotNull(tailnet) { "请先连接 Tailscale" }
            vpn.network.socketFactory.createSocket()
        } else {
            java.net.Socket()
        }
        val probeTimeout = if (network == SyncNetwork.TAILSCALE) 5000 else 3000
        var ssl: SSLSocket? = null
        try {
            rawSocket.connect(InetSocketAddress(targetHost, targetPort), probeTimeout)
            val wrapped = tls.createSocket(rawSocket, targetHost, targetPort, true) as SSLSocket
            ssl = wrapped
            wrapped.soTimeout = probeTimeout
            wrapped.startHandshake()
            val peerCert = wrapped.session.peerCertificates.firstOrNull() as? X509Certificate
            if (peerCert == null || !matches(peerCert)) throw CertificateException("设备证书不匹配")

            val keyBytes = ByteArray(16).also(SecureRandom()::nextBytes)
            val key = Base64.getEncoder().encodeToString(keyBytes)
            val expectedAccept = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII))
            )
            val out = wrapped.outputStream
            val req = "GET /desket/v1/ws HTTP/1.1\r\n" +
                "Host: $address\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Key: $key\r\n" +
                "Sec-WebSocket-Version: 13\r\n" +
                "Authorization: Bearer $bearer\r\n\r\n"
            out.write(req.toByteArray(Charsets.US_ASCII))
            out.flush()

            val input = BufferedInputStream(wrapped.inputStream)
            val header = StringBuilder()
            while (!header.endsWith("\r\n\r\n")) {
                val b = input.read()
                if (b < 0 || header.length >= 8192) throw IOException("长连接握手中断")
                header.append(b.toChar())
            }
            val lines = header.toString().trimEnd().split("\r\n")
            if (!lines.first().startsWith("HTTP/1.1 101")) throw IOException("对方设备不支持长连接")
            val headers = lines.drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
            if (headers["sec-websocket-accept"] != expectedAccept) throw IOException("长连接握手校验失败")

            wrapped.soTimeout = 28_000
            val rt = RealtimeSocket(wrapped, out)
            onOpen(rt)
            val dataIn = DataInputStream(input)
            var missedPongs = 0
            suspendCancellableCoroutine<Unit> { continuation ->
                continuation.invokeOnCancellation { runCatching { rt.close() } }
                try {
                    while (continuation.isActive && !wrapped.isClosed) {
                        val b0 = try {
                            input.read()
                        } catch (_: SocketTimeoutException) {
                            if (++missedPongs > 2) throw IOException("实时连接心跳超时")
                            rt.sendFrame(0x9, ByteArray(0))
                            continue
                        }
                        if (b0 < 0) break
                        val b1 = input.read()
                        if (b1 < 0) break
                        missedPongs = 0
                        val opcode = b0 and 0x0f
                        val masked = (b1 and 0x80) != 0
                        var len = (b1 and 0x7f).toLong()
                        if (len == 126L) len = dataIn.readUnsignedShort().toLong()
                        else if (len == 127L) len = dataIn.readLong()
                        if (len < 0 || len > maxBytes) throw IOException("长连接消息过大")
                        val maskKey = if (masked) ByteArray(4).also(dataIn::readFully) else null
                        val payload = ByteArray(len.toInt()).also(dataIn::readFully)
                        if (maskKey != null) for (i in payload.indices) payload[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                        when (opcode) {
                            0x8 -> { rt.close(); break }
                            0x9 -> rt.sendFrame(0xA, payload)
                            0xA -> Unit
                            0x1 -> {
                                val parsed = runCatching { JSONObject(String(payload, Charsets.UTF_8)) }.getOrNull()
                                if (parsed != null) {
                                    when (parsed.optString("type")) {
                                        "ping" -> rt.sendJson(json("type" to "pong"))
                                        "pong" -> Unit
                                        else -> onEvent(parsed)
                                    }
                                }
                            }
                        }
                    }
                    if (continuation.isActive) continuation.resumeWith(Result.success(Unit))
                } catch (e: Exception) {
                    if (continuation.isActive) continuation.resumeWith(Result.failure(e))
                }
            }
        } finally {
            runCatching { ssl?.close() }
            runCatching { rawSocket.close() }
            onClose()
        }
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
        checkMembership()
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
            val probeTimeout = if (network == SyncNetwork.TAILSCALE) 4000 else 2500
            connection.connectTimeout = when {
                route == "leave" -> 1500
                route == "pair" -> if (network == SyncNetwork.TAILSCALE) 5000 else 4000
                route == "hello" || fastConnect -> probeTimeout
                else -> 5000
            }
            connection.readTimeout = when (route) {
                "resources" -> 120000
                "changes" -> 105000
                "leave" -> 1500
                "hello" -> probeTimeout
                else -> 8000
            }
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $bearer")
            onOpen?.invoke(connection)
            connection.outputStream.use { it.write(bytes) }
            val code = connection.responseCode
            check(code == 200 || code == 400 || code == 403) { "对方设备返回 HTTP $code" }
            val input = if (code == 200) connection.inputStream else connection.errorStream
            val output = ByteArrayOutputStream()
            input?.use { stream ->
                val buffer = ByteArray(8192)
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    require(output.size() + read <= maxBytes) { "同步响应过大" }
                    output.write(buffer, 0, read)
                }
            }
            val result = runCatching { JSONObject(output.toString("UTF-8")) }.getOrDefault(JSONObject())
            if (code == 403) {
                val msg = result.optString("error").take(180)
                val isRevoked = route !in setOf("pair", "pin") && (result.optBoolean("revoked") || msg.contains("移出") || msg.contains("授权") || msg.isEmpty())
                if (isRevoked) throw PeerRevokedException(msg.ifEmpty { "对方设备已移出配对，请重新扫码" })
                error(msg.ifEmpty { "邀请已失效，请重新展码" })
            }
            if (code != 200 || result.has("error")) {
                val msg = result.optString("error", "同步失败").take(180)
                if (result.optBoolean("revoked") || (route !in setOf("pair", "pin") && msg.contains("移出"))) {
                    throw PeerRevokedException(msg)
                }
                error(msg)
            }
            return result
        } finally {
            connection.disconnect()
        }
    }

    internal class UploadOffsetMismatchException(val serverWritten: Long) :
        IOException("上传偏移不一致，服务端已接收 $serverWritten 字节")

    private fun openPeerConnection(path: String): HttpsURLConnection {
        checkMembership()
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
            if (code == 403) error("邀请已失效或设备已移出组，请核对同步状态")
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
            if (code == 403) error("邀请已失效或设备已移出组，请核对同步状态")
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

    /** Downloads a single content-addressed blob directly into target while computing SHA-256 in-flight. */
    fun downloadObject(
        packageHash: String,
        sha256: String,
        expectedBytes: Long,
        target: File,
        onCheckActive: () -> Unit = {},
    ) {
        val connection = openPeerConnection("resources/object?hash=$packageHash&sha=$sha256")
        val tmp = File(target.parentFile, "${target.name}.${java.util.UUID.randomUUID()}.tmp")
        try {
            connection.connectTimeout = if (network == SyncNetwork.TAILSCALE) 10_000 else 6_000
            connection.readTimeout = 60_000
            connection.requestMethod = "GET"
            val code = connection.responseCode
            if (code != 200) {
                val detail = runCatching {
                    val body = (connection.errorStream ?: connection.inputStream)?.bufferedReader()?.use { it.readText() }
                    body?.takeIf { it.isNotBlank() }?.let { JSONObject(it).optString("error").takeIf { msg -> msg.isNotBlank() } }
                }.getOrNull()
                error(if (detail != null) "对象下载失败 HTTP $code：$detail" else "对象下载失败 HTTP $code")
            }
            val md = MessageDigest.getInstance("SHA-256")
            var total = 0L
            tmp.parentFile?.mkdirs()
            connection.inputStream.use { input ->
                FileOutputStream(tmp).buffered(256 * 1024).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        onCheckActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        check(total <= expectedBytes) { "对象大小超出声明" }
                        md.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
            val actualSha = md.digest().joinToString("") { "%02x".format(it) }
            check(total == expectedBytes && actualSha == sha256) { "对象校验失败" }
            if (target.exists()) target.delete()
            check(tmp.renameTo(target)) { "对象保存失败" }
        } catch (err: Exception) {
            tmp.delete()
            throw err
        } finally {
            connection.disconnect()
        }
    }

    /** Uploads a single content-addressed blob directly without zip compression. */
    fun uploadObject(
        transferId: String,
        sha256: String,
        source: File,
        expectedBytes: Long,
        onCheckActive: () -> Unit = {},
    ) {
        val connection = openPeerConnection("resources/object?id=$transferId&sha=$sha256")
        try {
            connection.connectTimeout = if (network == SyncNetwork.TAILSCALE) 10_000 else 6_000
            connection.readTimeout = 60_000
            connection.requestMethod = "PUT"
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(expectedBytes)
            connection.setRequestProperty("Content-Type", "application/octet-stream")
            FileInputStream(source).use { input ->
                connection.outputStream.use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var sent = 0L
                    while (sent < expectedBytes) {
                        onCheckActive()
                        val want = minOf(buffer.size.toLong(), expectedBytes - sent).toInt()
                        val count = input.read(buffer, 0, want)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        sent += count
                    }
                    output.flush()
                }
            }
            val code = connection.responseCode
            val stream = if (code == 200) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            check(code == 200) { "对象上传失败 HTTP $code ${text.take(120)}" }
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

internal class PeerStore(private val context: Context, private val member: String? = null) {
    private val group = PocketGroup(context)
    private val directory = context.getSharedPreferences("pocket-devices", Context.MODE_PRIVATE)
    private fun records(id: String) = context.getSharedPreferences(
        if (id == "legacy") "pocket-peer" else "pocket-peer.$id", Context.MODE_PRIVATE,
    )
    init {
        if (!directory.contains("selection") && records("legacy").contains("peer")) {
            select("legacy", setOf("legacy"))
        }
        if (!directory.contains("scopes")) {
            val legacy = ids.map(::records)
            val ranges = legacy.map { it.getStringSet("scopes", setOf("preferences", "worldbook", "model")).orEmpty() }
            val incoming = context.getSharedPreferences("pocket-listener", Context.MODE_PRIVATE).all.isNotEmpty()
            val review = incoming || legacy.size > 1 || legacy.any { it.getBoolean("needsReview", false) }
            directory.edit().putStringSet("scopes", syncGrants(sharedSyncScopes(ranges)))
                .putBoolean("automatic", legacy.all { it.getBoolean("automatic", true) })
                .putBoolean("needsReview", review).apply()
        }
    }
    val selection get() = member ?: directory.getString("selection", "").orEmpty()
    private val ids get() = directory.getStringSet("devices", emptySet()).orEmpty().toSet()
    private val settings get() = records(selection)
    fun contains(fingerprint: String): Boolean {
        if (group.removed(fingerprint)) return false
        if (fingerprint in ids) return true
        val legacy = records("legacy").getString("peer", null) ?: return false
        return "legacy" in ids && secret.decrypt(legacy).substringBefore('.') == fingerprint
    }
    fun devices() = ids.sorted().filterNot(group::removed).map { id -> TrustedPeer(id, records(id).getString("address", "").orEmpty()) }
    private fun select(id: String, devices: Set<String>) {
        check(directory.edit().putStringSet("devices", devices).putString("selection", id).commit()) { "保存设备列表失败" }
    }
    fun activate(id: String) {
        require(id in ids && records(id).contains("peer")) { "请重新选择信任设备" }
        select(id, ids)
    }
    private val secret = PocketSecret("${context.packageName}.pairing.v1")
    val address get() = settings.getString("address", "").orEmpty()
    val scopes get() = savedSyncScopes(directory.getStringSet("scopes", syncGrants(allSyncScopes)).orEmpty())
    val automatic get() = directory.getBoolean("automatic", true)
    val needsReview get() = directory.getBoolean("needsReview", false)
    val endpoints get() = settings.getStringSet("endpoints", emptySet()).orEmpty().toList()
    val last get() = settings.getString("last", "").orEmpty()
    fun checkState(id: String = selection): MemberCheck {
        val row = records(id)
        return MemberCheck(row.getLong("checkedAt", 0L), row.getInt("failures", 0))
    }
    fun nextWait(minutes: Int, now: Long = System.currentTimeMillis()) =
        devices().minOfOrNull { checkState(it.id).waitMs(now, minutes) } ?: 300_000L
    fun platform(id: String) = records(id).getString("platform", "").orEmpty()
    fun rememberPlatform(value: String) {
        if (value in setOf("Android", "iOS", "PC")) settings.edit().putString("platform", value).apply()
    }
    val failures get() = settings.getInt("failures", 0)

    fun checked(success: Boolean) {
        if (selection !in ids || group.removed(selection)) return
        settings.edit().putLong("checkedAt", System.currentTimeMillis())
            .putInt("failures", if (success) 0 else (failures + 1).coerceAtMost(10)).apply()
    }

    fun options(scopes: Set<String>, automatic: Boolean, confirm: Boolean) {
        check(directory.edit().putStringSet("scopes", syncGrants(scopes)).putBoolean("automatic", automatic)
            .putBoolean("needsReview", needsReview && !confirm).commit()) { "同步设置保存失败" }
    }

    fun route(peer: PocketPeer, endpoints: List<String>, local: List<String>) {
        val candidates = cachedRoutes(peer.address, endpoints, this.endpoints)
        settings.edit().putString("address", peer.address).putStringSet("endpoints", candidates)
            .putStringSet("local", local.toSet()).apply()
    }

    fun baseline(key: String): String? = settings.getString("base.$key", null)
    fun revision(key: String, localHash: String): String? =
        if (baseline(key) == localHash) settings.getString("revision.$key", null) else null
    fun fields(key: String) = settings.getString("fields.$key", null)?.let { JSONObject(it) }
    fun remember(key: String, hash: String, revision: String? = null, value: JSONObject? = null) = settings.edit()
        .putString("fields.$key", value?.let { fieldHashes(it).toString() })
        .putString("base.$key", hash).putString("revision.$key", revision).apply()
    fun report(text: String) = settings.edit().putString("last", text).apply()

    fun load(): PocketPeer {
        val ciphertext = settings.getString("peer", null) ?: error("请先加入设备组")
        return PocketPeer.parse("$address#${secret.decrypt(ciphertext)}").inGroup(group)
    }

    fun save(peer: PocketPeer, selectNew: Boolean = true) {
        val encrypted = secret.encrypt(peer.credentials())
        val id = peer.fingerprint
        val target = records(id)
        check(target.edit().clear().putString("address", peer.address).putString("peer", encrypted)
            .commit()) { "配对信息保存失败" }
        select(if (selectNew || selection.isEmpty()) id else selection, ids + id)
    }

    fun forget() {
        val old = settings
        val remaining = ids - selection
        select(remaining.sorted().firstOrNull().orEmpty(), remaining)
        check(old.edit().clear().commit()) { "配对信息清除失败" }
    }

    fun forgetMember(fingerprintOrId: String): String {
        if (fingerprintOrId.isEmpty()) return ""
        val matched = mutableSetOf<String>()
        var resolvedFp = if (fingerprintOrId != "legacy") fingerprintOrId else ""
        for (id in ids) {
            if (id == fingerprintOrId) {
                matched.add(id)
                if (id == "legacy") {
                    val raw = records("legacy").getString("peer", null)
                    if (raw != null) resolvedFp = runCatching { secret.decrypt(raw).substringBefore('.') }.getOrDefault("")
                }
            } else if (id == "legacy") {
                val raw = records("legacy").getString("peer", null)
                val fp = raw?.let { runCatching { secret.decrypt(it).substringBefore('.') }.getOrNull() }
                if (fp == fingerprintOrId) {
                    matched.add(id)
                    resolvedFp = fp
                }
            }
        }
        val remaining = (ids - matched).filterNot(group::removed).toSet()
        val nextSelection = if (selection in remaining) selection else remaining.sorted().firstOrNull().orEmpty()
        select(nextSelection, remaining)
        for (id in matched) {
            records(id).edit().clear().apply()
        }
        return resolvedFp
    }
}
