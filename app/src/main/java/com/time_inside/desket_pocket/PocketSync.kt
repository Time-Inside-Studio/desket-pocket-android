package com.time_inside.desket_pocket

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.net.URI
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal fun portableModel(settings: JSONObject): JSONObject {
    val base = settings.getString("baseUrl")
    val chat = settings.getString("model")
    val memory = settings.getString("memoryModel")
    val enabled = settings.get("enabled")
    require(enabled is Boolean && (!enabled || base.isNotBlank() && chat.isNotBlank()) &&
        (memory.isBlank() || base.isNotBlank()) && listOf(base, chat, memory).all { it.length <= 500 && '\u0000' !in it }) { "模型用途配置无效" }
    if (base.isNotEmpty()) {
        val uri = runCatching { URI(base) }.getOrNull()
        require(uri != null && uri.scheme == "https" && uri.host != null && uri.userInfo == null &&
            uri.query == null && uri.fragment == null) { "同步仅支持 HTTPS Chat Completions 接口地址" }
    }
    return json("baseUrl" to base, "model" to chat, "memoryModel" to memory, "enabled" to enabled)
}

internal fun syncSummary(scope: JSONObject, current: JSONObject, incoming: JSONObject): String {
    val target = "${scope.optString("characterId")} · ${scope.optString("version")}"
    fun change(label: String, key: String) = "$label：${current.getString(key).ifBlank { "未设置" }} → ${incoming.getString(key).ifBlank { "未设置" }}"
    return when (scope.getString("kind")) {
        "model" -> {
            require(incoming.length() == 4) { "模型配置包含额外字段" }
            portableModel(incoming)
            listOf(change("接口", "baseUrl"), change("聊天模型", "model"), change("记忆模型", "memoryModel"),
                "接收后聊天：${if (incoming.getBoolean("enabled")) "开启" else "关闭"} · 使用手机本机密钥").joinToString("\n")
        }
        "preferences" -> listOf(target, change("称呼", "address"), change("关系", "relationship"),
            change("口头禅", "catchphrase"), change("备注", "notes")).joinToString("\n")
        "worldbook" -> {
            require(incoming.getString("characterId") == scope.getString("characterId")) { "世界书属于其他角色" }
            val rows = incoming.getJSONArray("entries")
            val titles = List(minOf(5, rows.length())) { rows.getJSONObject(it).getString("title").take(60) }
            "$target\n整本替换：${current.getJSONArray("entries").length()} 条 → ${rows.length()} 条\n${titles.joinToString("、")}"
        }
        else -> error("未知同步类别")
    }
}

private fun canonical(value: Any): String = when (value) {
    is JSONObject -> value.keys().asSequence().sorted().joinToString(",", "{", "}") { JSONObject.quote(it) + ":" + canonical(value.get(it)) }
    is JSONArray -> (0 until value.length()).joinToString(",", "[", "]") { canonical(value.get(it)) }
    is String -> JSONObject.quote(value)
    else -> value.toString()
}

internal fun syncHash(value: JSONObject) = canonical(value).toByteArray().sha256()

internal enum class SyncDirection { SAME, PULL, PUSH, CONFLICT }

internal fun syncDirection(kind: String, local: JSONObject, remote: JSONObject, baseline: String?): SyncDirection {
    fun blank(value: JSONObject) = when (kind) {
        "preferences" -> listOf("address", "relationship", "catchphrase", "notes").all { value.getString(it).isEmpty() }
        "worldbook" -> value.getJSONArray("entries").length() == 0 && value.getBoolean("enabled") && value.getInt("budget") == 2400
        "model" -> value.getString("baseUrl").isEmpty() && value.getString("model").isEmpty() && value.getString("memoryModel").isEmpty() && !value.getBoolean("enabled")
        else -> false
    }
    val here = syncHash(local)
    val there = syncHash(remote)
    return when {
        here == there -> SyncDirection.SAME
        here == baseline || baseline == null && blank(local) -> SyncDirection.PULL
        there == baseline || baseline == null && blank(remote) -> SyncDirection.PUSH
        else -> SyncDirection.CONFLICT
    }
}

internal class PocketSync(private val context: Context) {
    private val store = PeerStore(context)
    private val discovery = PocketDiscovery(context)
    var discovered by mutableStateOf(JSONArray())
        private set
    var scopes by mutableStateOf(store.scopes)
        private set
    var automatic by mutableStateOf(store.automatic)
        private set
    var last by mutableStateOf(store.last)
        private set
    private var watching = false
    private var searching = false

