package app.desket.pocket

import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal fun relayAddress(host: String, fingerprint: String): String {
    if (host.isEmpty() || fingerprint.isEmpty()) return ""
    val pin = runCatching { Base64.getUrlDecoder().decode(fingerprint) }.getOrNull() ?: return ""
    if (pin.size != 32) return ""
    return "dk-" + pin.take(16).joinToString("") { "%02x".format(it) } + ".$host:443"
}

/** The outer TLS connection authenticates the listener. The inner stream is still device-pinned TLS. */
internal class PocketRelay(private val host: String, private val tls: SSLContext, private val target: InetSocketAddress) {
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val lifetime = Job()
    private val io = CoroutineScope(lifetime + Dispatchers.IO)

    fun start() {
        repeat(5) { index ->
            io.launch {
                delay(index * 750L)
                while (isActive) {
                    if (sockets.size >= 32) { delay(1000); continue }
                    val tunnel = tls.socketFactory.createSocket() as SSLSocket
                    sockets.add(tunnel)
                    var handedOff = false
                    try {
                        if (!isActive) return@launch
                        tunnel.sslParameters = tunnel.sslParameters.apply {
                            endpointIdentificationAlgorithm = "HTTPS"
                            serverNames = listOf(javax.net.ssl.SNIHostName(host))
                        }
                        tunnel.connect(InetSocketAddress(host, 443), 10000)
                        tunnel.soTimeout = 10000
                        tunnel.startHandshake()
                        val input = DataInputStream(tunnel.inputStream)
                        val length = input.readUnsignedByte()
                        require(length in 1..45)
                        input.readFully(ByteArray(length))
                        tunnel.soTimeout = 60000
                        if (input.read() == 1 && isActive) {
                            tunnel.soTimeout = 0
                            io.launch { forward(tunnel) }
                            handedOff = true
                        }
                    } catch (_: java.io.IOException) {
                        delay(5000)
                    } catch (_: IllegalArgumentException) {
                        delay(5000)
                    } finally {
                        if (!handedOff) close(tunnel)
                    }
                    if (!handedOff) delay(250)
                }
            }
        }
    }

    private fun forward(tunnel: Socket) {
        val local = Socket()
        sockets.add(local)
        try {
            if (!lifetime.isActive) return
            local.connect(target, 5000)
            io.launch {
                try { local.inputStream.copyTo(tunnel.outputStream) }
                catch (_: java.io.IOException) { /* peer disconnected */ }
                finally { close(tunnel) }
            }
            tunnel.inputStream.copyTo(local.outputStream)
        } catch (_: java.io.IOException) { /* retry via the next connection */ }
        finally { close(local); close(tunnel) }
    }

    private fun close(socket: Socket) {
        sockets.remove(socket)
        runCatching { socket.close() }
    }

    fun stop() {
        lifetime.cancel()
        sockets.forEach(::close)
    }
}
