package com.time_inside.desket_pocket

import android.content.Context
import java.io.ByteArrayOutputStream
import java.net.Proxy
import java.net.URI
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import org.json.JSONObject

internal class PocketPeer private constructor(val address: String, val fingerprint: String, private val bearer: String,
                                              private val loopback: Boolean = false, private val shortCode: Boolean = false) {
    private val host = address.substringBefore(':')
    private val pin: ByteArray

    init {
        val octets = host.split('.').map { part -> part.toIntOrNull()?.takeIf { it in 0..255 && it.toString() == part } }
        require(loopback && host == "127.0.0.1" && address.matches(Regex("127\\.0\\.0\\.1:[0-9]{1,5}")) ||
            address == "$host:39761" && octets.size == 4 && null !in octets && (octets[0] == 10 ||
            octets[0] == 192 && octets[1] == 168 || octets[0] == 172 && octets[1]!! in 16..31)) { "请填写电脑端显示的局域网 IPv4 地址和端口" }
        val encoded = Regex("[A-Za-z0-9_-]{43}")
        require(encoded.matches(fingerprint) && (if (shortCode) Regex("[0-9]{8}").matches(bearer) else encoded.matches(bearer))) { "配对邀请格式无效" }
        pin = Base64.getUrlDecoder().decode(fingerprint)
    }

    fun at(endpoint: String) = PocketPeer(endpoint, fingerprint, bearer)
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

    fun pair(): PocketPeer {
        val response = request(if (shortCode) "pin" else "pair", JSONObject())
        return PocketPeer(address, fingerprint, response.getString("token"), loopback)
    }

    fun request(route: String, body: JSONObject): JSONObject {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= maxBytes) { "同步数据超过大小限制" }
        val connection = URI("https://$address/desket/v1/$route").toURL().openConnection(Proxy.NO_PROXY) as HttpsURLConnection
        try {
            connection.sslSocketFactory = tls
            connection.setHostnameVerifier { name, session ->
                name == host && (session.peerCertificates.firstOrNull() as? X509Certificate)?.let(::matches) == true
            }
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = if (route == "hello") 2000 else 5000
            connection.readTimeout = when (route) { "resources" -> 120000; "hello" -> 2000; else -> 8000 }
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $bearer")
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

    companion object {
        private const val maxBytes = 2 * 1024 * 1024

        fun discovered(address: String, fingerprint: String, pin: String) = PocketPeer(address, fingerprint, pin, shortCode = true)

        fun parse(invite: String, loopback: Boolean = false): PocketPeer {
            val parts = invite.trim().split('#')
            require(parts.size == 2 && parts[1].count { it == '.' } == 1) { "请粘贴电脑端的完整邀请" }
            return PocketPeer(parts[0], parts[1].substringBefore('.'), parts[1].substringAfter('.'), loopback)
        }
    }
}

internal class PeerStore(context: Context) {
    private val settings = context.getSharedPreferences("pocket-peer", Context.MODE_PRIVATE)
    private val secret = PocketSecret("${context.packageName}.pairing.v1")
    val address get() = settings.getString("address", "").orEmpty()
    val scopes get() = settings.getStringSet("scopes", setOf("preferences", "worldbook", "model")).orEmpty().toSet()
    val automatic get() = settings.getBoolean("automatic", true)
    val endpoints get() = settings.getStringSet("endpoints", emptySet()).orEmpty().toList()
    val last get() = settings.getString("last", "").orEmpty()

    fun options(scopes: Set<String>, automatic: Boolean) {
        settings.edit().putStringSet("scopes", scopes).putBoolean("automatic", automatic).apply()
    }

    fun route(peer: PocketPeer, endpoints: List<String>, local: List<String>) {
        settings.edit().putString("address", peer.address).putStringSet("endpoints", endpoints.take(16).toSet())
            .putStringSet("local", local.toSet()).apply()
    }

    fun baseline(key: String): String? = settings.getString("base.$key", null)
    fun remember(key: String, hash: String) = settings.edit().putString("base.$key", hash).apply()
    fun report(text: String) = settings.edit().putString("last", text).apply()

    fun load(): PocketPeer {
        val ciphertext = settings.getString("peer", null) ?: error("请先配对电脑")
        return PocketPeer.parse("$address#${secret.decrypt(ciphertext)}")
    }

    fun save(peer: PocketPeer) {
        val encrypted = secret.encrypt(peer.credentials())
        check(settings.edit().putString("address", peer.address).putString("peer", encrypted).commit()) { "配对信息保存失败" }
    }

    fun forget() {
        check(settings.edit().clear().commit()) { "配对信息清除失败" }
    }
}
