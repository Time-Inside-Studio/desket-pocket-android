package com.time_inside.desket_pocket

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.net.URI
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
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

private fun fields(value: JSONObject) = buildMap<String, Any> {
    for (key in value.keys()) {
        if (key == "rows" || key == "entries") {
            val rows = value.getJSONArray(key)
            for (index in 0 until rows.length()) {
                val row = rows.getJSONObject(index)
                val id = row.getString("id")
                require(id.isNotEmpty() && put(":" + id, row) == null)
            }
        } else put(key, value.get(key))
    }
}

private fun fieldHash(value: Any) = canonical(value).toByteArray().sha256()
internal fun fieldHashes(value: JSONObject) = JSONObject(fields(value).mapValues { fieldHash(it.value) })

private fun itemTime(value: Any?): Long {
    val obj = value as? JSONObject ?: return 0L
    for (key in listOf("updatedAt", "updated_at", "at", "time", "createdAt", "created_at")) {
        val raw = obj.opt(key) ?: continue
        if (raw is Number && raw.toLong() > 0L) return raw.toLong()
        if (raw is String && raw.isNotBlank()) {
            val parsed = runCatching { java.time.Instant.parse(raw).toEpochMilli() }.getOrNull()
            if (parsed != null && parsed > 0L) return parsed
        }
    }
    return 0L
}

private fun pickWinner(left: Any, right: Any, leftTime: Long = 0L, rightTime: Long = 0L): Any {
    val lt = itemTime(left).takeIf { it > 0L } ?: leftTime
    val rt = itemTime(right).takeIf { it > 0L } ?: rightTime
    if (lt != rt) return if (lt > rt) left else right
    return if (fieldHash(left) >= fieldHash(right)) left else right
}

internal fun mergeSnapshot(
    kind: String,
    local: JSONObject,
    remote: JSONObject,
    previous: JSONObject?,
    initial: Boolean,
    localTime: Long = 0L,
    remoteTime: Long = 0L,
): JSONObject? {
    if (kind == "care") {
        val nowCap = System.currentTimeMillis() + 300_000
        val a = local.optLong("at").takeIf { it in 1..nowCap } ?: 0L
        val b = remote.optLong("at").takeIf { it in 1..nowCap } ?: 0L
        if (a != b) return if (a > b) local else remote
        return if (syncHash(local) >= syncHash(remote)) local else remote
    }
    if (kind == "model") {
        fun blank(v: JSONObject) = v.optString("baseUrl").isEmpty() && v.optString("model").isEmpty() &&
            v.optString("memoryModel").isEmpty() && !v.optBoolean("enabled")
        if (blank(local)) return remote
        if (blank(remote)) return local
        val lBase = local.optString("baseUrl").trimEnd('/')
        val rBase = remote.optString("baseUrl").trimEnd('/')
        if (lBase != rBase) {
            val baseHash = previous?.optString("baseUrl").orEmpty()
            if (baseHash.isNotEmpty() && fieldHash(local.optString("baseUrl")) == baseHash) return remote
            if (baseHash.isNotEmpty() && fieldHash(remote.optString("baseUrl")) == baseHash) return local
            return pickWinner(local, remote, localTime, remoteTime) as JSONObject
        }
        val result = JSONObject().put("baseUrl", local.optString("baseUrl").ifEmpty { remote.optString("baseUrl") })
        for (key in listOf("model", "memoryModel", "enabled")) {
            val a = local.opt(key)
            val b = remote.opt(key)
            val ah = a?.let(::fieldHash)
            val bh = b?.let(::fieldHash)
            val base = previous?.opt(key)
            val next = when {
                ah == bh -> a
                previous != null && ah == base -> b
                previous != null && bh == base -> a
                initial && (a == "" || a == false) -> b
                initial && (b == "" || b == false) -> a
                a != null && b != null -> pickWinner(a, b, localTime, remoteTime)
                else -> a ?: b
            }
            if (next != null) result.put(key, next)
        }
        if (result.optBoolean("enabled") && (result.optString("baseUrl").isBlank() || result.optString("model").isBlank())) {
            result.put("enabled", false)
        }
        return result
    }
    if (kind !in setOf("preferences", "wardrobe", "events", "memories", "summaries", "worldbook")) return null
    val left = fields(local)
    val right = fields(remote)
    val result = JSONObject()
    val rows = mutableListOf<JSONObject>()
    for (key in left.keys + right.keys) {
        val a = left[key]
        val b = right[key]
        val ah = a?.let(::fieldHash)
        val bh = b?.let(::fieldHash)
        val base = previous?.opt(key)
        val next = when {
            ah == bh -> a
            previous != null && ah == base -> b
            previous != null && bh == base -> a
            key.startsWith(":") -> when {
                a == null || b == null -> a ?: b
                else -> pickWinner(a, b, localTime, remoteTime)
            }
            initial && kind == "preferences" && a == "" -> b
            initial && kind == "preferences" && b == "" -> a
            a == null || b == null -> a ?: b
            else -> pickWinner(a, b, localTime, remoteTime)
        } ?: continue
        if (key.startsWith(":")) rows.add(next as JSONObject) else result.put(key, next)
    }
    val limit = if (kind == "events") 200 else 1000
    val trimmed = if (rows.size > limit) rows.sortedByDescending { itemTime(it) }.take(limit) else rows
    if (local.has("rows")) result.put("rows", JSONArray(trimmed.sortedBy { it.getString("id") }))
    if (local.has("entries")) {
        val order = buildMap<String, Int> {
            var idx = 0
            for (src in listOf(local, remote)) {
                val arr = src.optJSONArray("entries") ?: continue
                for (i in 0 until arr.length()) {
                    val id = arr.getJSONObject(i).optString("id")
                    if (id.isNotEmpty() && !containsKey(id)) put(id, idx++)
                }
            }
        }
        result.put("entries", JSONArray(trimmed.sortedBy { order[it.optString("id")] ?: 0 }))
    }
    return result
}