    fun watch(enabled: Boolean) {
        watching = enabled
        if (enabled) runCatching { discovery.start() } else if (!searching) discovery.stop()
        discovered = discovery.devices()
    }

    fun refreshDiscovery() { discovered = discovery.devices() }

    fun report(text: String) {
        last = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date()) + " · " + text
        store.report(last)
    }

    private suspend fun connect(): Pair<PocketPeer, JSONObject> {
        val previous = withContext(Dispatchers.IO) { store.load() }
        fun nearby() = json("rows" to discovery.devices()).rows("rows").filter { it.optString("fingerprint") == previous.fingerprint }.map { it.getString("address") }
        suspend fun locate(): Pair<PocketPeer, JSONObject> {
            val peer = bestPeer(previous, store.endpoints + nearby())
            val local = withContext(Dispatchers.IO) { localAddresses() }
            val result = withContext(Dispatchers.IO) { peer.request("hello", json("addresses" to JSONArray(local))) }
            store.route(peer, result.getJSONArray("addresses").strings(), local)
            address = peer.address
            return peer to result
        }
        return try { locate() } catch (_: java.io.IOException) {
            searching = true
            try {
                discovery.start()
                delay(5500)
                locate()
            } finally {
                searching = false
                if (!watching) discovery.stop()
            }
        }
    }

    suspend fun reconcile(entry: CharacterEntry?, manual: Boolean, read: suspend (JSONObject) -> JSONObject,
                          apply: suspend (JSONObject, JSONObject, String) -> Unit, refresh: suspend () -> Unit) {
        if (address.isEmpty() || pending || preview != null || !manual && !automatic) return
        val (peer, remote) = connect()
        val enabled = scopes.intersect(remote.getJSONArray("scopes").strings().toSet())
        if (!manual && !remote.getBoolean("automatic")) return report("电脑已暂停自动同步")
        val notes = mutableListOf<String>()
        val labels = mapOf("model" to "模型", "preferences" to "相处偏好", "worldbook" to "世界书")
        suspend fun attempt(label: String, action: suspend () -> Unit) {
            try { action() } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { notes.add("$label：" + (failure.message?.takeIf { it.firstOrNull()?.code in 0x4e00..0x9fff }?.take(80) ?: "等待重试")) }
        }
        for ((kind, label) in labels) {
            if (kind !in enabled || kind != "model" && entry == null) continue
            attempt(label) {
                val scope = json("kind" to kind)
                if (kind != "model") scope.put("characterId", entry!!.id).put("version", entry.version)
                val key = syncHash(scope)
                val request = json("scope" to scope)
                val result = withContext(Dispatchers.IO) { peer.request("read", request) }
                val value = result.getJSONObject("value")
                val local = read(scope)
                syncSummary(scope, local, value)
                val direction = syncDirection(kind, local, value, store.baseline(key))
                when (direction) {
                    SyncDirection.SAME -> store.remember(key, syncHash(local))
                    SyncDirection.CONFLICT -> notes.add("$label：两端内容不同，请手动选择方向")
                    SyncDirection.PULL -> {
                        apply(scope, value, syncHash(local))
                        store.remember(key, syncHash(value))
                    }
                    SyncDirection.PUSH -> {
                        withContext(Dispatchers.IO) {
                            peer.request("apply", request.put("value", local).put("revision", result.getString("revision")))
                        }
                        store.remember(key, syncHash(local))
                    }
                }
            }
        }
        val resources = enabled.intersect(setOf("characters", "collections"))
        if (resources.isNotEmpty()) attempt("资源包") {
            try {
                val count = syncResources(context, peer, resources)
                if (count > 0) notes.add("新增 $count 个资源包")
            } finally { currentCoroutineContext().ensureActive(); refresh() }
        }
        report(notes.joinToString("\n").ifBlank { if (enabled.none { it != "credentials" }) "请选择双方共用的同步范围" else "同步完成" })
    }
    private data class Preview(val scope: JSONObject, val value: JSONObject, val localRevision: String, val summary: String)
    private var preview by mutableStateOf<Preview?>(null)
    private var pendingId by mutableStateOf<String?>(null)
    val summary get() = preview?.summary.orEmpty()
    val pending get() = pendingId != null
    var address by mutableStateOf(store.address)
        private set
    var message by mutableStateOf("")
        private set

    private suspend fun exchange(endpoint: String, request: (PocketPeer) -> JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val peer = store.load().at(endpoint)
        val result = request(peer)
        if (endpoint != store.address) store.save(peer)
        result
    }.also { address = endpoint }

    suspend fun run(method: String, params: JSONObject, entry: CharacterEntry?,
                    read: suspend (JSONObject) -> JSONObject, write: suspend (JSONObject, JSONObject) -> Unit) {
        message = ""
        try {
            when (method) {
                "sync.pair" -> {
                    check(address.isEmpty()) { "请先解除本机配对" }
                    val invite = if (params.has("pin")) PocketPeer.discovered(params.getString("address"), params.getString("fingerprint"), params.getString("pin"))
                        else PocketPeer.parse(params.getString("invite"))
                    withContext(Dispatchers.IO) { store.save(invite.pair()) }
                    address = store.address
                    message = "已配对 $address"
                }
                "sync.options" -> {
                    scopes = params.getJSONArray("scopes").strings().toSet()
                    automatic = params.getBoolean("automatic")
                    store.options(scopes, automatic)
                    preview = null
                    message = "同步设置已保存"
                }
                "sync.credentials" -> {
                    check(!pending && preview == null && "credentials" in scopes) { "请先开启凭据同步并处理待确认事项" }
                    val scope = json("kind" to "model")
                    val local = read(scope)
                    val key = params.getString("apiKey").trim()
                    require(key.length in 1..4000 && key.none { it == '\r' || it == '\n' || it == '\u0000' }) { "密钥格式无效" }
                    val result = exchange(address) { it.request("credentials", json("baseUrl" to local.getString("baseUrl"), "apiKey" to key)) }
                    pendingId = result.getString("id")
                    write(json("kind" to "credentials"), local.put("apiKey", key))
                    message = "手机密钥已保存，请在电脑上核对地址并确认替换"
                }
                "sync.forget" -> {
                    withContext(Dispatchers.IO) { store.forget() }
                    address = ""
                    last = ""
                    scopes = store.scopes
                    automatic = store.automatic
                    preview = null
                    pendingId = null
                    message = "已清除本机配对，请在电脑上解除配对以撤销授权和待处理的写入"
                }
                "sync.cancel", "sync.status" -> {
                    val id = pendingId
                    if (id == null) {
                        preview = null
                        message = "已取消接收"
                        return
                    }
                    val route = if (method == "sync.cancel") "cancel" else "status"
                    val result = exchange(params.optString("address", address)) { it.request(route, json("id" to id)) }
                    val state = result.getString("state")
                    if (state != "pending") pendingId = null
                    message = when (state) {
                        "pending" -> "等待电脑确认，请在电脑端刷新状态"
                        "applied" -> "电脑已接收"
                        "rejected" -> "本次发送已取消或被拒绝"
                        else -> "电脑端同步会话已结束，请核对电脑上的数据"
                    }
                }
                "sync.apply" -> {
                    val selected = checkNotNull(preview) { "请先拉取预览" }
                    val local = read(selected.scope)
                    if (local.toString().toByteArray().sha256() != selected.localRevision) {
                        preview = null
                        error("本机数据已变化，请重新获取预览")
                    }
                    write(selected.scope, selected.value)
                    preview = null
                    message = "已接收电脑上的设置"
                }
                "sync.pull", "sync.push" -> {
                    check(!pending && preview == null) { "请先处理上一次同步" }
                    val endpoint = params.getString("address")
                    val kind = params.getString("kind")
                    check(kind in scopes) { "请先开启该类别的同步" }
                    val scope = json("kind" to kind)
                    if (kind != "model") {
                        checkNotNull(entry) { "请在手机上启动要同步的角色" }
                        scope.put("characterId", entry.id).put("version", entry.version)
                    }
                    val local = read(scope)
                    val request = json("scope" to scope)
                    if (method == "sync.pull") {
                        val incoming = exchange(endpoint) { it.request("read", request) }.getJSONObject("value")
                        preview = Preview(scope, incoming, local.toString().toByteArray().sha256(), syncSummary(scope, local, incoming))
                    } else {
                        val result = exchange(endpoint) { peer ->
                            val revision = peer.request("revision", request).getString("revision")
                            peer.request("push", request.put("revision", revision).put("value", local))
                        }
                        pendingId = result.getString("id")
                        message = "已发送，请在电脑端刷新并确认接收"
                    }
                }
                else -> error("未知同步操作")
            }
        } catch (_: SSLException) {
            error("无法验证电脑身份，请核对设备、系统时间和配对记录")
        } catch (_: SocketTimeoutException) {
            error("连接超时，请检查电脑同步状态与防火墙")
        } catch (_: java.io.IOException) {
            error("设备通信中断，请确认两端处于同一局域网，并在电脑上开启同步")
        }
    }
}
