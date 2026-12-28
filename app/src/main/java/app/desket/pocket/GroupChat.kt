package app.desket.pocket

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

internal fun validateGroup(record: JSONObject) {
    val members = record.rows("participants")
    val ids = members.map { it.getString("characterId") }.toSet()
    require(record.getString("id").length in 1..160 && record.getString("topic").length in 1..500)
    require(record.getString("status") in setOf("completed", "cancelled", "interrupted", "failed"))
    require(ids.size == members.size && ids.size in 2..4 && members.all {
        it.getString("name").length in 1..200 && it.getString("version").length in 1..80 && it.getString("characterId").length in 1..100
    })
    val lines = record.rows("lines")
    require(lines.size in 1..GROUP_HISTORY_LIMIT && lines.map { it.getString("id") }.distinct().size == lines.size && lines.all {
        it.getString("text").length in 1..2000 && it.getString("name").length in 1..200 &&
            (it.getString("kind") == "user" || it.getString("kind") == "assistant" && it.getString("speaker") in ids) &&
            (it.optString("mode", "normal") in setOf("normal", "interrupt", "reaction")) &&
            (!it.has("replyTo") || it.optInt("replyTo", -1) in -1..79)
    })
}

private fun groupHead(record: JSONObject): String {
    val lines = record.rows("lines")
    val renamed = record.optLong("renamedAt")
    return listOf(lines.size, lines.last().getString("id"), renamed, if (renamed > 0) record.getString("topic") else "").joinToString(":")
}

