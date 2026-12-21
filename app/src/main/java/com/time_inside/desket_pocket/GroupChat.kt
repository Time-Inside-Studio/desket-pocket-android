package com.time_inside.desket_pocket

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
    require(lines.size in 1..80 && lines.map { it.getString("id") }.distinct().size == lines.size && lines.all {
        it.getString("text").length in 1..2000 && it.getString("name").length in 1..200 &&
            (it.getString("kind") == "user" || it.getString("kind") == "assistant" && it.getString("speaker") in ids)
    })
}

internal class GroupHistory(private val read: () -> JSONObject?, private val write: (JSONObject) -> Unit) {
    private constructor(file: PocketProfile) : this(file::load, file::save)
    constructor(context: Context) : this(PocketProfile(context, "_group-history"))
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
            records = next
            hidden = removed
        }
    }

    suspend fun remove(id: String) = lock.withLock {
        persist(records.filterNot { it.optString("id") == id }, (hidden + id).toList().takeLast(1000).toSet())
    }

    suspend fun load() = lock.withLock {
        if (!loaded) {
            val saved = withContext(Dispatchers.IO) { read() }
            hidden = saved?.optJSONArray("hidden").strings().toSet()
            records = saved?.rows("sessions").orEmpty().filter { it.rows("lines").isNotEmpty() }.onEach {
                if (it.optString("status") == "active") it.put("status", "interrupted").put("ended", it.rows("lines").last().optLong("time"))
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
            val next = (records.filterNot { it === existing } + JSONObject(record.toString())).sortedByDescending { it.optLong("started") }
            persist(next)
        }
    }

    suspend fun receive(body: JSONObject): JSONObject {
        load()
        val local = records.filter { it.optString("status") != "active" && it.rows("lines").isNotEmpty() }.associateBy { it.getString("id") }
        return when (body.getString("op")) {
            "index" -> json("ids" to JSONArray(local.keys.toList()))
            "read" -> {
                val record = JSONObject(local.getValue(body.getString("id")).toString())
                record.remove("candidate")
                record.remove("confirmed")
                json("record" to record)
            }
            "append" -> {
                val record = body.getJSONObject("record")
                record.remove("candidate")
                record.remove("confirmed")
                validateGroup(record)
                val id = record.getString("id")
                val added = id !in hidden && id !in local
                if (added) save(record)
                json("added" to added)
            }
            else -> error("无效的共同记录操作")
        }
    }

    suspend fun sync(peer: PocketPeer): Boolean {
        load()
        val local = records.filter { it.optString("status") != "active" && it.rows("lines").isNotEmpty() }.associateBy { it.getString("id") }
        return withContext(Dispatchers.IO) {
            val ids = peer.request("groups", json("op" to "index")).getJSONArray("ids").strings().toSet()
            check(ids.size <= 100)
            val missing = ids - local.keys - hidden
            for (id in missing) {
                val record = peer.request("groups", json("op" to "read", "id" to id)).getJSONObject("record")
                validateGroup(record)
                check(record.getString("id") == id)
                save(record)
            }
            for (id in local.keys - ids) {
                val record = JSONObject(local.getValue(id).toString())
                record.remove("candidate")
                record.remove("confirmed")
                peer.request("groups", json("op" to "append", "record" to record))
            }
            missing.isNotEmpty()
        }
    }
}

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
    private val onProgress: (GroupChatProgress) -> Unit = {},
) {
    val sessions get() = history.records
    var current by mutableStateOf("")
        private set
    val record get() = sessions.find { it.optString("id") == current }
    var generating by mutableStateOf(false)
        private set
    var waiting by mutableStateOf("")
        private set
    private var task: Job? = null
    private fun uuid() = UUID.randomUUID().toString()
    private fun run(action: suspend () -> Unit) {
        if (generating) return
        generating = true
        task = scope.launch {
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { report(failure.message ?: "共同聊天失败") }
            finally { generating = false; waiting = "" }
        }
    }

    fun open(id: String) { if (!generating) current = id }
    fun stop() { task?.cancel() }
    fun remove() = run {
        history.remove(current)
        current = ""
    }
    fun interject(text: String) { if (generating) waiting = text.trim().take(500) }

    private suspend fun generate(record: JSONObject, speaker: JSONObject?): String {
        val config = settings()
        check(config.optBoolean("enabled")) { "请先启用文字聊天模型" }
        val model = if (speaker == null) config.optString("memoryModel").ifBlank { config.getString("model") } else config.getString("model")
        val body = command("group.prompt", json("record" to record, "participant" to speaker, "prompt" to config.optString("prompt")))
        body.put("model", model).put("max_tokens", 700)
        val result = withContext(Dispatchers.IO) {
            complete(body, config.getString("baseUrl"), speaker?.optString("characterId").orEmpty(), "group")
        }
        return result.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
            .also { check(it.isNotEmpty()) { "模型返回空白" } }
    }

    fun start(entries: List<CharacterEntry>, topic: String) = run {
        require(entries.size in 2..4 && entries.distinctBy { it.id }.size == entries.size && topic.trim().length in 1..500)
        check(settings().optBoolean("enabled")) { "请先启用文字聊天模型" }
        val speakers = entries.map { json("characterId" to it.id, "name" to it.name, "version" to it.version) }
        val lines = JSONArray()
        val chat = json("id" to uuid(), "topic" to topic.trim(), "started" to System.currentTimeMillis(),
            "participants" to JSONArray(speakers), "lines" to lines, "status" to "active")
        var outcome = "interrupted"
        var lastSpeaker = speakers.first()
        var lastLine = ""
        try {
            withContext(NonCancellable) {
                history.save(chat)
                current = chat.getString("id")
            }
            repeat(8) { turn ->
                currentCoroutineContext().ensureActive()
                val speaker = speakers[turn % speakers.size]
                lastSpeaker = speaker
                onProgress(GroupChatProgress(
                    topic = topic.trim(),
                    speakerName = speaker.getString("name"),
                    speakerId = speaker.getString("characterId"),
                    speakerVersion = speaker.getString("version"),
                    turn = turn + 1,
                    total = 8,
                    lastLine = lastLine,
                ))
                val text = generate(chat, speaker).take(240)
                currentCoroutineContext().ensureActive()
                lastLine = text
                lines.put(json("id" to uuid(), "kind" to "assistant", "name" to speaker.getString("name"),
                    "speaker" to speaker.getString("characterId"), "text" to text, "time" to System.currentTimeMillis()))
                if (waiting.isNotBlank()) {
                    lines.put(json("id" to uuid(), "kind" to "user", "name" to "你", "speaker" to "user",
                        "text" to waiting, "time" to System.currentTimeMillis()))
                    waiting = ""
                }
                history.save(chat, true)
                onProgress(GroupChatProgress(
                    topic = topic.trim(),
                    speakerName = speaker.getString("name"),
                    speakerId = speaker.getString("characterId"),
                    speakerVersion = speaker.getString("version"),
                    turn = turn + 1,
                    total = 8,
                    lastLine = text,
                ))
            }
            outcome = "completed"
        } finally {
            withContext(NonCancellable) {
                chat.put("ended", System.currentTimeMillis()).put("status", outcome)
                if (lines.length() == 0) {
                    if (current == chat.getString("id")) { history.remove(current); current = "" }
                } else {
                    history.save(chat, true)
                    changed()
                }
                if (outcome == "completed") {
                    onProgress(GroupChatProgress(
                        topic = topic.trim(),
                        speakerName = lastSpeaker.getString("name"),
                        speakerId = lastSpeaker.getString("characterId"),
                        speakerVersion = lastSpeaker.getString("version"),
                        turn = 8,
                        total = 8,
                        lastLine = lastLine,
                        completed = true,
                    ))
                } else {
                    onProgress(GroupChatProgress(
                        topic = topic.trim(),
                        speakerName = lastSpeaker.getString("name"),
                        speakerId = lastSpeaker.getString("characterId"),
                        speakerVersion = lastSpeaker.getString("version"),
                        turn = 0,
                        total = 8,
                        dismissed = true,
                    ))
                }
            }
        }
    }

    fun summarize() = run {
        val chat = JSONObject(checkNotNull(record).toString())
        check((chat.optJSONArray("confirmed")?.length() ?: 0) == 0)
        chat.put("candidate", generate(chat, null).take(500))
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
                "source" to "multi-chat:$current", "text" to "共同互动（$names）：" + text.trim()))
            confirmed.put(target)
            history.save(chat, true)
            changed()
        }
    }
}
