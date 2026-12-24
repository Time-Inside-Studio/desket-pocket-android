package app.desket.pocket

import java.util.UUID
import org.json.JSONObject

// Main-thread registry. A link is registered only after authenticated events.ready.
internal class DeviceEvents {
    private val stream = UUID.randomUUID().toString()
    private var sequence = 0L
    private val links = mutableMapOf<Any, Link>()
    private val seen = mutableMapOf<String, LinkedHashSet<String>>()
    var onEvent: ((String, String, String) -> Unit)? = null

    private class Link(val peer: String, val nearby: Boolean, val active: () -> Boolean, val write: (JSONObject) -> Unit)

    fun attach(key: Any, peer: String, nearby: Boolean = false, active: () -> Boolean, write: (JSONObject) -> Unit) {
        if (peer.isNotEmpty() && active()) links[key] = Link(peer, nearby, active, write)
    }

    fun detach(key: Any) {
        val peer = links.remove(key)?.peer ?: return
        if (links.values.none { it.peer == peer }) seen.remove(peer)
    }

    fun send(peer: String, topic: String, body: String, ttlMs: Int): Boolean {
        val link = links.values.firstOrNull { !it.nearby && it.peer == peer && it.active() }
            ?: links.values.firstOrNull { it.nearby && it.peer == peer && it.active() } ?: return false
        val now = System.currentTimeMillis()
        val frame = json("type" to "event", "v" to 1, "stream" to stream, "seq" to ++sequence,
            "topic" to topic, "body" to body, "sentAt" to now, "ttlMs" to ttlMs)
        if (!valid(frame, now)) return false
        link.write(frame)
        return true
    }

    fun receive(key: Any, frame: JSONObject) {
        val link = links[key] ?: return
        val handler = onEvent ?: return
        if (!link.active() || !valid(frame, System.currentTimeMillis())) return
        val ids = seen.getOrPut(link.peer) { linkedSetOf() }
        if (!ids.add(frame.getString("stream") + ":" + frame.getLong("seq"))) return
        if (ids.size > replayWindow) ids.remove(ids.first())
        handler(link.peer, frame.getString("topic"), frame.getString("body"))
    }

    private fun valid(frame: JSONObject, now: Long): Boolean {
        val sent = frame.opt("sentAt") as? Number ?: return false
        val ttl = frame.opt("ttlMs") as? Number ?: return false
        val seq = frame.opt("seq") as? Number ?: return false
        return frame.opt("type") == "event" && frame.opt("v") == 1 &&
            seq.toDouble() == seq.toLong().toDouble() && seq.toLong() in 1..9007199254740991L &&
            sent.toDouble() == sent.toLong().toDouble() && ttl.toDouble() == ttl.toLong().toDouble() &&
            ttl.toLong() in 1..maxLifetimeMs && sent.toLong() in (now - ttl.toLong() + 1)..(now + maxLifetimeMs) &&
            streamPattern.matches(frame.opt("stream") as? String ?: return false) &&
            topicPattern.matches(frame.opt("topic") as? String ?: return false) &&
            frame.opt("body") is String && frame.toString().toByteArray().size <= maxEventBytes
    }

    companion object {
        const val changeWindowMs = 50L
        private const val maxEventBytes = 2048
        private const val maxLifetimeMs = 10_000L
        private const val replayWindow = 256
        private val streamPattern = Regex("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")
        private val topicPattern = Regex("[a-z][a-z0-9.]{0,63}")
        fun ready() = json("type" to "events.ready", "v" to 1)
    }
}
