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

internal val profileScopes = mapOf("memories" to "长期记忆", "events" to "重要事件", "summaries" to "会话摘要",
    "care" to "养成状态", "wardrobe" to "衣柜搭配")

internal fun syncSummary(scope: JSONObject, current: JSONObject, incoming: JSONObject): String {
    fun change(label: String, key: String) = "$label：${current.getString(key).ifBlank { "未设置" }} → ${incoming.getString(key).ifBlank { "未设置" }}"
    return when (scope.getString("kind")) {
        "model" -> {
            require(incoming.length() == 4) { "模型配置包含额外字段" }
            portableModel(incoming)
            listOf(change("服务地址", "baseUrl"), change("聊天模型", "model"), change("记忆模型", "memoryModel"),
                "替换后聊天：${if (incoming.getBoolean("enabled")) "开启" else "关闭"} · 使用手机已有密钥").joinToString("\n")
        }
        "preferences" -> listOf(change("称呼", "address"), change("关系", "relationship"),
            change("口头禅", "catchphrase"), change("备注", "notes")).joinToString("\n")
        "worldbook" -> {
            require(incoming.getString("characterId") == scope.getString("characterId")) { "世界书属于其他角色" }
            val rows = incoming.getJSONArray("entries")
            val titles = List(minOf(5, rows.length())) { rows.getJSONObject(it).getString("title").take(60) }
            "整本替换：${current.getJSONArray("entries").length()} 条 → ${rows.length()} 条\n${titles.joinToString("、")}"
        }
        "memories", "events", "summaries" -> "整组替换：${current.getJSONArray("rows").length()} 条 → ${incoming.getJSONArray("rows").length()} 条"
        "care" -> listOf("hunger", "energy", "cleanliness").zip(listOf("饱腹", "精力", "洁净")).joinToString(" · ") { (key, label) ->
            "$label ${current.getInt(key)} → ${incoming.getInt(key)}"
        }
        "wardrobe" -> change("衣服", "outfit") + " · " + change("姿态", "pose")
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
        "memories", "events", "summaries" -> value.getJSONArray("rows").length() == 0
        "worldbook" -> value.getJSONArray("entries").length() == 0 && value.getBoolean("enabled") && value.getInt("budget") == 2400
        "model" -> value.getString("baseUrl").isEmpty() && value.getString("model").isEmpty() && value.getString("memoryModel").isEmpty() && !value.getBoolean("enabled")
        else -> false
    }
    val here = syncHash(local)
    val there = syncHash(remote)
    return when {
        here == there -> SyncDirection.SAME
        kind == "care" && baseline == null && local.has("at") != remote.has("at") ->
            if (local.has("at")) SyncDirection.PUSH else SyncDirection.PULL
        here == baseline || baseline == null && blank(local) -> SyncDirection.PULL
        there == baseline || baseline == null && blank(remote) -> SyncDirection.PUSH
        else -> SyncDirection.CONFLICT
    }
}