internal class GroupHistory(
    private val read: () -> JSONObject?, private val write: (JSONObject) -> Unit,
    private val merge: suspend (JSONObject) -> JSONObject = { error("同步服务不可用") },
) {
    private constructor(file: PocketProfile, merge: suspend (JSONObject) -> JSONObject) : this(file::load, file::save, merge)
    constructor(context: Context, merge: suspend (JSONObject) -> JSONObject) : this(PocketProfile(context, "_group-history"), merge)
    private val lock = Mutex()
    var records by mutableStateOf<List<JSONObject>>(emptyList())
        private set
    private var loaded = false
    private var hidden = emptySet<String>()

    private suspend fun persist(next: List<JSONObject>, removed: Set<String> = hidden) {
        check(next.size <= 100) { "共同记录已满，请先清理" }
        withContext(Dispatchers.IO + NonCancellable) {
            val snapshot = json("sessions" to JSONArray(next), "hidden" to JSONArray(removed.toList()))
            check(snapshot.toString().toByteArray().size <= 8 * 1024 * 1024) { "共同记录已满，请先清理" }
            write(snapshot)
            records = byActivity(next)
            hidden = removed
        }
    }

    private fun byActivity(items: List<JSONObject>) = items.sortedByDescending {
        it.rows("lines").lastOrNull()?.optLong("time") ?: it.optLong("started")
    }

    suspend fun remove(id: String) = lock.withLock {
        persist(records.filterNot { it.optString("id") == id }, (hidden + id).toList().takeLast(1000).toSet())
    }

    suspend fun load() = lock.withLock {
        if (!loaded) {
            val saved = withContext(Dispatchers.IO) { read() }
            hidden = saved?.optJSONArray("hidden").strings().toSet()
            records = byActivity(saved?.rows("sessions").orEmpty()).filter { it.rows("lines").isNotEmpty() || it.optBoolean("persistent") }.onEach {
                if (it.optString("status") == "active") it.put("status", "interrupted").put("ended", it.rows("lines").lastOrNull()?.optLong("time") ?: it.optLong("started"))
            }
            loaded = true
        }
    }

    suspend fun save(record: JSONObject, replace: Boolean = false) {
        load()
        lock.withLock {
            val id = record.getString("id")
            val existing = records.find { it.getString("id") == id }
            if (!replace && existing != null) {
                check(syncHash(existing) == syncHash(record)) { "共同聊天标识冲突" }
                return
            }
            if (existing != null && existing.optString("status") != "active") {
                val ids = record.rows("lines").mapTo(mutableSetOf()) { it.getString("id") }
                check(existing.rows("lines").all { it.getString("id") in ids } && existing.optLong("renamedAt") <= record.optLong("renamedAt")) {
                    "群聊已更新，请重新打开后重试"
                }
            }
            val next = records.filterNot { it === existing } + JSONObject(record.toString())
            persist(next)
        }
    }

    private fun quiet() = records.filter { it.optString("status") != "active" && it.rows("lines").isNotEmpty() }
        .associateBy { it.getString("id") }

    private fun shared(row: JSONObject) = JSONObject(row.toString()).apply {
        remove("candidate")
        remove("confirmed")
    }

    private suspend fun importRecord(record: JSONObject): Boolean = lock.withLock {
        validateGroup(record)
        val id = record.getString("id")
        val local = records.find { it.getString("id") == id }
        if (id in hidden || local?.optString("status") == "active") return false
        val result = merge(json("local" to local, "record" to record))
        if (!result.getBoolean("changed")) return false
        val next = result.getJSONObject("record")
        if (local != null && !result.getBoolean("appended")) {
            next.put("candidate", local.opt("candidate")).put("confirmed", local.opt("confirmed"))
        }
        persist(records.filterNot { it === local } + next)
        true
    }

    suspend fun receive(body: JSONObject): JSONObject {
        load()
        val local = quiet()
        return when (body.getString("op")) {
            "index" -> json("ids" to JSONArray(local.keys.toList()), "heads" to JSONObject(local.mapValues { groupHead(it.value) }))
            "read" -> json("record" to shared(local.getValue(body.getString("id"))))
            "append" -> json("added" to importRecord(body.getJSONObject("record")))
            else -> error("无效的共同记录操作")
        }
    }

    suspend fun sync(peer: PocketPeer): Boolean {
        load()
        return withContext(Dispatchers.IO) {
            val index = peer.request("groups", json("op" to "index"))
            val ids = index.getJSONArray("ids").strings().toSet()
            val heads = index.optJSONObject("heads")
            check(ids.size <= 100)
            val local = quiet()
            var changed = false
            for (id in ids - hidden) {
                val row = local[id]
                if (row != null && (heads == null || heads.optString(id) == groupHead(row))) continue
                val record = peer.request("groups", json("op" to "read", "id" to id)).getJSONObject("record")
                check(record.getString("id") == id)
                if (importRecord(record)) changed = true
            }
            for ((id, row) in quiet()) {
                if (id in ids && (heads == null || heads.optString(id) == groupHead(row))) continue
                peer.request("groups", json("op" to "append", "record" to shared(row)))
            }
            changed
        }
    }
}

// Matches groupLimits.history in the embedded Core and the group sync contract.
private const val GROUP_HISTORY_LIMIT = 2000

internal data class GroupChatProgress(
    val topic: String,
    val speakerName: String,
    val speakerId: String,
    val speakerVersion: String,
    val turn: Int,
    val total: Int,
    val lastLine: String = "",
    val completed: Boolean = false,
    val dismissed: Boolean = false,
)

