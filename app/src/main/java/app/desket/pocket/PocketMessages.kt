package app.desket.pocket

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal fun messageBaselineKey(scope: JSONObject, id: String): String =
    "messages.v2." + JSONArray(listOf(scope.getString("characterId"), scope.getString("version"), id))

internal fun messageReceipt(previous: JSONObject?, data: JSONObject, remote: String): String {
    val known = previous?.optJSONArray("ids")?.strings()?.toMutableSet() ?: mutableSetOf()
    val ids = data.rows("rows").map { it.getString("id") }
    known.addAll(ids.takeLast(2))
    val shared = ids.filter { it in known }
    val local = if (ids.size == shared.size) data.getString("revision") else ""
    return json("local" to local, "remote" to remote, "ids" to JSONArray(shared)).toString()
}

internal suspend fun syncMessages(
    peer: PocketPeer,
    scope: JSONObject,
    read: suspend (JSONObject) -> JSONObject,
    apply: suspend (JSONObject, JSONObject, String) -> Unit,
    load: (String) -> String?,
    save: (String, String) -> Unit,
) = withContext(Dispatchers.IO) {
    fun index(data: JSONObject) = data.rows("sessions").associate { it.getString("id") to it.getString("revision") }
    val phone = index(read(scope))
    val desktop = index(peer.request("messages", json("scope" to scope, "op" to "index")))
    suspend fun reconcile(id: String) {
        currentCoroutineContext().ensureActive()
        val key = messageBaselineKey(scope, id)
        val previous = load(key)?.let(::JSONObject)
        var remote = desktop[id].orEmpty()
        if (previous != null) {
            if (id !in phone || id !in desktop) return
            if (previous.getString("local") == phone[id] && previous.getString("remote") == remote) return
        }
        val target = JSONObject(scope.toString()).put("sessionId", id)
        val local = read(target)
        val expected = local.getString("revision")
        check(expected == phone[id].orEmpty()) { "手机对话刚刚更新，请稍后同步" }
        val rows = local.rows("rows")
        val localIds = rows.map { it.getString("id") }
        val shared = previous?.getJSONArray("ids")?.strings()?.toSet().orEmpty()
        val additions = rows.filter { it.getString("id") !in shared }
        fun request(op: String, body: JSONObject) = peer.request("messages", body.put("scope", scope)
            .put("op", op).put("id", id).put("revision", remote))
        var start = 0
        while (start < additions.size) {
            currentCoroutineContext().ensureActive()
            var end = minOf(start + 20, additions.size)
            val last = additions[end - 1]
            if (end < additions.size && last.optString("role") == "user" && !last.has("turnId")) end--
            val batch = additions.subList(start, end)
            start = end
            val response = request("append", json("info" to local.getJSONObject("info"), "rows" to JSONArray(batch)))
            remote = response.getString("revision")
        }
        if (remote.isEmpty()) return
        val received = JSONArray()
        var offset = 0
        var page: JSONObject
        do {
            currentCoroutineContext().ensureActive()
            page = request("read", json("known" to JSONArray(localIds), "offset" to offset, "multiReply" to true))
            check(page.getString("revision") == remote)
            for (row in page.rows("rows")) received.put(row)
            if (page.isNull("next")) break
            val next = page.getInt("next")
            check(next in (offset + 1)..499)
            offset = next
        } while (true)
        val ordered = page.getJSONArray("ids").strings()
        val retained = (localIds.filter { it !in ordered } + ordered).takeLast(500)
        var revision = expected
        if (retained != localIds) {
            val value = json("info" to page.getJSONObject("info"), "ids" to JSONArray(ordered), "rows" to received, "expected" to expected)
            apply(target, value, expected)
            val count = expected.substringBefore(':').toLongOrNull() ?: 0L
            revision = "${count + received.length()}:${retained.last()}"
        }
        save(key, json("local" to revision, "remote" to remote, "ids" to JSONArray(retained)).toString())
    }
    var issue: Exception? = null
    for (id in phone.keys + desktop.keys) {
        try { reconcile(id) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: java.io.IOException) { throw failure }
        catch (failure: Exception) { if (issue == null) issue = failure }
    }
    issue?.let { throw it }
    Unit
}