internal enum class SyncDirection { SAME, PULL, PUSH, CONFLICT }

internal fun syncDirection(kind: String, local: JSONObject, remote: JSONObject, baseline: String?): SyncDirection {
    fun blank(value: JSONObject) = when (kind) {
        "preferences" -> listOf("address", "relationship", "catchphrase", "notes").all { value.getString(it).isEmpty() }
        "memories", "events", "summaries" -> value.getJSONArray("rows").length() == 0
        "worldbook" -> value.getJSONArray("entries").length() == 0 && value.getBoolean("enabled") && value.getInt("budget") == 2400
        "model" -> value.getString("baseUrl").isEmpty() && value.getString("model").isEmpty() && value.getString("memoryModel").isEmpty() && !value.getBoolean("enabled")
        else -> false
    }
    if (kind == "model") {
        fun normalized(v: JSONObject) = JSONObject(v.toString()).put("baseUrl", v.getString("baseUrl").trimEnd('/'))
        if (syncHash(normalized(local)) == syncHash(normalized(remote))) return SyncDirection.SAME
    }
    if (kind == "care" && !local.has("at") && !remote.has("at")) return SyncDirection.SAME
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

internal val scopeSections = linkedMapOf(
    "角色与集合" to listOf("characters", "collections"),
    "相处与养成" to listOf("preferences", "wardrobe", "care", "events"),
    "聊天与记忆" to listOf("messages", "groups", "summaries", "memories", "worldbook"),
    "模型与服务" to listOf("model", "credentials"),
)
internal val allSyncScopes = scopeSections.values.flatten().toSet()
internal fun sharedSyncScopes(previous: List<Set<String>>) = previous.fold(allSyncScopes) { a, b -> a.intersect(b) }

internal class PocketSync(private val context: Context, private val store: PeerStore = PeerStore(context),
                          val groups: GroupHistory = GroupHistory(context)) {
    private val group = PocketGroup(context)
    val groupId get() = group.id
    val hasUnlinkedPeers get() = group.hasUnlinkedPeers(store)
    suspend fun connectMesh(onError: ((Exception) -> Unit)? = null): Boolean {
        if (!automatic || needsReview || group.id.isEmpty()) return false
        val added = withContext(Dispatchers.IO) { group.connect(store, activeTailnet(context), onError) }
        if (added) {
            val live = store.devices()
            if (live.isNotEmpty() && live.none { it.id == store.selection }) store.activate(live.first().id)
            if (store.selection != selected || address.isEmpty()) reloadDevice() else devices = live
        }
        return added
    }
    private val members = mutableMapOf<String, PocketSync>()
    private var lastFailedAt = 0L
    fun detail(id: String): String {
        val member = if (id == selected) this else members[id] ?: return ""
        return when {
            member.wsConnected -> "实时在线"
            member.monitor != null -> "已连接"
            else -> ""
        }
    }
    fun memberOnline(id: String): Boolean {
        val member = if (id == selected) this else members[id] ?: return false
        return member.wsConnected || member.monitor != null
    }
    fun memberRealtime(id: String): Boolean {
        val member = if (id == selected) this else members[id] ?: return false
        return member.wsConnected
    }
    fun memberPlatform(id: String): String {
        val member = if (id == selected) this else members[id] ?: return ""
        return member.remotePlatform
    }
    val onlineCount get() = devices.count { memberOnline(it.id) }
    val realtimeCount get() = devices.count { memberRealtime(it.id) }
    var wsConnected by mutableStateOf(false)
        private set
    private var remotePlatform by mutableStateOf("")
    private var supportsWs = false
    private var liveSocket: PocketPeer.RealtimeSocket? = null
    private var watchJob: kotlinx.coroutines.Job? = null
    private var watchedAddress = ""
    fun stopWatching() {
        for (member in listOf(this) + members.values) {
            member.watchJob?.cancel()
            member.watchJob = null
            member.liveSocket?.close()
            member.liveSocket = null
            member.wsConnected = false
            member.watchedAddress = ""
        }
    }
    fun ensureWatching(
        scope: kotlinx.coroutines.CoroutineScope,
        onRemoteChange: () -> Unit,
        onDisconnect: () -> Unit,
    ) {
        for (member in listOf(this) + members.values) {
            val pair = member.monitor ?: continue
            val (peer, cursor) = pair
            if (member.supportsWs) {
                // Keep an already healthy live WebSocket open across syncs instead of tearing it down.
                if (member.wsConnected && member.liveSocket != null && member.watchJob?.isActive == true && member.watchedAddress == peer.address) {
                    continue
                }
                member.watchJob?.cancel()
                member.liveSocket?.close()
                member.liveSocket = null
                member.wsConnected = false
                member.watchedAddress = peer.address
                member.watchJob = scope.launch {
                    try {
                        peer.watchSocket(
                            onOpen = { sock ->
                                scope.launch {
                                    member.liveSocket = sock
                                    member.wsConnected = true
                                }
                            },
                            onEvent = { event ->
                                if (event.optString("type") == "change") {
                                    scope.launch {
                                        member.changeHint = event
                                        onRemoteChange()
                                    }
                                }
                            },
                            onClose = {
                                scope.launch {
                                    member.liveSocket = null
                                    member.wsConnected = false
                                }
                            },
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Handled below after cleanup
                    } finally {
                        member.liveSocket = null
                        member.wsConnected = false
                        member.watchedAddress = ""
                    }
                    if (currentCoroutineContext()[kotlinx.coroutines.Job]?.isCancelled != true) {
                        member.monitor = null
                        onDisconnect()
                    }
                }
            } else {
                if (member.watchJob?.isActive == true) continue
                member.watchJob = scope.launch {
                    try {
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val start = System.nanoTime()
                            val cur = member.monitor?.second ?: cursor
                            val event = peer.changes(cur)
                            currentCoroutineContext().ensureActive()
                            val next = event.optString("cursor")
                            if (next.isNotEmpty() && next != cur) {
                                member.changeHint = event
                                member.monitor = peer to next
                                onRemoteChange()
                            } else if (System.nanoTime() - start < 2_000_000_000L) {
                                delay(5_000L)
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        member.monitor = null
                        onDisconnect()
                    }
                }
            }
        }
    }
    fun notifyLiveChange(scope: kotlinx.coroutines.CoroutineScope, kind: String? = null) {
        val body = if (kind != null) json("type" to "change", "kind" to kind) else json("type" to "change")
        val sockets = (listOf(this) + members.values).mapNotNull { it.liveSocket }
        if (sockets.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            for (sock in sockets) {
                runCatching { sock.sendJson(body) }
            }
        }
    }
    var devices by mutableStateOf(store.devices())
        private set
    var selected by mutableStateOf(store.selection)
        private set
    private fun reloadDevice() {
        stopWatching()
        members.clear()
        supportsWs = false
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
    val automaticReady get() = scopes.isNotEmpty() && !needsReview && automatic && address.isNotEmpty() && !pending && preview == null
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

    val supportsChanges get() = monitor != null || members.values.any { it.monitor != null }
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
    suspend fun awaitChange() = coroutineScope {
        val active = (listOf(this@PocketSync) + members.values).filter { it.monitor != null }
        if (active.isEmpty()) return@coroutineScope
        val changed = CompletableDeferred<Unit>()
        var remaining = active.size
        val watchers = active.map { member -> launch {
            try {
                member.watchMember()
                changed.complete(Unit)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                member.monitor = null
                if (--remaining == 0) changed.completeExceptionally(failure)
            }
        } }
        try { changed.await() } finally { watchers.forEach { it.cancel() } }
    }
    private suspend fun watchMember() {
        val (peer, cursor) = monitor ?: return
        if (supportsWs) {
            val trigger = CompletableDeferred<Unit>()
            try {
                peer.watchSocket(
                    onOpen = { sock ->
                        liveSocket = sock
                        wsConnected = true
                    },
                    onEvent = { event ->
                        if (event.optString("type") == "change") {
                            changeHint = event
                            trigger.complete(Unit)
                            liveSocket?.close()
                        }
                    },
                    onClose = {
                        liveSocket = null
                        wsConnected = false
                        if (!trigger.isCompleted) trigger.completeExceptionally(java.io.IOException("实时连接已断开"))
                    },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!trigger.isCompleted) throw failure
            }
            if (trigger.isCompleted) return
        }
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
            if (group.id.isNotEmpty()) return
        }
    }
    fun report(text: String) {
        last = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date()) + " · " + text
        store.report(last)
    }

    private suspend fun handshake(peer: PocketPeer, tailnet: TailnetRoute?): JSONObject {
        val local = withContext(Dispatchers.IO) { localAddresses(tailnet) }
        check(!group.removed(peer.fingerprint)) { "设备已移出组" }
        val result = withContext(Dispatchers.IO) { peer.request("hello", json("platform" to "Android", "addresses" to JSONArray(local), "mesh" to group.packet())) }
        if (automatic && result.optBoolean("automatic")) group.receive(result.optJSONObject("mesh"), peer.fingerprint, established = true)
        store.route(peer, result.getJSONArray("addresses").strings(), local)
        address = peer.address
        return result
    }

    private suspend fun connect(): Pair<PocketPeer, JSONObject> {
        val previous = withContext(Dispatchers.IO) { store.load() }
        check(!group.removed(previous.fingerprint)) { "设备已移出组" }
        fun nearby() = json("rows" to discovery.devices()).rows("rows").filter { it.optString("fingerprint") == previous.fingerprint }.map { it.getString("address") }
        suspend fun locate(extra: List<String> = emptyList()): Pair<PocketPeer, JSONObject> {
            val tailnet = withContext(Dispatchers.IO) { activeTailnet(context) }
            val candidates = store.endpoints + group.nearby(previous.fingerprint) + group.routes(previous.fingerprint) + nearby() + extra
            val peer = bestPeer(previous, candidates, tailnet)
            return peer to handshake(peer, tailnet)
        }
        return try { locate() } catch (failure: java.io.IOException) {
            if (group.id.isNotEmpty()) {
                val discovered = withContext(Dispatchers.IO) { group.discoverPin(previous.fingerprint, timeoutMs = 1500L) }
                if (discovered.isNotEmpty()) return locate(discovered)
                throw failure
            }
            try {
                discovery.start()
                delay(5500)
                locate()
            } finally {
                discovery.stop()
            }
        }
    }

    // Pin each exchange to its member. Only manual actions use the selected device.
    suspend fun reconcile(
        entry: CharacterEntry?, manual: Boolean,
        read: suspend (JSONObject) -> JSONObject,
        apply: suspend (JSONObject, JSONObject, String) -> Unit,
        refresh: suspend () -> Unit,
        onChange: () -> Unit,
        onProgress: (String, String, Int?, Boolean) -> Unit,
        onMeshError: ((Exception) -> Unit)? = null,
    ) {
        if (needsReview || pending || preview != null || scopes.isEmpty() || !manual && !automatic) return
        var failure: Exception? = null
        if (automatic && group.id.isNotEmpty()) {
            if (devices.isEmpty()) withContext(Dispatchers.IO) { group.connect(store, activeTailnet(context), onMeshError) }
            val live = store.devices()
            if (live.isNotEmpty() && live.none { it.id == store.selection }) store.activate(live.first().id)
            if (store.selection != selected) reloadDevice()
            devices = live
            members.keys.retainAll(devices.map { it.id }.toSet())
        }
        val ordered = devices.sortedWith(compareByDescending<TrustedPeer> { memberOnline(it.id) }.thenByDescending { it.id == selected })
        val now = android.os.SystemClock.elapsedRealtime()
        val hasOnlinePeer = ordered.any { memberOnline(it.id) }
        for (device in ordered) {
            val member = if (device.id == selected) this else members.getOrPut(device.id) {
                PocketSync(context, PeerStore(context, device.id), groups)
            }
            if (!manual && hasOnlinePeer && !memberOnline(device.id) && member.lastFailedAt > 0L && now - member.lastFailedAt < 15_000L) {
                continue
            }
            if (member.characterKey != entry?.key) member.characterChanged(entry)
            try {
                member.reconcileMember(entry, manual, read, apply, refresh, onChange, onProgress)
                member.lastFailedAt = 0L
            }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                member.monitor = null
                member.wsConnected = false
                member.lastFailedAt = android.os.SystemClock.elapsedRealtime()
                failure = error
            }
        }
        if (automatic && group.id.isNotEmpty() && withContext(Dispatchers.IO) { group.connect(store, activeTailnet(context), onMeshError) }) {
            val live = store.devices()
            if (live.isNotEmpty() && live.none { it.id == store.selection }) store.activate(live.first().id)
            if (store.selection != selected || address.isEmpty()) reloadDevice() else devices = live
            onChange()
        }
        devices = store.devices()
        members.keys.retainAll(devices.map { it.id }.toSet())
        if (group.removed(selected)) {
            monitor = null
            wsConnected = false
            turnPeer = null
            carePeer = null
            if (devices.isNotEmpty()) { store.activate(devices.first().id); reloadDevice() }
            else address = ""
        }
        if (!supportsChanges) failure?.let { throw it }
    }

    private suspend fun reconcileMember(
        entry: CharacterEntry?,
        manual: Boolean,
        read: suspend (JSONObject) -> JSONObject,
        apply: suspend (JSONObject, JSONObject, String) -> Unit,
        refresh: suspend () -> Unit,
        onChange: () -> Unit,
        onProgress: (subtitle: String, detail: String, percent: Int?, indeterminate: Boolean) -> Unit = { _, _, _, _ -> },
    ) {
        if (needsReview || address.isEmpty() || pending || preview != null || !manual && !automatic) return
        message = ""
        if (manual) onProgress("正在连接对方设备", "", null, true)
        val (peer, remote) = connect()
        remote.optString("cursor").takeIf { it.isNotBlank() }?.let { monitor = peer to it }
        remotePlatform = remote.optString("platform").takeIf { it in setOf("PC", "Android", "iOS") }.orEmpty()
        supportsWs = remote.optJSONArray("capabilities")?.strings()?.contains("ws") == true
        val shared = scopes.intersect(remote.getJSONArray("scopes").strings().toSet()).toMutableSet()
        val current = remote.optJSONObject("activeCharacter")
        if (remote.optString("platform") in setOf("Android", "iOS") &&
            (entry == null || current?.optString("id") != entry.id || current.optString("version") != entry.version)) {
            shared.removeAll(profileScopes.keys + setOf("preferences", "worldbook", "messages"))
        }
        carePeer = peer.takeIf { "care" in shared && remote.optBoolean("automatic") &&
            remote.optJSONArray("capabilities")?.strings()?.contains("careAction") == true }
        turnPeer = peer.takeIf { "messages" in shared && remote.optBoolean("automatic") &&
            remote.optJSONArray("capabilities")?.strings()?.contains("turns") == true }
        val hint = changeHint
        changeHint = null
        val kind = hint?.optString("kind")?.takeIf {
            !manual && entry?.key == characterKey && it in setOf("care", "messages", "wardrobe") && it in shared &&
                (hint.optString("cursor").isEmpty() || hint.optString("cursor") == monitor?.second)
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
                    SyncDirection.SAME -> store.remember(key, localHash, revision, local)
                    SyncDirection.CONFLICT -> if (kind == "model" || entry?.key == characterKey) {
                        val merged = mergeSnapshot(kind, local, value, store.fields(key), store.baseline(key) == null,
                            remoteTime = result.optLong("updatedAt"))
                        if (merged == null || !remote.optBoolean("automatic")) {
                            notes.add("$label：对方设备未开启自动同步，稍后再试")
                        } else {
                            val hash = syncHash(merged)
                            check(syncHash(read(scope)) == localHash) { "手机内容刚刚更新，稍后再同步" }
                            val unchanged = hash == syncHash(value)
                            if (!unchanged) withContext(Dispatchers.IO) {
                                val response = peer.request("apply", json("scope" to scope, "value" to merged, "revision" to revision))
                                check(response.optString("state") == "applied") { "对方未完成合并" }
                            }
                            if (hash != localHash) apply(scope, merged, localHash)
                            store.remember(key, hash, revision.takeIf { unchanged }, merged)
                        }
                    }
                    SyncDirection.PULL -> {
                        apply(scope, value, localHash)
                        store.remember(key, syncHash(value), revision, value)
                    }
                    SyncDirection.PUSH -> {
                        check(syncHash(read(scope)) == localHash) { "手机内容刚刚更新，稍后再同步" }
                        withContext(Dispatchers.IO) {
                            peer.request("apply", request.put("value", local).put("revision", revision))
                        }
                        store.remember(key, localHash, value = local)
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
            attempt("多人文字记录") { if (groups.sync(peer)) onChange() }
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
                    check(!store.contains(invite.fingerprint)) { "此设备已在设备组中" }
                    val tailnet = withContext(Dispatchers.IO) { activeTailnet(context) }
                    val local = withContext(Dispatchers.IO) { localAddresses(tailnet) }
                    val paired = withContext(Dispatchers.IO) {
                        group.keys()
                        val direct = invite.endpoints.filterNot { it.startsWith("0.0.0.0:") }
                        val peer = if (direct.isNotEmpty()) {
                            runCatching { invite.pair(tailnet, local, group) }.getOrElse { firstErr ->
                                val discovered = group.discoverPin(invite.fingerprint)
                                if (discovered.isNotEmpty()) invite.pair(tailnet, local, group, discovered)
                                else throw firstErr
                            }
                        } else {
                            val discovered = group.discoverPin(invite.fingerprint)
                            invite.pair(tailnet, local, group, discovered)
                        }
                        store.save(peer)
                        store.route(peer, direct + peer.advertised, local)
                        peer
                    }
                    reloadDevice()
                    message = "已加入设备组"
                    try { handshake(paired, tailnet) } catch (_: java.io.IOException) { message = "已加入设备组，稍后更新连接地址" }
                }
                "sync.endpoint" -> {
                    val tailnet = withContext(Dispatchers.IO) { activeTailnet(context) }
                    val peer = withContext(Dispatchers.IO) { store.load().at(params.getString("address"), tailnet) }
                    handshake(peer, tailnet)
                    message = "已验证组内设备，连接地址已更新"
                }
                "sync.options" -> {
                    val selected = params.getJSONArray("scopes").strings().toSet()
                    val enabled = params.getBoolean("automatic")
                    withContext(Dispatchers.IO) { store.options(selected, enabled, params.optBoolean("confirm")) }
                    stopWatching()
                    members.clear()
                    monitor = null
                    changeHint = null
                    turnPeer = null
                    carePeer = null
                    scopes = store.scopes
                    conflicts = conflicts.intersect(scopes)
                    automatic = enabled
                    needsReview = store.needsReview
                    preview = null
                    message = ""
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
                    val targetId = params.optString("id").takeIf { it.isNotBlank() }
                    withContext(Dispatchers.IO) {
                        if (targetId != null && targetId != store.selection) {
                            store.activate(targetId)
                        }
                        group.forget(store.load().fingerprint)
                        store.forget()
                        group.resetIfEmpty()
                    }
                    reloadDevice()
                    message = "设备已从组中移除"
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
                    store.remember(syncHash(selected.scope), syncHash(selected.value), selected.remoteRevision, selected.value)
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