internal class GroupChat(
    private val scope: CoroutineScope, private val history: GroupHistory,
    private val settings: () -> JSONObject,
    private val complete: suspend (JSONObject, String, String, String) -> JSONObject,
    private val command: suspend (String, JSONObject) -> JSONObject, private val report: (String) -> Unit,
    private val changed: () -> Unit,
    private val replySpeed: () -> String = { "normal" },
    private val onProgress: (GroupChatProgress) -> Unit = {},
) {
    val sessions get() = history.records
    var current by mutableStateOf("")
        private set
    private var live by mutableStateOf<JSONObject?>(null)
    val record get() = live ?: sessions.find { it.optString("id") == current }
    var generating by mutableStateOf(false)
        private set
    var typing by mutableStateOf("")
        private set
    var waiting by mutableStateOf(false)
        private set
    private var task: Job? = null
    private fun uuid() = UUID.randomUUID().toString()
    private fun run(action: suspend () -> Unit) {
        if (generating) return
        generating = true
        task = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { report(failure.message ?: "共同聊天失败") }
            finally { generating = false; typing = "" }
        }
    }

    fun open(id: String) { if (!generating) { live = null; current = id } }
    fun stop() { unsent = emptyList(); task?.cancel() }
    private var unsent = emptyList<JSONObject>()
    fun remove() = run {
        history.remove(current)
        live = null
        current = ""
    }
    private var revision = 0L
    private var replying by mutableStateOf(false)
    val canSend get() = !generating || replying

    fun send(text: String): Boolean {
        val previous = record ?: return false
        if (!canSend || text.isBlank() || text.length > 500) return false
        if (previous.rows("lines").size >= GROUP_HISTORY_LIMIT) {
            report("群聊记录已满，请新建群聊")
            return false
        }
        val next = JSONObject(previous.toString())
        next.getJSONArray("lines").put(json("id" to uuid(), "kind" to "user", "name" to "你", "speaker" to "user",
            "text" to text.trim(), "time" to System.currentTimeMillis()))
        next.remove("candidate")
        next.remove("confirmed")
        next.put("persistent", true)
        launchReplies(next)
        return true
    }

    fun rename(title: String) = run {
        require(title.trim().length in 1..500)
        val next = JSONObject(checkNotNull(record).toString()).put("topic", title.trim()).put("renamedAt", System.currentTimeMillis())
        history.save(next, true)
        changed()
    }

    fun retry() { if (!generating) record?.let { launchReplies(JSONObject(it.toString())) } }

    private suspend fun generateRound(record: JSONObject, participants: List<JSONObject>, speed: String): JSONObject {
        val config = settings()
        check(config.optBoolean("enabled")) { "请先启用文字聊天模型" }
        val body = command("group.prompt", json("record" to record, "participants" to JSONArray(participants),
            "prompt" to config.optString("prompt"), "replySpeed" to speed, "unsent" to JSONArray(unsent)))
        val collectMs = body.optLong("collectMs")
        body.remove("collectMs")
        delay(collectMs)
        currentCoroutineContext().ensureActive()
        unsent = emptyList()
        body.put("model", config.getString("model")).put("max_tokens", 1200)
        val result = withContext(Dispatchers.IO) {
            complete(body, config.getString("baseUrl"), participants.first().getString("characterId"), "group")
        }
        val choice = result.getJSONArray("choices").getJSONObject(0)
        check(choice.optString("finish_reason") != "length") { "群聊回复不完整" }
        return command("group.delivery", json("record" to record, "replySpeed" to speed, "content" to choice.getJSONObject("message").getString("content")))
    }

    private suspend fun generateSummary(record: JSONObject): String {
        val config = settings()
        check(config.optBoolean("enabled")) { "请先启用文字聊天模型" }
        val body = command("group.prompt", json("record" to record, "prompt" to config.optString("prompt")))
        body.remove("collectMs")
        body.put("model", config.optString("memoryModel").ifBlank { config.getString("model") }).put("max_tokens", 700)
        val result = withContext(Dispatchers.IO) {
            complete(body, config.getString("baseUrl"), "group-summary", "group-memory")
        }
        return result.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
            .also { check(it.isNotEmpty()) { "模型返回空白" } }
    }

    fun start(entries: List<CharacterEntry>, topic: String) {
        if (generating || entries.size !in 2..4 || entries.distinctBy { it.id }.size != entries.size || topic.length > 500) return
        val speakers = entries.map { json("characterId" to it.id, "name" to it.name, "version" to it.version) }
        val title = topic.trim().ifEmpty { entries.joinToString("、") { it.name }.take(500) }
        val chat = json("id" to uuid(), "topic" to title, "started" to System.currentTimeMillis(), "persistent" to true,
            "participants" to JSONArray(speakers), "lines" to JSONArray())
        current = chat.getString("id")
        launchReplies(chat, topic.isNotBlank())
    }

    private fun launchReplies(chat: JSONObject, generate: Boolean = true) {
        val ticket = ++revision
        val speed = replySpeed()
        task?.cancel()
        replying = true
        waiting = false
        generating = true
        typing = ""
        chat.put("status", "active").remove("ended")
        live = chat
        task = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val participants = chat.rows("participants")
            val topic = chat.getString("topic")
            var speaker = participants.first()
            var lastLine = ""
            var count = 0
            var outcome = "interrupted"
            fun progress(completed: Boolean = false, dismissed: Boolean = false) = onProgress(GroupChatProgress(
                topic, speaker.getString("name"), speaker.getString("characterId"), speaker.getString("version"),
                count, count, lastLine, completed, dismissed,
            ))
            try {
                history.save(chat, true)
                var more = generate
                while (more) {
                    currentCoroutineContext().ensureActive()
                    val plan = generateRound(chat, participants, speed)
                    currentCoroutineContext().ensureActive()
                    val beats = plan.rows("beats")
                    unsent = beats.map { json("speaker" to it.getString("speaker"), "text" to it.getString("text")) }
                    more = beats.isNotEmpty() && plan.optBoolean("continue")
                    for (beat in beats) {
                        currentCoroutineContext().ensureActive()
                        speaker = participants.single { it.getString("characterId") == beat.getString("speaker") }
                        typing = speaker.getString("name")
                        progress()
                        delay(beat.getLong("delayMs"))
                        currentCoroutineContext().ensureActive()
                        if (ticket != revision) return@launch
                        lastLine = beat.getString("text")
                        chat.getJSONArray("lines").put(json("id" to uuid(), "kind" to "assistant", "name" to typing,
                            "speaker" to speaker.getString("characterId"), "text" to lastLine,
                            "mode" to beat.optString("mode", "normal"), "time" to System.currentTimeMillis()))
                        unsent = unsent.drop(1)
                        count++
                        typing = ""
                        live = JSONObject(chat.toString())
                        history.save(chat, true)
                    }
                    if (more && plan.has("followUpMs")) {
                        waiting = true
                        progress(dismissed = true)
                        delay(plan.getLong("followUpMs"))
                        waiting = false
                    }
                }
                outcome = "completed"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                outcome = "failed"
                if (ticket == revision) report(failure.message ?: "群聊回复失败")
            } finally {
                if (ticket == revision) withContext(NonCancellable) {
                    chat.put("ended", System.currentTimeMillis()).put("status", outcome)
                    try {
                        history.save(chat, true)
                        if (ticket == revision) { live = null; changed() }
                    } catch (failure: Exception) {
                        if (ticket == revision) {
                            live = JSONObject(chat.toString()).put("status", "failed")
                            report(failure.message ?: "群聊保存失败")
                        }
                    } finally {
                        if (ticket == revision) {
                            unsent = emptyList()
                            waiting = false
                            replying = false
                            generating = false
                            typing = ""
                            val done = outcome == "completed" && count > 0
                            progress(completed = done, dismissed = !done)
                        }
                    }
                }
            }
        }
    }

    fun summarize() = run {
        val chat = JSONObject(checkNotNull(record).toString())
        check((chat.optJSONArray("confirmed")?.length() ?: 0) == 0)
        chat.put("candidate", generateSummary(chat).take(500))
        history.save(chat, true)
    }

    fun remember(text: String, targets: Set<String>) = run {
        val chat = JSONObject(checkNotNull(record).toString())
        val confirmed = chat.optJSONArray("confirmed") ?: JSONArray()
        require(text.trim().length in 1..500 && (confirmed.length() == 0 || text.trim() == chat.getString("candidate")))
        chat.put("candidate", text.trim()).put("confirmed", confirmed)
        val names = chat.rows("participants").joinToString("、") { it.getString("name").take(20) }
        for (target in targets - confirmed.strings().toSet()) {
            val person = chat.rows("participants").single { it.getString("characterId") == target }
            command("group.remember", json("participant" to person, "characterId" to target,
                "source" to "multi-chat:$current:" + chat.rows("lines").last().getString("id"), "text" to "共同互动（$names）：" + text.trim()))
            confirmed.put(target)
            history.save(chat, true)
            changed()
        }
    }
}