internal class PocketSync(private val context: Context) {
    val groups = GroupHistory(context)
    private val store = PeerStore(context)
    var devices by mutableStateOf(store.devices())
        private set
    var selected by mutableStateOf(store.selection)
        private set
    private fun reloadDevice() {
        monitor = null
        changeHint = null
        turnPeer = null
        carePeer = null
        preview = null
        pendingId = null
        sentCopy = null
        conflicts = emptySet()
        devices = store.devices()
        selected = store.selection
        address = store.address
        last = store.last
        scopes = store.scopes
        automatic = store.automatic
        needsReview = store.needsReview
    }
    private val discovery = PocketDiscovery(context)
    var discovered by mutableStateOf(JSONArray())
        private set
    var scopes by mutableStateOf(store.scopes)
        private set
    var automatic by mutableStateOf(store.automatic)
        private set
    var last by mutableStateOf(store.last)
        private set
    var conflicts by mutableStateOf(emptySet<String>())
        private set
    private var characterKey: String? = null
    fun characterChanged(entry: CharacterEntry?) {
        characterKey = entry?.key
        conflicts = conflicts.intersect(setOf("model"))
        if (preview?.scope?.optString("kind")?.let { it != "model" } == true) {
            preview = null
            message = "已切换角色，请重新选择要同步的资料"
        }
    }
    var needsReview by mutableStateOf(store.needsReview)
        private set
    var receiving = false
    val automaticReady get() = !receiving && !needsReview && automatic && address.isNotEmpty() && !pending && preview == null
    private var monitor: Pair<PocketPeer, String>? = null
    private var changeHint: JSONObject? = null
    private var carePeer: PocketPeer? = null
    suspend fun settleCare(entry: CharacterEntry, params: JSONObject, read: suspend (JSONObject) -> JSONObject) {
        val peer = carePeer ?: return
        if (!automaticReady || "care" !in scopes) return
        val scope = json("kind" to "care", "characterId" to entry.id, "version" to entry.version)
        val local = read(scope)
        val key = syncHash(scope)
        if (local.has("at") && store.baseline(key) != syncHash(local)) return
        val actionId = java.util.UUID.randomUUID().toString()
        val result = try {
            withContext(Dispatchers.IO) {
                val revision = store.revision(key, syncHash(local)) ?: peer.request("revision", json("scope" to scope), fastConnect = true).getString("revision")
                val body = json("scope" to scope, "action" to params.getString("action"), "actionId" to actionId, "revision" to revision)
                peer.request("care", body, fastConnect = true)
            }
        } catch (_: java.io.IOException) { return }
        catch (failure: CancellationException) { throw failure }
        catch (failure: Exception) { throw CommandRejected(failure.message ?: "养成同步失败") }
        params.put("settled", result.getJSONObject("value")).put("actionId", actionId)
            .put("settledRevision", result.getString("revision"))
    }
    fun rememberCare(entry: CharacterEntry, params: JSONObject) {
        val scope = json("kind" to "care", "characterId" to entry.id, "version" to entry.version)
        store.remember(syncHash(scope), syncHash(params.getJSONObject("settled")), params.getString("settledRevision"))
    }
    private var turnPeer: PocketPeer? = null
    inner class Turn(private val peer: PocketPeer, private val body: JSONObject, val target: JSONObject) {
        private val device = store.selection
        suspend fun finish(data: JSONObject? = null) = withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
            val appended = data != null && runCatching {
                val pair = data.rows("rows").takeLast(2)
                check(pair.size == 2 && pair.first().getString("role") == "user" && pair.last().getString("role") == "assistant")
                body.put("op", "append").put("info", data.getJSONObject("info")).put("rows", JSONArray(pair))
                val result = peer.request("messages", body, fastConnect = true)
                val key = messageBaselineKey(target, body.getString("id"))
                val saved = store.baseline(key)?.let(::JSONObject)
                if (device == store.selection && saved?.optString("remote").orEmpty() == body.getString("revision")) {
                    store.remember(key, messageReceipt(saved, data, result.getString("revision")))
                }
            }.isSuccess
            if (!appended) runCatching {
                body.remove("rows")
                peer.request("messages", body.put("op", "release"), fastConnect = true)
            }
            appended
        }
    }

    suspend fun reserve(entry: CharacterEntry, session: String): Turn? {
        val peer = turnPeer ?: return null
        if (!automaticReady || "messages" !in scopes || session.isBlank()) return null
        val scope = json("kind" to "messages", "characterId" to entry.id, "version" to entry.version)
        val revision = store.baseline(messageBaselineKey(scope, session))?.let { JSONObject(it).optString("remote") }.orEmpty()
        val turnId = java.util.UUID.randomUUID().toString()
        val body = json("scope" to scope, "id" to session, "revision" to revision, "op" to "reserve", "turnId" to turnId)
        return try {
            val result = withContext(Dispatchers.IO) { peer.request("messages", body, fastConnect = true) }
            check(result.optString("turnId") == turnId) { "发送权确认失败，请重新同步" }
            Turn(peer, body, JSONObject(scope.toString()).put("sessionId", session))
        } catch (_: java.io.IOException) { null }
        catch (failure: CancellationException) { throw failure }
        catch (failure: Exception) { throw CommandRejected(failure.message ?: "请先同步会话") }
    }

    val supportsChanges get() = monitor != null
    suspend fun desktopHandlesCare(entry: CharacterEntry): Boolean {
        if (!automaticReady || "messages" !in scopes) return false
        val savedPeer = monitor?.first
        return try {
            withContext(Dispatchers.IO) {
                val peer = savedPeer ?: bestPeer(store.load(), store.endpoints, activeTailnet(context))
                val scope = json("kind" to "messages", "characterId" to entry.id, "version" to entry.version)
                peer.request("messages", json("op" to "care", "scope" to scope), fastConnect = true).optBoolean("handled")
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { false }
    }
    suspend fun awaitChange() {
        val (peer, cursor) = monitor ?: return
        while (true) {
            currentCoroutineContext().ensureActive()
            val start = System.nanoTime()
            val event = peer.changes(cursor)
            currentCoroutineContext().ensureActive()
            if (event.getString("cursor") != cursor) {
                changeHint = event
                return
            }
            if (System.nanoTime() - start < 2_000_000_000L) delay(5_000L)
        }
    }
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

    private suspend fun handshake(peer: PocketPeer, tailnet: TailnetRoute?): JSONObject {
        val local = withContext(Dispatchers.IO) { localAddresses(tailnet) }
        val result = withContext(Dispatchers.IO) { peer.request("hello", json("addresses" to JSONArray(local))) }
        store.route(peer, result.getJSONArray("addresses").strings(), local)
        address = peer.address
        return result
    }

    private suspend fun connect(): Pair<PocketPeer, JSONObject> {
        val previous = withContext(Dispatchers.IO) { store.load() }
        fun nearby() = json("rows" to discovery.devices()).rows("rows").filter { it.optString("fingerprint") == previous.fingerprint }.map { it.getString("address") }
        suspend fun locate(): Pair<PocketPeer, JSONObject> {
            val tailnet = withContext(Dispatchers.IO) { activeTailnet(context) }
            val peer = bestPeer(previous, store.endpoints + nearby(), tailnet)
            return peer to handshake(peer, tailnet)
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

    suspend fun reconcile(
        entry: CharacterEntry?,
        manual: Boolean,
        read: suspend (JSONObject) -> JSONObject,
        apply: suspend (JSONObject, JSONObject, String) -> Unit,
        refresh: suspend () -> Unit,
        onProgress: (subtitle: String, detail: String, percent: Int?, indeterminate: Boolean) -> Unit = { _, _, _, _ -> },
    ) {
        if (needsReview || address.isEmpty() || pending || preview != null || !manual && !automatic) return
        message = ""
        monitor = null
        if (manual) onProgress("正在连接对方设备", "", null, true)
        val (peer, remote) = connect()
        remote.optString("cursor").takeIf { it.isNotBlank() }?.let { monitor = peer to it }
        val shared = scopes.intersect(remote.getJSONArray("scopes").strings().toSet())
        carePeer = peer.takeIf { "care" in shared && remote.optBoolean("automatic") &&
            remote.optJSONArray("capabilities")?.strings()?.contains("careAction") == true }
        turnPeer = peer.takeIf { "messages" in shared && remote.optBoolean("automatic") &&
            remote.optJSONArray("capabilities")?.strings()?.contains("turns") == true }
        val hint = changeHint
        changeHint = null
        val kind = hint?.optString("kind")?.takeIf {
            !manual && entry?.key == characterKey && it in setOf("care", "messages") && it in shared &&
                hint.optString("cursor") == monitor?.second
        }
        val enabled = if (kind == null) shared else setOf(kind)
        conflicts = if (kind == null) emptySet() else conflicts - kind
        if (remote.optBoolean("needsReview")) return report("等待对方设备确认同步范围")
        if (!manual && !remote.getBoolean("automatic")) return report("对方设备已暂停自动同步")
        val notes = mutableListOf<String>()
        val labels = mapOf("model" to "模型", "preferences" to "相处偏好", "worldbook" to "世界书") + profileScopes
        suspend fun attempt(label: String, action: suspend () -> Unit) {
            try { action() } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: java.io.IOException) { throw failure }
            catch (failure: Exception) { notes.add("$label：" + (failure.message?.takeIf { it.firstOrNull()?.code in 0x4e00..0x9fff }?.take(80) ?: "等待重试")) }
        }
        val activeSteps = buildList {
            if (entry != null && "messages" in enabled) add("messages")
            for (kind in labels.keys) if (kind in enabled && (kind == "model" || entry != null)) add(kind)
            if (enabled.any { it in setOf("characters", "collections") }) add("resources")
            if ("groups" in enabled) add("groups")
        }
        val totalSteps = activeSteps.size.coerceAtLeast(1)
        var doneSteps = 0
        fun reportStep(label: String) {
            if (manual) onProgress("正在同步", label, ((doneSteps * 100) / totalSteps).coerceIn(5, 95), false)
        }
        if (entry != null && "messages" in enabled) {
            reportStep("对话记录")
            attempt("对话记录") {
                val scope = json("kind" to "messages", "characterId" to entry.id, "version" to entry.version)
                syncMessages(peer, scope, read, apply, store::baseline) { key, value -> store.remember(key, value) }
            }
            doneSteps++
        }
        for ((kind, label) in labels) {
            if (kind !in enabled || kind != "model" && entry == null) continue
            reportStep(label)
            attempt(label) {
                val scope = json("kind" to kind)
                if (kind != "model") scope.put("characterId", entry!!.id).put("version", entry.version)
                val key = syncHash(scope)
                val request = json("scope" to scope)
                val local = read(scope)
                val localHash = syncHash(local)
                if (!manual) store.revision(key, localHash)?.let { request.put("knownRevision", it) }
                val result = withContext(Dispatchers.IO) { peer.request("read", request) }
                if (result.optBoolean("unchanged")) return@attempt
                val revision = result.getString("revision")
                val value = result.getJSONObject("value")
                syncSummary(scope, local, value)
                val direction = syncDirection(kind, local, value, store.baseline(key))
                when (direction) {
                    SyncDirection.SAME -> store.remember(key, localHash, revision)
                    SyncDirection.CONFLICT -> if (kind == "model" || entry?.key == characterKey) {
                        conflicts = conflicts + kind
                        notes.add("$label：手机和对方设备都改过，请选择保留哪一份")
                    }
                    SyncDirection.PULL -> {
                        apply(scope, value, localHash)
                        store.remember(key, syncHash(value), revision)
                    }
                    SyncDirection.PUSH -> {
                        check(syncHash(read(scope)) == localHash) { "手机内容刚刚更新，稍后再同步" }
                        withContext(Dispatchers.IO) {
                            peer.request("apply", request.put("value", local).put("revision", revision))
                        }
                        store.remember(key, localHash)
                    }
                }
            }
            doneSteps++
        }

        val resources = enabled.intersect(setOf("characters", "collections"))
        if (resources.isNotEmpty()) {
            reportStep("检查资源包")
            attempt("资源包") {
                try {
                    val count = syncResources(context, peer, resources, store, manual) { detail, pct ->
                        onProgress("资源包同步", detail, pct, false)
                    }
                    if (count > 0) { refresh(); notes.add("新增 $count 个资源包") }
                } catch (failure: Exception) { currentCoroutineContext().ensureActive(); refresh(); throw failure }
            }
            doneSteps++
        }
        if ("groups" in enabled) {
            reportStep("多人文字记录")
            attempt("多人文字记录") { groups.sync(peer) }
            doneSteps++
        }
        report(notes.joinToString("\n").ifBlank {
            when {
                enabled.none { it != "credentials" } -> "请在两台设备上选中相同的同步内容"
                entry == null && enabled.any { it in profileScopes || it == "preferences" || it == "worldbook" || it == "messages" } -> "已检查，启动角色后会同步它的资料"
                else -> "同步完成"
            }
        })
    }
    private data class Preview(val scope: JSONObject, val value: JSONObject, val localRevision: String,
                               val remoteRevision: String, val summary: String)
    private var preview by mutableStateOf<Preview?>(null)
    private var pendingId by mutableStateOf<String?>(null)
    private data class SentCopy(val scope: JSONObject, val hash: String)
    private var sentCopy: SentCopy? = null
    val summary get() = preview?.summary.orEmpty()
    val pending get() = pendingId != null
    var address by mutableStateOf(store.address)
        private set
    var message by mutableStateOf("")
        private set

    private suspend fun exchange(endpoint: String, request: (PocketPeer) -> JSONObject): JSONObject {
        val tailnet = withContext(Dispatchers.IO) { activeTailnet(context) }
        val stored = withContext(Dispatchers.IO) { store.load() }
        val primary = withContext(Dispatchers.IO) { stored.at(endpoint, tailnet) }
        return try {
            val result = withContext(Dispatchers.IO) { request(primary) }
            if (endpoint != store.address) withContext(Dispatchers.IO) { store.route(primary, store.endpoints, emptyList()) }
            address = endpoint
            result
        } catch (first: java.io.IOException) {
            if (first is SSLException) throw first
            val fallback = bestPeer(stored, store.endpoints, tailnet)
            val result = withContext(Dispatchers.IO) { request(fallback) }
            withContext(Dispatchers.IO) { store.route(fallback, store.endpoints, emptyList()) }
            address = fallback.address
            result
        }
    }

    suspend fun run(method: String, params: JSONObject, entry: CharacterEntry?,
                    read: suspend (JSONObject) -> JSONObject, write: suspend (JSONObject, JSONObject) -> Unit) {
        message = ""
        try {
            check(!needsReview || method == "sync.options" || method == "sync.forget") { "请先确认同步范围" }
            when (method) {
                "sync.select" -> {
                    check(!pending && preview == null)
                    withContext(Dispatchers.IO) { store.activate(params.getString("id")) }
                    reloadDevice()
                    message = "已切换至 $address"
                }
                "sync.pair" -> {
                    check(!pending && preview == null)
                    val invite = if (params.has("pin")) PocketPeer.discovered(params.getString("address"), params.getString("fingerprint"), params.getString("pin"))
                        else PocketPeer.parse(params.getString("invite"))
                    check(!store.contains(invite.fingerprint)) { "此设备已配对，请从列表选择" }
                    val tailnet = withContext(Dispatchers.IO) { activeTailnet(context) }
                    val local = withContext(Dispatchers.IO) { localAddresses(tailnet) }
                    val paired = withContext(Dispatchers.IO) {
                        invite.pair(tailnet, local).also { peer ->
                            store.save(peer)
                            store.route(peer, invite.endpoints + peer.advertised, local)
                        }
                    }
                    reloadDevice()
                    message = "已连接对方设备"
                    try { handshake(paired, tailnet) } catch (_: java.io.IOException) { message = "已配对，稍后可同步更新对方设备地址" }
                }
                "sync.endpoint" -> {
                    val tailnet = withContext(Dispatchers.IO) { activeTailnet(context) }
                    val peer = withContext(Dispatchers.IO) { store.load().at(params.getString("address"), tailnet) }
                    handshake(peer, tailnet)
                    message = "已验证配对设备，连接地址已更新"
                }
                "sync.options" -> {
                    val selected = params.getJSONArray("scopes").strings().toSet()
                    val enabled = params.getBoolean("automatic")
                    withContext(Dispatchers.IO) { store.options(selected, enabled) }
                    scopes = selected
                    conflicts = conflicts.intersect(scopes)
                    automatic = enabled
                    needsReview = false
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
                    reloadDevice()
                    message = "已清除本机配对，请在对方设备上解除配对以撤销授权和待处理的写入"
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
                    if (state == "applied") sentCopy?.let { copy ->
                        store.remember(syncHash(copy.scope), copy.hash)
                        conflicts = conflicts - copy.scope.getString("kind")
                    }
                    if (state != "pending") {
                        pendingId = null
                        sentCopy = null
                    }
                    message = when (state) {
                        "pending" -> "请在对方设备上确认接收"
                        "applied" -> "对方设备已接收"
                        "rejected" -> "本次发送已取消或被拒绝"
                        else -> "对方设备同步会话已结束，请核对对方设备上的数据"
                    }
                }
                "sync.apply" -> {
                    val selected = checkNotNull(preview) { "请先查看对方设备上的内容" }
                    val local = read(selected.scope)
                    val remote = exchange(address) { it.request("revision", json("scope" to selected.scope)) }
                    if (syncHash(local) != selected.localRevision || remote.getString("revision") != selected.remoteRevision) {
                        preview = null
                        error("预览后内容又有变化，请重新查看再确认")
                    }
                    write(selected.scope, selected.value)
                    store.remember(syncHash(selected.scope), syncHash(selected.value), selected.remoteRevision)
                    conflicts = conflicts - selected.scope.getString("kind")
                    preview = null
                    message = "已接收对方设备上的设置"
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
                        val result = exchange(endpoint) { it.request("read", request) }
                        val incoming = result.getJSONObject("value")
                        val title = if (kind == "model") "模型设置" else "${entry?.name} · ${profileScopes[kind] ?: if (kind == "worldbook") "个人世界书" else "相处偏好"}"
                        preview = Preview(scope, incoming, syncHash(local), result.getString("revision"),
                            "$title\n${syncSummary(scope, local, incoming)}")
                    } else {
                        val result = exchange(endpoint) { peer ->
                            val revision = peer.request("revision", request).getString("revision")
                            peer.request("push", request.put("revision", revision).put("value", local))
                        }
                        pendingId = result.getString("id")
                        sentCopy = SentCopy(scope, syncHash(local))
                        message = "已发送，请在对方设备上确认接收"
                    }
                }
                else -> error("未知同步操作")
            }
        } catch (_: SSLException) {
            error("无法验证对方设备身份，请核对设备、系统时间和配对记录")
        } catch (_: SocketTimeoutException) {
            error("连接超时，请检查对方设备同步状态与防火墙")
        } catch (_: java.io.IOException) {
            error("设备通信中断，请检查局域网或 Tailscale 连接，并在对方设备上开启同步")
        }
    }
}
